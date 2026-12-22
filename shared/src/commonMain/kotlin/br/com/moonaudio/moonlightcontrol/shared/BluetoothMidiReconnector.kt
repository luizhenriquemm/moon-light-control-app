package br.com.moonaudio.moonlightcontrol.shared

/** A pending timer; [cancel] makes sure its action never runs. */
fun interface Cancellable {
    fun cancel()
}

/** Delayed actions on the caller's thread (the main thread in the app; a fake clock in tests). */
fun interface Scheduler {
    fun schedule(delayMs: Long, action: () -> Unit): Cancellable
}

/** An open Bluetooth MIDI connection. */
fun interface BluetoothMidiConnection {
    fun close()
}

/** Opens a remembered controller; [result] gets the connection, or null when it could not connect. */
fun interface BluetoothMidiOpener {
    fun open(id: String, result: (BluetoothMidiConnection?) -> Unit)
}

/**
 * Keeps the remembered Bluetooth controllers connected while the page reads MIDI (BRIEF §6, part B):
 * between [start] and [stop], with Bluetooth on, every remembered controller is opened; a failed
 * attempt (or one with no answer within [attemptTimeoutMs]) or a dropped connection is tried again
 * every [retryMs]. A BLE controller takes one connection at a time, so "cannot connect" is normal
 * (e.g. the Raspberry Pi got it first): it is retried quietly. [stop] closes everything and cancels
 * every timer; a late answer after it is closed at once. [onChange] tells when a controller connected
 * or disconnected. Single-threaded (callbacks on the same thread as the calls).
 */
class BluetoothMidiReconnector(
    private val scheduler: Scheduler,
    private val opener: BluetoothMidiOpener,
    private val onChange: () -> Unit,
    private val retryMs: Long = RETRY_MS,
    private val attemptTimeoutMs: Long = ATTEMPT_TIMEOUT_MS,
) {
    private sealed interface Slot {
        /** [attempt] tells a current answer from a stale one. */
        class Connecting(val attempt: Int, val timeout: Cancellable) : Slot
        class Connected(val connection: BluetoothMidiConnection) : Slot
        class Waiting(val timer: Cancellable) : Slot
    }

    private val slots = LinkedHashMap<String, Slot>()
    private var ids: List<String> = emptyList()
    private var reading = false
    private var bluetoothOn = true
    private var attempts = 0

    private val active: Boolean get() = reading && bluetoothOn

    fun isConnected(id: String): Boolean = slots[id] is Slot.Connected

    /** The remembered controllers changed: connect new ones (if active), close forgotten ones. */
    fun setDevices(devices: List<String>) {
        val removed = ids - devices.toSet()
        ids = devices
        var changed = false
        for (id in removed) changed = release(id) || changed
        if (active) for (id in ids) if (id !in slots) connect(id)
        if (changed) onChange()
    }

    fun start() {
        if (reading) return
        reading = true
        if (active) for (id in ids) if (id !in slots) connect(id)
    }

    fun stop() {
        if (!reading) return
        reading = false
        releaseAll()
    }

    fun setBluetoothOn(on: Boolean) {
        if (bluetoothOn == on) return
        bluetoothOn = on
        if (on) {
            if (active) for (id in ids) if (id !in slots) connect(id)
        } else {
            releaseAll()
        }
    }

    /** The connection of [id] was lost (e.g. the controller was turned off): retry later. */
    fun dropped(id: String) {
        val slot = slots[id] as? Slot.Connected ?: return
        runCatching { slot.connection.close() }
        slots.remove(id)
        if (active && id in ids) waitAndRetry(id)
        onChange()
    }

    private fun connect(id: String) {
        val attempt = ++attempts
        val timeout = scheduler.schedule(attemptTimeoutMs) {
            val slot = slots[id]
            if (slot is Slot.Connecting && slot.attempt == attempt) {
                slots.remove(id)
                if (active && id in ids) waitAndRetry(id)
            }
        }
        slots[id] = Slot.Connecting(attempt, timeout)
        opener.open(id) { connection ->
            val slot = slots[id]
            if (slot !is Slot.Connecting || slot.attempt != attempt) {
                connection?.let { runCatching { it.close() } } // stopped, forgotten or timed out meanwhile
                return@open
            }
            slot.timeout.cancel()
            if (connection == null) {
                slots.remove(id)
                waitAndRetry(id)
            } else {
                slots[id] = Slot.Connected(connection)
                onChange()
            }
        }
    }

    private fun waitAndRetry(id: String) {
        slots[id] = Slot.Waiting(
            scheduler.schedule(retryMs) {
                if (slots[id] is Slot.Waiting) {
                    slots.remove(id)
                    if (active && id in ids) connect(id)
                }
            },
        )
    }

    /** Closes/cancels [id]; true if it was connected. */
    private fun release(id: String): Boolean = when (val slot = slots.remove(id)) {
        is Slot.Connected -> {
            runCatching { slot.connection.close() }
            true
        }
        is Slot.Connecting -> {
            slot.timeout.cancel()
            false
        }
        is Slot.Waiting -> {
            slot.timer.cancel()
            false
        }
        null -> false
    }

    private fun releaseAll() {
        var changed = false
        for (id in slots.keys.toList()) changed = release(id) || changed
        if (changed) onChange()
    }

    companion object {
        const val RETRY_MS: Long = 5_000
        const val ATTEMPT_TIMEOUT_MS: Long = 20_000
    }
}
