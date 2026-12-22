package br.com.moonaudio.moonlightcontrol.shared

/**
 * Drops the copies of a message that one controller sends on several output ports at once.
 *
 * Some controllers mirror their output: the M-VAVE SMC-PAD over USB plays every pad and knob on its
 * output ports 0 **and** 1 (port 2 stays silent). Reading all ports under one name (BRIEF §6) would
 * then send everything twice — a scene toggled on and off by one press. So, per controller: a message
 * identical to one that came from **another** port less than [windowMs] ago, and not yet matched by a
 * copy from this port, is a copy and is dropped. Messages from the same port are never dropped (a pad
 * pressed twice quickly stays two presses), and controllers that play different things on different
 * ports are not affected. Decided with the user on 2026-12-22.
 *
 * One filter per controller; calls must not overlap (the platform serializes a controller's ports).
 */
class MidiDuplicateFilter(private val windowMs: Long = DEFAULT_WINDOW_MS) {

    private class Seen(val port: Int, val data: IntArray, val time: Long) {
        /** Ports whose copy of this message already came (the original's port included). */
        val ports = mutableSetOf(port)
    }

    private val recent = ArrayDeque<Seen>()

    /** True when [data] from [port] at [timeMs] must be passed on; false for a copy. */
    fun accept(port: Int, data: IntArray, timeMs: Long): Boolean {
        while (recent.isNotEmpty() && (timeMs - recent.first().time > windowMs || recent.size > MAX_RECENT)) {
            recent.removeFirst()
        }
        val original = recent.firstOrNull { port !in it.ports && it.data.contentEquals(data) }
        if (original != null) {
            original.ports += port
            return false
        }
        recent.addLast(Seen(port, data, timeMs))
        return true
    }

    companion object {
        /** Mirrored copies arrive within the same USB transfer; 50 ms leaves room for thread delays. */
        const val DEFAULT_WINDOW_MS: Long = 50
        private const val MAX_RECENT = 512
    }
}
