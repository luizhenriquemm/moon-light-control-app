package br.com.moonaudio.moonlightcontrol.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class MidiFramerTest {

    private fun frame(vararg chunks: IntArray, framer: MidiFramer = MidiFramer()): List<List<Int>> {
        val out = mutableListOf<List<Int>>()
        for (chunk in chunks) {
            framer.feed(ByteArray(chunk.size) { chunk[it].toByte() }) { out += it.toList() }
        }
        return out
    }

    private fun bytes(vararg b: Int) = b

    @Test
    fun severalMessagesInOneBuffer() {
        assertEquals(
            listOf(listOf(0x90, 36, 100), listOf(0x80, 36, 0), listOf(0xB0, 7, 64)),
            frame(bytes(0x90, 36, 100, 0x80, 36, 0, 0xB0, 7, 64)),
        )
    }

    @Test
    fun messageSplitAcrossBuffers() {
        assertEquals(
            listOf(listOf(0x99, 40, 127), listOf(0xB3, 1, 2)),
            frame(bytes(0x99), bytes(40), bytes(127, 0xB3, 1), bytes(2)),
        )
    }

    @Test
    fun runningStatusRepeatsTheStatus() {
        assertEquals(
            listOf(listOf(0x90, 36, 100), listOf(0x90, 38, 90), listOf(0x90, 36, 0)),
            frame(bytes(0x90, 36, 100, 38, 90), bytes(36, 0)),
        )
        // Also for control changes (a knob sending many values).
        assertEquals(
            listOf(listOf(0xB0, 7, 1), listOf(0xB0, 7, 2), listOf(0xB0, 7, 3)),
            frame(bytes(0xB0, 7, 1, 7, 2, 7, 3)),
        )
    }

    @Test
    fun noteOnWithVelocityZeroIsPassedAsItCame() {
        assertEquals(listOf(listOf(0x90, 36, 0)), frame(bytes(0x90, 36, 0)))
    }

    @Test
    fun realTimeBytesInTheMiddleAreDropped() {
        assertEquals(
            listOf(listOf(0x90, 36, 100), listOf(0x90, 37, 101)),
            frame(bytes(0xF8, 0x90, 0xF8, 36, 0xFE, 100, 0xF8, 37, 0xFA, 101, 0xFF)),
        )
    }

    @Test
    fun clockFloodAloneProducesNothing() {
        assertEquals(emptyList(), frame(IntArray(500) { 0xF8 }))
    }

    @Test
    fun sysexIsSkippedEvenAcrossBuffers() {
        assertEquals(
            listOf(listOf(0x90, 36, 100), listOf(0xB0, 1, 2)),
            frame(bytes(0x90, 36, 100, 0xF0, 0x7E, 1, 2), bytes(3, 4, 0xF7), bytes(0xB0, 1, 2)),
        )
    }

    @Test
    fun sysexCancelsRunningStatus() {
        // After a sysex, data bytes without a new status are garbage.
        assertEquals(listOf(listOf(0x90, 36, 100)), frame(bytes(0x90, 36, 100, 0xF0, 1, 0xF7, 38, 90)))
    }

    @Test
    fun programChangeHasOneDataByte() {
        assertEquals(
            listOf(listOf(0xC0, 5), listOf(0xC0, 6), listOf(0x90, 1, 2)),
            frame(bytes(0xC0, 5, 6, 0x90, 1, 2)),
        )
    }

    @Test
    fun garbageAtTheStartIsDropped() {
        assertEquals(listOf(listOf(0x90, 36, 100)), frame(bytes(12, 34, 56, 0x90, 36, 100)))
    }

    @Test
    fun aftertouchAndPitchBendAreParsedAndDropped() {
        assertEquals(
            listOf(listOf(0x90, 36, 100), listOf(0x80, 36, 0)),
            frame(bytes(0xA0, 36, 50, 0x90, 36, 100, 0xD0, 70, 0xE0, 0, 64, 0x80, 36, 0)),
        )
        // Running status of a dropped message stays dropped and keeps the framing right.
        assertEquals(listOf(listOf(0xB0, 1, 2)), frame(bytes(0xE0, 0, 64, 1, 65, 0xB0, 1, 2)))
    }

    @Test
    fun systemCommonMessagesAndTheirDataAreDropped() {
        assertEquals(
            listOf(listOf(0x90, 1, 2)),
            frame(bytes(0xF2, 10, 20, 0xF3, 5, 0xF1, 7, 0xF6, 0x90, 1, 2)),
        )
    }

    @Test
    fun aNewStatusInTheMiddleOfAMessageWins() {
        assertEquals(listOf(listOf(0xB0, 7, 64)), frame(bytes(0x90, 36, 0xB0, 7, 64)))
    }

    @Test
    fun framersAreIndependent() {
        val a = MidiFramer()
        val b = MidiFramer()
        val out = mutableListOf<List<Int>>()
        a.feed(byteArrayOf(0x90.toByte(), 36)) { out += it.toList() }
        b.feed(byteArrayOf(0xB0.toByte(), 7, 64)) { out += it.toList() }
        a.feed(byteArrayOf(100)) { out += it.toList() }
        assertEquals(listOf(listOf(0xB0, 7, 64), listOf(0x90, 36, 100)), out)
    }

    @Test
    fun offsetAndLengthAreRespected() {
        val out = mutableListOf<List<Int>>()
        MidiFramer().feed(byteArrayOf(0, 0, 0x90.toByte(), 36, 100, 0x80.toByte()), offset = 2, length = 3) { out += it.toList() }
        assertEquals(listOf(listOf(0x90, 36, 100)), out)
    }
}
