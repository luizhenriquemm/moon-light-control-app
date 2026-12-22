package br.com.moonaudio.moonlightcontrol.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class MidiPortNamesTest {

    @Test
    fun firstUsableCandidateTrimmed() {
        assertEquals("SMC-PAD", MidiPortNames.baseName("  SMC-PAD  ", "USB MIDI 3"))
        assertEquals("SINCO", MidiPortNames.baseName(null, " ", "SINCO"))
        assertEquals("M-VAVE SMC PAD", MidiPortNames.baseName("M-VAVE \t SMC\nPAD"))
    }

    @Test
    fun missingNameIsMidi() {
        assertEquals("MIDI", MidiPortNames.baseName())
        assertEquals("MIDI", MidiPortNames.baseName(null, "", "   "))
    }

    @Test
    fun longNamesAreCut() {
        assertEquals("x".repeat(100), MidiPortNames.baseName("x".repeat(250)))
        assertEquals(100, MidiPortNames.baseName("a ".repeat(80)).length.coerceAtLeast(100))
    }

    @Test
    fun twinsGetANumber() {
        assertEquals("SMC-PAD", MidiPortNames.unique("SMC-PAD", emptyList()))
        assertEquals("SMC-PAD #2", MidiPortNames.unique("SMC-PAD", listOf("SMC-PAD")))
        assertEquals("SMC-PAD #3", MidiPortNames.unique("SMC-PAD", listOf("SMC-PAD", "SMC-PAD #2")))
        // A gap is reused.
        assertEquals("SMC-PAD #2", MidiPortNames.unique("SMC-PAD", listOf("SMC-PAD", "SMC-PAD #3")))
    }

    @Test
    fun twinsOfALongNameStayWithinTheLimit() {
        val long = "y".repeat(100)
        val second = MidiPortNames.unique(long, listOf(long))
        assertEquals(100, second.length)
        assertEquals(true, second.endsWith(" #2"))
    }
}
