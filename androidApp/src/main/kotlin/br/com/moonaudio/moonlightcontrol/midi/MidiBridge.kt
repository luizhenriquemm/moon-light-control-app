package br.com.moonaudio.moonlightcontrol.midi

import android.os.Handler
import android.os.Looper
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewFeature
import br.com.moonaudio.moonlightcontrol.shared.AppBridge
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidi
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiState
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiStatus
import br.com.moonaudio.moonlightcontrol.shared.MidiOutbox
import br.com.moonaudio.moonlightcontrol.shared.MidiOutgoing
import br.com.moonaudio.moonlightcontrol.shared.MidiSession
import br.com.moonaudio.moonlightcontrol.shared.MidiSink
import br.com.moonaudio.moonlightcontrol.shared.MidiSource

/**
 * MIDI for one console WebView (BRIEF §6, feature "midi"): `midiStart`/`midiStop` from the page drive
 * a [MidiSession]; its output is queued ([MidiOutbox]) and posted to the page on the main thread, with
 * the reply proxy that came with the page's latest message.
 *
 * A new page (load, reload), leaving the console and a dead renderer all count as `midiStop`
 * ([pageGone]): the page sends `midiStart` again when it wants MIDI. The app going to the background
 * [pause]s the reading (the page gets `midiPorts []`) and [resume] restores it.
 *
 * Main thread only, except [ports]/[message], which the session may call from MIDI threads.
 */
class MidiBridge(
    source: MidiSource,
    /** Bluetooth controllers (feature "midiBluetooth"), when the device can. */
    private val bluetooth: BluetoothMidi? = null,
    private val handler: Handler = Handler(Looper.getMainLooper()),
) : MidiSink {

    private val session = MidiSession(source, this)

    /** The app went to the background while reading: read again when it comes back. */
    private var pausedReading = false

    /** The last `midiBluetooth` sent: Android reports one state change several times. */
    private var lastBluetooth: BluetoothMidiStatus? = null

    init {
        // Every change of the Bluetooth list or state goes to the page (also while not reading);
        // a status equal to the last one sent is not repeated. An explicit request is always answered.
        bluetooth?.onChange = {
            val status = bluetooth.status
            if (status != lastBluetooth) sendBluetooth(status)
        }
    }
    private val lock = Any()
    private val outbox = MidiOutbox()
    private var drainScheduled = false
    private var reply: JavaScriptReplyProxy? = null

    /** True between `midiStart` and `midiStop`: only then does anything go to the page. */
    @Volatile
    private var forwarding = false

    val isReading: Boolean get() = session.isReading

    /** A MIDI message from the page (main thread). */
    fun onMessage(message: AppBridge.Incoming, replyProxy: JavaScriptReplyProxy) {
        reply = replyProxy
        when (message) {
            AppBridge.Incoming.MidiStart -> {
                forwarding = true
                pausedReading = false
                session.start()
                bluetooth?.let {
                    it.startReading()
                    sendBluetooth(it.status)
                }
            }
            AppBridge.Incoming.MidiStop -> stopReading()
            AppBridge.Incoming.MidiBluetoothList -> sendBluetooth(currentBluetooth())
            AppBridge.Incoming.MidiBluetoothAdd -> {
                val b = bluetooth
                if (b == null) {
                    sendBluetooth(currentBluetooth())
                } else {
                    // The page waits for an answer even when the user cancels: force one at the end.
                    lastBluetooth = null
                    b.add()
                }
            }
            is AppBridge.Incoming.MidiBluetoothForget -> {
                lastBluetooth = null
                bluetooth?.forget(message.id) ?: sendBluetooth(currentBluetooth())
            }
            else -> Unit
        }
    }

    /** Devices without Bluetooth MIDI answer "unsupported". */
    private fun currentBluetooth(): BluetoothMidiStatus =
        bluetooth?.status ?: BluetoothMidiStatus(BluetoothMidiState.UNSUPPORTED, emptyList())

    private fun sendBluetooth(status: BluetoothMidiStatus) {
        lastBluetooth = status
        enqueue(MidiOutgoing.Bluetooth(status), always = true)
    }

    /** The page went away (new load, console closed, renderer gone): stop, forget its reply proxy. */
    fun pageGone() {
        stopReading()
        reply = null
    }

    /** Background: stop reading (Bluetooth connections closed too); the page gets `midiPorts []`. */
    fun pause() {
        if (!session.isReading) return
        pausedReading = true
        bluetooth?.stopReading()
        session.pause()
    }

    fun resume() {
        if (!pausedReading) return
        pausedReading = false
        session.resume()
        bluetooth?.startReading()
    }

    private fun stopReading() {
        forwarding = false
        pausedReading = false
        synchronized(lock) { outbox.clear() }
        session.stop()
        bluetooth?.stopReading()
    }

    override fun ports(names: List<String>) = enqueue(MidiOutgoing.Ports(names))

    override fun message(port: String, data: IntArray) = enqueue(MidiOutgoing.Message(port, data))

    private fun enqueue(item: MidiOutgoing, always: Boolean = false) {
        if (!forwarding && !always) return
        synchronized(lock) {
            outbox.add(item)
            if (!drainScheduled) {
                drainScheduled = true
                handler.post(::drain)
            }
        }
    }

    private fun drain() {
        val items = synchronized(lock) {
            drainScheduled = false
            outbox.drain()
        }
        val proxy = reply ?: return
        // The proxy only exists when the bridge is installed, which needs this feature.
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        for (item in items) {
            // MIDI data only while reading; the Bluetooth list whenever the page asks or it changes.
            if (item is MidiOutgoing.Bluetooth || forwarding) proxy.postMessage(AppBridge.encode(item))
        }
    }
}
