package br.com.moonaudio.moonlightcontrol.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class MidiDuplicateFilterTest {

    private val on = intArrayOf(0x90, 32, 49)
    private val off = intArrayOf(0x80, 32, 64)

    /** Feeds (port, message, time) in order; returns the ones passed on as "port:bytes". */
    private fun run(filter: MidiDuplicateFilter, vararg events: Triple<Int, IntArray, Long>): List<String> =
        events.filter { (port, data, t) -> filter.accept(port, data, t) }
            .map { (port, data, _) -> "$port:${data.toList()}" }

    @Test
    fun mirroredPortsLikeTheSmcPadPassEachMessageOnce() {
        // What the tablet logged: every message on port 0 and port 1, in either order.
        val passed = run(
            MidiDuplicateFilter(),
            Triple(0, on, 0), Triple(1, on, 1),
            Triple(1, off, 200), Triple(0, off, 201),
        )
        assertEquals(listOf("0:[144, 32, 49]", "1:[128, 32, 64]"), passed)
    }

    @Test
    fun threeMirroredPortsStillOnce() {
        val passed = run(MidiDuplicateFilter(), Triple(0, on, 0), Triple(1, on, 1), Triple(2, on, 2))
        assertEquals(1, passed.size)
    }

    @Test
    fun theSamePortIsNeverFiltered() {
        // A pad pressed twice very quickly on a controller with one port: two presses.
        val passed = run(
            MidiDuplicateFilter(),
            Triple(0, on, 0), Triple(0, off, 5), Triple(0, on, 10), Triple(0, off, 15),
        )
        assertEquals(4, passed.size)
    }

    @Test
    fun quickRepeatsOnMirroredPortsAreKeptOneForOne() {
        // A knob sending 4, 4 on both ports: two values, each copy matched once.
        val cc = intArrayOf(0xB0, 32, 4)
        val passed = run(
            MidiDuplicateFilter(),
            Triple(0, cc, 0), Triple(1, cc, 0), Triple(0, cc, 1), Triple(1, cc, 1),
        )
        assertEquals(listOf("0:[176, 32, 4]", "0:[176, 32, 4]"), passed)
    }

    @Test
    fun aFastKnobOnMirroredPortsKeepsEveryValueInOrder() {
        val filter = MidiDuplicateFilter()
        val passed = mutableListOf<Int>()
        for (v in 0..20) {
            val m = intArrayOf(0xB0, 31, v)
            if (filter.accept(0, m, v.toLong())) passed += v
            if (filter.accept(1, m, v.toLong())) passed += v
        }
        assertEquals((0..20).toList(), passed)
    }

    @Test
    fun differentContentOnDifferentPortsIsNotAffected() {
        val passed = run(
            MidiDuplicateFilter(),
            Triple(0, on, 0), Triple(1, intArrayOf(0xB0, 1, 64), 0), Triple(1, intArrayOf(0x90, 33, 49), 1),
        )
        assertEquals(3, passed.size)
    }

    @Test
    fun anIdenticalMessageOnAnotherPortAfterTheWindowIsNew() {
        val filter = MidiDuplicateFilter(windowMs = 50)
        val passed = run(filter, Triple(0, on, 0), Triple(1, on, 51))
        assertEquals(2, passed.size)
    }

    @Test
    fun aCopyMatchesOnlyOnce() {
        // Port 1's second identical message is not a copy of port 0's only one.
        val passed = run(MidiDuplicateFilter(), Triple(0, on, 0), Triple(1, on, 1), Triple(1, on, 2))
        assertEquals(listOf("0:[144, 32, 49]", "1:[144, 32, 49]"), passed)
    }

    @Test
    fun floodsDoNotGrowWithoutLimit() {
        val filter = MidiDuplicateFilter(windowMs = 1_000_000)
        repeat(5_000) { filter.accept(0, intArrayOf(0xB0, 1, it % 128), 0) }
        // Still filters a copy of a recent message.
        assertEquals(false, filter.accept(1, intArrayOf(0xB0, 1, 4999 % 128), 0))
    }
}
