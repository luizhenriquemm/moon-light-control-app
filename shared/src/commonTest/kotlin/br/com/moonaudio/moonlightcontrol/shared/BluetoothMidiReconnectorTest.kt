package br.com.moonaudio.moonlightcontrol.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A fake clock: timers run when the test advances time. */
class FakeScheduler : Scheduler {
    var now = 0L
    private val timers = mutableListOf<Triple<Long, Int, () -> Unit>>()
    private var seq = 0

    override fun schedule(delayMs: Long, action: () -> Unit): Cancellable {
        val entry = Triple(now + delayMs, seq++, action)
        timers += entry
        return Cancellable { timers.remove(entry) }
    }

    fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = timers.filter { it.first <= end }.minWithOrNull(compareBy({ it.first }, { it.second })) ?: break
            timers.remove(next)
            now = next.first
            next.third()
        }
        now = end
    }

    val pending: Int get() = timers.size
}

/** A fake opener: every attempt waits for the test to answer it. */
class FakeOpener : BluetoothMidiOpener {
    val attempts = mutableListOf<String>()
    private val waiting = mutableMapOf<String, (BluetoothMidiConnection?) -> Unit>()
    val closed = mutableListOf<String>()

    override fun open(id: String, result: (BluetoothMidiConnection?) -> Unit) {
        attempts += id
        waiting[id] = result
    }

    fun succeed(id: String) = waiting.remove(id)!!.invoke(BluetoothMidiConnection { closed += id })
    fun fail(id: String) = waiting.remove(id)!!.invoke(null)
    fun isWaiting(id: String) = id in waiting
}

class BluetoothMidiReconnectorTest {

    private val clock = FakeScheduler()
    private val opener = FakeOpener()
    private var changes = 0
    private val r = BluetoothMidiReconnector(clock, opener, onChange = { changes++ })
    private val pad = "FE:9B:A7:A0:1A:8D"

    @Test
    fun connectsOnlyWhileReading() {
        r.setDevices(listOf(pad))
        assertEquals(emptyList(), opener.attempts)
        r.start()
        assertEquals(listOf(pad), opener.attempts)
        opener.succeed(pad)
        assertTrue(r.isConnected(pad))
        assertEquals(1, changes)
    }

    @Test
    fun failsThenSucceedsAfterFiveSeconds() {
        r.setDevices(listOf(pad))
        r.start()
        opener.fail(pad)
        assertFalse(r.isConnected(pad))
        clock.advance(4_999)
        assertEquals(1, opener.attempts.size)
        clock.advance(1)
        assertEquals(2, opener.attempts.size)
        opener.succeed(pad)
        assertTrue(r.isConnected(pad))
    }

    @Test
    fun anAttemptWithNoAnswerTimesOutAndIsRetried() {
        r.setDevices(listOf(pad))
        r.start()
        clock.advance(BluetoothMidiReconnector.ATTEMPT_TIMEOUT_MS + BluetoothMidiReconnector.RETRY_MS)
        assertEquals(2, opener.attempts.size)
        // The first attempt answers very late: closed, the current attempt goes on.
        // (The fake keeps only the latest callback per id; answer it.)
        opener.succeed(pad)
        assertTrue(r.isConnected(pad))
    }

    @Test
    fun aDropIsRetried() {
        r.setDevices(listOf(pad))
        r.start()
        opener.succeed(pad)
        r.dropped(pad)
        assertFalse(r.isConnected(pad))
        assertEquals(2, changes) // connected, then disconnected
        clock.advance(5_000)
        assertEquals(2, opener.attempts.size)
    }

    @Test
    fun stopDuringARetryStopsTrying() {
        r.setDevices(listOf(pad))
        r.start()
        opener.fail(pad)
        r.stop()
        clock.advance(60_000)
        assertEquals(1, opener.attempts.size)
        assertEquals(0, clock.pending)
    }

    @Test
    fun stopClosesConnectionsAndALateAnswerIsClosed() {
        val other = "00:11:22:33:44:55"
        r.setDevices(listOf(pad, other))
        r.start()
        opener.succeed(pad)
        r.stop()
        assertEquals(listOf(pad), opener.closed)
        assertFalse(r.isConnected(pad))
        opener.succeed(other) // answered after stop
        assertEquals(listOf(pad, other), opener.closed)
        assertFalse(r.isConnected(other))
    }

    @Test
    fun forgetWhileConnectedClosesIt() {
        r.setDevices(listOf(pad))
        r.start()
        opener.succeed(pad)
        r.setDevices(emptyList())
        assertEquals(listOf(pad), opener.closed)
        clock.advance(60_000)
        assertEquals(1, opener.attempts.size)
    }

    @Test
    fun forgetWhileConnectingClosesTheLateAnswer() {
        r.setDevices(listOf(pad))
        r.start()
        r.setDevices(emptyList())
        opener.succeed(pad)
        assertEquals(listOf(pad), opener.closed)
        assertFalse(r.isConnected(pad))
    }

    @Test
    fun aControllerAddedWhileReadingConnectsAtOnce() {
        r.start()
        r.setDevices(listOf(pad))
        assertEquals(listOf(pad), opener.attempts)
    }

    @Test
    fun bluetoothOffClosesAndOnReconnects() {
        r.setDevices(listOf(pad))
        r.start()
        opener.succeed(pad)
        r.setBluetoothOn(false)
        assertEquals(listOf(pad), opener.closed)
        clock.advance(60_000)
        assertEquals(1, opener.attempts.size)
        r.setBluetoothOn(true)
        assertEquals(2, opener.attempts.size)
    }

    @Test
    fun startTwiceOpensNothingTwice() {
        r.setDevices(listOf(pad))
        r.start()
        r.start()
        assertEquals(1, opener.attempts.size)
        assertTrue(opener.isWaiting(pad))
    }
}
