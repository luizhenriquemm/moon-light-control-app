package br.com.moonaudio.moonlightcontrol.shared

/** One message for the page. */
sealed interface MidiOutgoing {
    data class Ports(val names: List<String>) : MidiOutgoing

    data class Message(val port: String, val data: IntArray) : MidiOutgoing {
        override fun equals(other: Any?): Boolean =
            other is Message && other.port == port && other.data.contentEquals(data)

        override fun hashCode(): Int = port.hashCode() * 31 + data.contentHashCode()
    }

    /** The Bluetooth controllers and state (`midiBluetooth`): sent also while not reading. */
    data class Bluetooth(val status: BluetoothMidiStatus) : MidiOutgoing

    /** The app stopped reading by itself (`midiStopped`). */
    data class Stopped(val reason: String) : MidiOutgoing
}

/**
 * The queue from the MIDI threads to the page, drained on the main thread. Order is kept and nothing
 * is dropped, with one exception for when the page falls behind while a knob turns: a control change
 * replaces the one queued right before it for the same port, channel and controller (only the newest
 * value of that knob matters). Notes and program changes are never merged.
 *
 * Not thread-safe: the app guards it with a lock.
 */
class MidiOutbox {
    private val queue = ArrayDeque<MidiOutgoing>()

    val size: Int get() = queue.size

    fun add(item: MidiOutgoing) {
        val last = queue.lastOrNull()
        if (item is MidiOutgoing.Message && last is MidiOutgoing.Message && sameKnob(last, item)) {
            queue.removeLast()
        }
        queue.addLast(item)
    }

    /** Everything queued, oldest first; the queue is then empty. */
    fun drain(): List<MidiOutgoing> {
        val items = queue.toList()
        queue.clear()
        return items
    }

    fun clear() = queue.clear()

    private fun sameKnob(a: MidiOutgoing.Message, b: MidiOutgoing.Message): Boolean =
        a.port == b.port && a.data.size == 3 && b.data.size == 3 &&
            (a.data[0] and 0xF0) == 0xB0 && a.data[0] == b.data[0] && a.data[1] == b.data[1]
}
