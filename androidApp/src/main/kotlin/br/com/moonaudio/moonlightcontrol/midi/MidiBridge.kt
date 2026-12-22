package br.com.moonaudio.moonlightcontrol.midi

import android.os.Handler
import android.os.Looper
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewFeature
import br.com.moonaudio.moonlightcontrol.shared.AppBridge
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidi
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiState
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiStatus
import br.com.moonaudio.moonlightcontrol.shared.MidiBackgroundRules
import br.com.moonaudio.moonlightcontrol.shared.MidiKeepAlive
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
    /** Keeps reading alive behind another app (feature "midiBackground"); null = pause instead. */
    keepAlive: MidiKeepAlive? = null,
    private val handler: Handler = Handler(Looper.getMainLooper()),
) : MidiSink {

    private val session = MidiSession(source, this)
    private val background = MidiBackgroundRules(keepAlive ?: NoKeepAlive)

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
                background.readingStarted()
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

    /**
     * The app is no longer visible. With the keep-alive running, reading goes on (another app can be
     * in front); without it, reading pauses (Bluetooth closed too) and the page gets `midiPorts []`.
     */
    fun onBackground() {
        if (!background.wentToBackground() || !session.isReading) return
        pausedReading = true
        bluetooth?.stopReading()
        session.pause()
    }

    /** The app is visible again: read again if [onBackground] paused. */
    fun onForeground() {
        background.cameToForeground()
        if (!pausedReading) return
        pausedReading = false
        session.resume()
        bluetooth?.startReading()
    }

    /**
     * "Stop" in the notification: the page gets `midiPorts []` then `midiStopped` (it turns this
     * device's controllers off), and nothing is read until the next `midiStart`.
     */
    fun stopRequestedByUser() {
        if (!forwarding) return
        stopReading()
        // Straight to the page, in this order, after anything already sent.
        post(MidiOutgoing.Ports(emptyList()))
        post(MidiOutgoing.Stopped("user"))
    }

    private fun stopReading() {
        forwarding = false
        pausedReading = false
        synchronized(lock) { outbox.clear() }
        session.stop()
        bluetooth?.stopReading()
        background.readingStopped()
    }

    override fun ports(names: List<String>) {
        background.portsChanged(names)
        enqueue(MidiOutgoing.Ports(names))
    }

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
            // MIDI data only while reading (a late byte after a stop is dropped); the Bluetooth list
            // whenever the page asks or it changes.
            if (forwarding || item is MidiOutgoing.Bluetooth) proxy.postMessage(AppBridge.encode(item))
        }
    }

    private fun post(item: MidiOutgoing) {
        val proxy = reply ?: return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        proxy.postMessage(AppBridge.encode(item))
    }

    private object NoKeepAlive : MidiKeepAlive {
        override fun start() = false
        override fun update(ports: List<String>) = Unit
        override fun background(on: Boolean) = Unit
        override fun stop() = Unit
    }
}
