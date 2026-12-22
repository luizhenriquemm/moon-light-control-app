package br.com.moonaudio.moonlightcontrol.shared

import kotlin.concurrent.Volatile
import kotlin.time.TimeSource

/** A MIDI controller the platform offers: [id] is stable while it stays connected. */
data class MidiDeviceDescription(val id: String, val baseName: String)

/** An opened controller; [close] closes all its ports. */
fun interface MidiHandle {
    fun close()
}

/**
 * Where controllers come from: Android's MidiManager in the app, a fake in tests. All calls and
 * callbacks happen on one thread (the main thread in the app), except the byte receivers.
 */
interface MidiSource {
    interface Listener {
        fun onDeviceAdded(device: MidiDeviceDescription)
        fun onDeviceRemoved(id: String)
    }

    /** Starts reporting controllers: those connected now (reported at once) and every change. */
    fun watch(listener: Listener)

    /** Stops reporting. */
    fun unwatch()

    /**
     * Opens device [id] and every one of its output ports (what the controller plays). For each
     * port, [receiverFor] is called once (on the source's thread, before any byte) and returns the
     * function that gets that port's raw bytes, on any thread. Calls for the ports of **one device**
     * never overlap (the session filters copies across them: [MidiDuplicateFilter]).
     * [opened] gets the handle, or null when the device could not be opened (e.g. it is gone).
     */
    fun open(
        id: String,
        receiverFor: (port: Int) -> (bytes: ByteArray, offset: Int, length: Int) -> Unit,
        opened: (MidiHandle?) -> Unit,
    )
}

/** Where the session's output goes (the page, through the bridge). [message] may be called on any thread. */
interface MidiSink {
    fun ports(names: List<String>)
    fun message(port: String, data: IntArray)
}

/**
 * Reading controllers for the page (BRIEF §6, feature "midi"): `midiStart` → [start], `midiStop` →
 * [stop]. Runs on the source's thread; only the bytes arrive elsewhere.
 *
 * - [start] answers with the port list at once (even empty); a second [start] only answers again.
 * - Every controller is one port, named once when it appears (unique: "SMC-PAD", "SMC-PAD #2"), with
 *   one [MidiFramer] per output port; any output port's messages go out under the controller's name,
 *   except copies of a message mirrored on another port ([MidiDuplicateFilter]).
 * - The port list goes out before the first message of a new port, and again on every change (a
 *   controller that disappears is announced at once, so the server releases what it held).
 * - [stop] closes everything; nothing is sent after it, even from a device still opening.
 * - [pause]/[resume] for the app going to the background: stop reading, but tell the page the list is
 *   empty (so the server releases held pads); resume as if started again.
 */
class MidiSession(
    private val source: MidiSource,
    private val sink: MidiSink,
    /** Monotonic milliseconds, for [MidiDuplicateFilter]. */
    private val nowMs: () -> Long = monotonicMillis(),
) {

    private class Entry(val id: String, val name: String) {
        var handle: MidiHandle? = null

        /** Copies a controller plays on several ports at once are dropped. */
        val duplicates = MidiDuplicateFilter()

        @Volatile
        var active: Boolean = true
    }

    private val entries = LinkedHashMap<String, Entry>()
    private var paused = false

    var isReading: Boolean = false
        private set

    private val listener = object : MidiSource.Listener {
        override fun onDeviceAdded(device: MidiDeviceDescription) = added(device)
        override fun onDeviceRemoved(id: String) = removed(id)
    }

    fun start() {
        paused = false
        if (isReading) {
            sendPorts()
            return
        }
        isReading = true
        // Devices present now are reported during watch(): announce the list once, then open them.
        announce = false
        source.watch(listener)
        announce = true
        sendPorts()
        val waiting = pending.toList()
        pending.clear()
        waiting.forEach(::openEntry)
    }

    fun stop() {
        paused = false
        close()
    }

    /** The app went to the background: stop reading, page told "no controllers". */
    fun pause() {
        if (!isReading) return
        close()
        paused = true
        sink.ports(emptyList())
    }

    /** Back from the background: read again if [pause] stopped the reading. */
    fun resume() {
        if (paused) start()
    }

    private fun close() {
        if (!isReading) return
        isReading = false
        source.unwatch()
        entries.values.forEach { entry ->
            entry.active = false
            entry.handle?.close()
        }
        entries.clear()
        pending.clear()
    }

    private var announce = true
    private val pending = mutableListOf<Entry>()

    private fun added(device: MidiDeviceDescription) {
        if (!isReading || device.id in entries || entries.size >= MidiPortNames.MAX_DEVICES) return
        val name = MidiPortNames.unique(device.baseName, entries.values.map { it.name })
        val entry = Entry(device.id, name)
        entries[device.id] = entry
        if (announce) {
            sendPorts() // before any message of this port
            openEntry(entry)
        } else {
            pending += entry
        }
    }

    private fun openEntry(entry: Entry) {
        if (!entry.active) return
        source.open(
            entry.id,
            receiverFor = { port ->
                val framer = MidiFramer()
                val receiver: (ByteArray, Int, Int) -> Unit = { bytes, offset, length ->
                    if (entry.active) {
                        framer.feed(bytes, offset, length) { message ->
                            if (entry.active && entry.duplicates.accept(port, message, nowMs())) {
                                sink.message(entry.name, message)
                            }
                        }
                    }
                }
                receiver
            },
            opened = { handle ->
                when {
                    !entry.active || entries[entry.id] !== entry -> handle?.close() // stopped or gone meanwhile
                    handle == null -> { // could not be opened
                        entry.active = false
                        entries.remove(entry.id)
                        sendPorts()
                    }
                    else -> entry.handle = handle
                }
            },
        )
    }

    private fun removed(id: String) {
        val entry = entries.remove(id) ?: return
        entry.active = false
        entry.handle?.close()
        sendPorts()
    }

    private fun sendPorts() = sink.ports(entries.values.map { it.name })
}

private fun monotonicMillis(): () -> Long {
    val start = TimeSource.Monotonic.markNow()
    return { start.elapsedNow().inWholeMilliseconds }
}
