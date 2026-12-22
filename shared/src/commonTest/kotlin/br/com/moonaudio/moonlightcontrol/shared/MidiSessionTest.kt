package br.com.moonaudio.moonlightcontrol.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A fake MIDI source: devices are plugged and unplugged by the test, openings answered by it. */
class FakeMidiSource : MidiSource {
    var listener: MidiSource.Listener? = null
    val connected = linkedMapOf<String, MidiDeviceDescription>()
    val outputPorts = mutableMapOf<String, Int>()
    val receivers = mutableMapOf<Pair<String, Int>, (ByteArray, Int, Int) -> Unit>()
    val pendingOpen = mutableMapOf<String, (MidiHandle?) -> Unit>()
    val openCalls = mutableListOf<String>()
    val closed = mutableListOf<String>()
    var autoOpen = true
    var watchCalls = 0

    override fun watch(listener: MidiSource.Listener) {
        watchCalls++
        this.listener = listener
        connected.values.toList().forEach(listener::onDeviceAdded)
    }

    override fun unwatch() {
        listener = null
    }

    override fun open(
        id: String,
        receiverFor: (port: Int) -> (ByteArray, Int, Int) -> Unit,
        opened: (MidiHandle?) -> Unit,
    ) {
        openCalls += id
        pendingOpen[id] = { handle ->
            if (handle != null) for (p in 0 until (outputPorts[id] ?: 1)) receivers[id to p] = receiverFor(p)
            opened(handle)
        }
        if (autoOpen) finishOpen(id)
    }

    fun finishOpen(id: String, ok: Boolean = true) {
        val done = pendingOpen.remove(id) ?: return
        done(if (ok) MidiHandle { closed += id } else null)
    }

    fun plug(id: String, name: String, ports: Int = 1) {
        val device = MidiDeviceDescription(id, name)
        connected[id] = device
        outputPorts[id] = ports
        listener?.onDeviceAdded(device)
    }

    fun unplug(id: String) {
        connected.remove(id)
        listener?.onDeviceRemoved(id)
    }

    fun play(id: String, port: Int = 0, vararg bytes: Int) {
        receivers[id to port]?.invoke(ByteArray(bytes.size) { bytes[it].toByte() }, 0, bytes.size)
    }
}

class RecordingSink : MidiSink {
    val events = mutableListOf<String>()
    override fun ports(names: List<String>) {
        events += "ports $names"
    }

    override fun message(port: String, data: IntArray) {
        events += "midi $port ${data.toList()}"
    }
}

class MidiSessionTest {

    private val source = FakeMidiSource()
    private val sink = RecordingSink()
    private val session = MidiSession(source, sink)

    @Test
    fun startAnswersAtOnceEvenWithNoController() {
        session.start()
        assertEquals(listOf("ports []"), sink.events)
        assertTrue(session.isReading)
    }

    @Test
    fun controllersPresentAtStartAreListedOnceThenOpened() {
        source.plug("1", "SMC-PAD")
        source.plug("2", "nanoKONTROL")
        session.start()
        assertEquals(listOf("ports [SMC-PAD, nanoKONTROL]"), sink.events)
        assertEquals(listOf("1", "2"), source.openCalls)
        source.play("1", 0, 0x90, 36, 100)
        assertEquals("midi SMC-PAD [144, 36, 100]", sink.events.last())
    }

    @Test
    fun hotPlugAnnouncesThePortBeforeItsFirstMessage() {
        session.start()
        source.plug("1", "SMC-PAD")
        source.play("1", 0, 0x90, 36, 100)
        assertEquals(listOf("ports []", "ports [SMC-PAD]", "midi SMC-PAD [144, 36, 100]"), sink.events)
    }

    @Test
    fun startTwiceAnswersAgainAndOpensNothingTwice() {
        source.plug("1", "SMC-PAD")
        session.start()
        session.start()
        assertEquals(listOf("ports [SMC-PAD]", "ports [SMC-PAD]"), sink.events)
        assertEquals(listOf("1"), source.openCalls)
        assertEquals(1, source.watchCalls)
    }

    @Test
    fun allOutputPortsGoOutUnderTheDeviceNameWithAFramerEach() {
        source.plug("1", "SMC-PAD", ports = 3)
        session.start()
        // Port 0 starts a note, port 2 sends a whole one, then port 0 finishes: never mixed.
        source.play("1", 0, 0x90, 36)
        source.play("1", 2, 0xB0, 1, 64)
        source.play("1", 0, 100)
        assertEquals(
            listOf("ports [SMC-PAD]", "midi SMC-PAD [176, 1, 64]", "midi SMC-PAD [144, 36, 100]"),
            sink.events,
        )
    }

    @Test
    fun aControllerMirroringTwoPortsIsHeardOnce() {
        var now = 0L
        val session = MidiSession(source, sink, nowMs = { now })
        source.plug("9", "SINCO", ports = 3)
        session.start()
        // The SMC-PAD over USB: ports 0 and 1 carry the same stream, port 2 is silent.
        source.play("9", 0, 0x90, 0x20, 0x31); source.play("9", 1, 0x90, 0x20, 0x31)
        now = 300
        source.play("9", 1, 0x80, 0x20, 0x40); source.play("9", 0, 0x80, 0x20, 0x40)
        now = 600
        for (v in 1..3) { source.play("9", 0, 0xB0, 0x20, v); source.play("9", 1, 0xB0, 0x20, v) }
        assertEquals(
            listOf(
                "ports [SINCO]",
                "midi SINCO [144, 32, 49]",
                "midi SINCO [128, 32, 64]",
                "midi SINCO [176, 32, 1]",
                "midi SINCO [176, 32, 2]",
                "midi SINCO [176, 32, 3]",
            ),
            sink.events,
        )
    }

    @Test
    fun twinsGetDistinctNames() {
        source.plug("1", "SMC-PAD")
        source.plug("2", "SMC-PAD")
        session.start()
        assertEquals(listOf("ports [SMC-PAD, SMC-PAD #2]"), sink.events)
    }

    @Test
    fun unpluggingWhileAPadIsHeldAnnouncesTheNewListAtOnce() {
        source.plug("1", "SMC-PAD")
        session.start()
        source.play("1", 0, 0x90, 36, 100) // pad held
        source.unplug("1")
        assertEquals("ports []", sink.events.last())
        assertEquals(listOf("1"), source.closed)
    }

    @Test
    fun stopClosesEverythingAndNothingIsSentAfter() {
        source.plug("1", "SMC-PAD")
        session.start()
        source.play("1", 0, 0x90, 36) // half a message
        session.stop()
        val before = sink.events.toList()
        source.play("1", 0, 100) // late bytes from the closed port
        source.plug("2", "Other")
        assertEquals(before, sink.events)
        assertEquals(listOf("1"), source.closed)
        assertFalse(session.isReading)
    }

    @Test
    fun stopWhileOpeningClosesTheDeviceWhenItAnswers() {
        source.autoOpen = false
        source.plug("1", "SMC-PAD")
        session.start()
        session.stop()
        source.finishOpen("1")
        assertEquals(listOf("1"), source.closed)
        assertEquals(listOf("ports [SMC-PAD]"), sink.events)
    }

    @Test
    fun deviceGoneBeforeOpeningIsRemovedFromTheList() {
        source.autoOpen = false
        session.start()
        source.plug("1", "SMC-PAD")
        source.finishOpen("1", ok = false)
        assertEquals(listOf("ports []", "ports [SMC-PAD]", "ports []"), sink.events)
    }

    @Test
    fun unpluggedWhileOpeningIsClosedWhenItAnswers() {
        source.autoOpen = false
        session.start()
        source.plug("1", "SMC-PAD")
        source.unplug("1")
        source.finishOpen("1")
        assertEquals(listOf("1"), source.closed)
        assertEquals("ports []", sink.events.last())
    }

    @Test
    fun startAgainAfterStopReopens() {
        source.plug("1", "SMC-PAD")
        session.start()
        session.stop()
        session.start()
        assertEquals(listOf("1", "1"), source.openCalls)
        assertEquals(listOf("ports [SMC-PAD]", "ports [SMC-PAD]"), sink.events)
    }

    @Test
    fun atMostSixteenControllers() {
        repeat(20) { source.plug("$it", "Pad") }
        session.start()
        assertEquals(MidiPortNames.MAX_DEVICES, source.openCalls.size)
    }

    @Test
    fun backgroundPausesWithAnEmptyListAndResumes() {
        source.plug("1", "SMC-PAD")
        session.start()
        session.pause()
        assertEquals("ports []", sink.events.last())
        assertFalse(session.isReading)
        assertEquals(listOf("1"), source.closed)
        session.resume()
        assertTrue(session.isReading)
        assertEquals("ports [SMC-PAD]", sink.events.last())
    }

    @Test
    fun resumeDoesNothingWhenNotPausedAndStopForgetsThePause() {
        session.resume()
        assertEquals(emptyList(), sink.events)
        session.start()
        session.pause()
        session.stop()
        session.resume()
        assertFalse(session.isReading)
    }

    @Test
    fun aStopBeforeAnyStartIsHarmless() {
        session.stop()
        session.pause()
        assertEquals(emptyList(), sink.events)
    }
}
