package br.com.moonaudio.moonlightcontrol.shared

/**
 * Turns the raw bytes of one MIDI output port into whole messages (BRIEF §6, feature "midi").
 *
 * Bytes arrive in any chunks: several messages at once, a message in pieces, running status (the
 * status byte left out when it repeats), real-time bytes (clock, active sensing…) even in the middle
 * of a message. Only what the server uses is emitted: note off/on (0x80–0x9F), control change (0xB0–0xBF)
 * and program change (0xC0–0xCF), exactly as they came (a note on with velocity 0 stays a note on).
 * Everything else is consumed and dropped: real-time bytes, system exclusive, system common messages
 * with their data bytes, aftertouch, pitch bend, and data bytes with no status before them.
 *
 * One framer per port, used by one thread at a time: two ports' bytes must never be mixed.
 */
class MidiFramer {
    /** Channel status reused by running status; 0 = none. */
    private var runningStatus = 0

    /** Status of the message being assembled; 0 = none. */
    private var status = 0
    private val data = IntArray(2)
    private var count = 0
    private var inSysex = false

    /** Data bytes of a system common message still to swallow. */
    private var skip = 0

    /** Feeds [length] bytes of [bytes] from [offset]; [emit] gets each whole message kept. */
    fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size, emit: (IntArray) -> Unit) {
        for (i in offset until offset + length) feed(bytes[i].toInt() and 0xFF, emit)
    }

    private fun feed(b: Int, emit: (IntArray) -> Unit) {
        when {
            b >= 0xF8 -> Unit // real-time: may appear anywhere, changes nothing
            b == 0xF0 -> { // system exclusive starts: everything until its end is dropped
                inSysex = true
                status = 0
                runningStatus = 0
                skip = 0
            }
            b == 0xF7 -> { // end of exclusive
                inSysex = false
                status = 0
            }
            b >= 0xF1 -> { // system common (F1–F6): cancels running status; skip its data bytes
                inSysex = false
                status = 0
                runningStatus = 0
                skip = when (b) {
                    0xF1, 0xF3 -> 1
                    0xF2 -> 2
                    else -> 0
                }
            }
            b >= 0x80 -> { // channel message status
                inSysex = false
                skip = 0
                status = b
                runningStatus = b
                count = 0
            }
            else -> data(b, emit)
        }
    }

    private fun data(b: Int, emit: (IntArray) -> Unit) {
        if (inSysex) return
        if (skip > 0) {
            skip--
            return
        }
        if (status == 0) {
            if (runningStatus == 0) return // garbage: data with no status
            status = runningStatus
            count = 0
        }
        data[count++] = b
        if (count < dataLength(status)) return
        if (isKept(status)) {
            emit(if (count == 1) intArrayOf(status, data[0]) else intArrayOf(status, data[0], data[1]))
        }
        status = 0 // the next data byte starts a new message (running status)
        count = 0
    }

    private fun dataLength(status: Int): Int = when (status and 0xF0) {
        0xC0, 0xD0 -> 1
        else -> 2
    }

    companion object {
        /** Note off/on, control change, program change. */
        fun isKept(status: Int): Boolean = when (status and 0xF0) {
            0x80, 0x90, 0xB0, 0xC0 -> true
            else -> false
        }
    }
}
