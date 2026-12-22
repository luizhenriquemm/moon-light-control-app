package br.com.moonaudio.moonlightcontrol.shared

/**
 * What keeps MIDI reading alive while another app is in front (BRIEF §6, feature "midiBackground"):
 * on Android a foreground service with a notification ("Stop" button), plus Wi-Fi and CPU kept awake
 * while the app is not visible (screen off included). Main thread only.
 */
interface MidiKeepAlive {
    /** Starts it; false when the platform refused (then reading pauses in the background as before). */
    fun start(): Boolean

    /** The controllers being read, for the notification. */
    fun update(ports: List<String>)

    /** True while the app is not visible: keep Wi-Fi low-latency and the CPU awake. */
    fun background(on: Boolean)

    fun stop()
}

/**
 * When the keep-alive runs and what the app does when it goes to the background or comes back.
 *
 * - The keep-alive runs only while the page reads MIDI (`midiStart` … `midiStop`, a new page, leaving
 *   the console), i.e. only while "use this device's controllers" is on in the web UI.
 * - Background with the keep-alive running: reading goes on (another app, e.g. a mixer, can be in
 *   front). Without it (refused by the platform): reading pauses as in 0.5.0 and resumes on return.
 * - "Stop" in the notification (handled by the Android bridge): the page is told (`midiPorts []`, then
 *   `midiStopped`) and reading stays off until the next `midiStart`.
 */
class MidiBackgroundRules(private val keepAlive: MidiKeepAlive) {
    private var reading = false
    private var visible = true
    private var running = false
    private var ports: List<String> = emptyList()

    val isKeepAliveRunning: Boolean get() = running

    fun readingStarted() {
        reading = true
        if (!running) running = keepAlive.start()
        if (running) {
            keepAlive.update(ports)
            keepAlive.background(!visible)
        }
    }

    fun readingStopped() {
        reading = false
        ports = emptyList()
        if (running) {
            running = false
            keepAlive.stop()
        }
    }

    fun portsChanged(names: List<String>) {
        ports = names
        if (running) keepAlive.update(names)
    }

    /** The app is no longer visible. True when reading must pause (no keep-alive). */
    fun wentToBackground(): Boolean {
        visible = false
        if (running) {
            keepAlive.background(true)
            return false
        }
        return reading
    }

    /** The app is visible again. */
    fun cameToForeground() {
        visible = true
        if (running) keepAlive.background(false)
    }
}
