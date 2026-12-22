package br.com.moonaudio.moonlightcontrol.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class MidiOutboxTest {

    private fun msg(port: String, vararg data: Int) = MidiOutgoing.Message(port, data)

    @Test
    fun orderIsKeptAndDrainEmpties() {
        val box = MidiOutbox()
        box.add(MidiOutgoing.Ports(listOf("A")))
        box.add(msg("A", 0x90, 36, 100))
        box.add(msg("A", 0x80, 36, 0))
        assertEquals(
            listOf(MidiOutgoing.Ports(listOf("A")), msg("A", 0x90, 36, 100), msg("A", 0x80, 36, 0)),
            box.drain(),
        )
        assertEquals(0, box.size)
    }

    @Test
    fun aKnobKeepsOnlyItsNewestValueWhileQueued() {
        val box = MidiOutbox()
        for (v in 0..50) box.add(msg("A", 0xB0, 7, v))
        assertEquals(listOf(msg("A", 0xB0, 7, 50)), box.drain())
    }

    @Test
    fun notesAreNeverMerged() {
        val box = MidiOutbox()
        box.add(msg("A", 0x90, 36, 100))
        box.add(msg("A", 0x90, 36, 0))
        box.add(msg("A", 0x90, 36, 100))
        assertEquals(3, box.drain().size)
    }

    @Test
    fun onlyTheSameKnobRightBeforeIsReplaced() {
        val box = MidiOutbox()
        box.add(msg("A", 0xB0, 7, 1))
        box.add(msg("A", 0xB0, 8, 1)) // another knob
        box.add(msg("A", 0xB0, 7, 2)) // not adjacent to the first: kept in order
        box.add(msg("B", 0xB0, 7, 3)) // another port
        box.add(msg("B", 0xB1, 7, 4)) // another channel
        box.add(msg("B", 0xB1, 7, 5)) // replaces the one before
        assertEquals(
            listOf(msg("A", 0xB0, 7, 1), msg("A", 0xB0, 8, 1), msg("A", 0xB0, 7, 2), msg("B", 0xB0, 7, 3), msg("B", 0xB1, 7, 5)),
            box.drain(),
        )
    }

    @Test
    fun aNoteBetweenKnobValuesStopsTheMerge() {
        val box = MidiOutbox()
        box.add(msg("A", 0xB0, 7, 1))
        box.add(msg("A", 0x90, 36, 100))
        box.add(msg("A", 0xB0, 7, 2))
        assertEquals(3, box.drain().size)
    }

    @Test
    fun portListsAreNeverMerged() {
        val box = MidiOutbox()
        box.add(MidiOutgoing.Ports(listOf("A")))
        box.add(MidiOutgoing.Ports(emptyList()))
        assertEquals(2, box.drain().size)
    }
}
