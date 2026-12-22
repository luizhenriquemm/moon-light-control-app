package br.com.moonaudio.moonlightcontrol.shared

/**
 * Names of MIDI controllers as the page sees them in `midiPorts` (BRIEF §6). The server remembers a
 * controller by its name, so a name must come from what the device says about itself (product
 * name first), never from a connection number; equal controllers are told apart by a suffix.
 */
object MidiPortNames {
    const val MAX_LENGTH: Int = 100
    const val MAX_DEVICES: Int = 16
    const val FALLBACK: String = "MIDI"

    /**
     * The first usable candidate (e.g. product name, then device name, then Bluetooth name), trimmed,
     * inner runs of white space made one space, at most [MAX_LENGTH] characters; [FALLBACK] when none.
     */
    fun baseName(vararg candidates: String?): String {
        val name = candidates.asSequence()
            .mapNotNull { it?.trim()?.replace(Regex("\\s+"), " ") }
            .firstOrNull { it.isNotEmpty() }
            ?: FALLBACK
        return name.take(MAX_LENGTH).trimEnd()
    }

    /**
     * [base] itself if no port in [taken] has it, else `"<base> #2"`, `"<base> #3"`… (shortening the
     * base so the whole stays within [MAX_LENGTH]).
     */
    fun unique(base: String, taken: Collection<String>): String {
        if (base !in taken) return base
        var n = 2
        while (true) {
            val suffix = " #$n"
            val candidate = base.take(MAX_LENGTH - suffix.length).trimEnd() + suffix
            if (candidate !in taken) return candidate
            n++
        }
    }
}
