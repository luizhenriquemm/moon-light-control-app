package br.com.moonaudio.moonlightcontrol.midi

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidi
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiDeviceStatus
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiState
import br.com.moonaudio.moonlightcontrol.shared.BluetoothMidiStatus
import androidx.lifecycle.Lifecycle
import br.com.moonaudio.moonlightcontrol.shared.MidiDeviceDescription
import br.com.moonaudio.moonlightcontrol.shared.MidiKeepAlive
import br.com.moonaudio.moonlightcontrol.shared.MidiHandle
import br.com.moonaudio.moonlightcontrol.shared.MidiSource
import br.com.moonaudio.moonlightcontrol.testutil.TestResponse
import br.com.moonaudio.moonlightcontrol.testutil.TestServer
import br.com.moonaudio.moonlightcontrol.ui.ConsoleScreen
import br.com.moonaudio.moonlightcontrol.ui.MoonLightTheme
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** A fake controller source for the page tests: plug/unplug on the main thread, play from anywhere. */
private class PageFakeSource : MidiSource {
    var listener: MidiSource.Listener? = null
    val connected = linkedMapOf<String, MidiDeviceDescription>()
    val receivers = mutableMapOf<String, (ByteArray, Int, Int) -> Unit>()

    @Volatile var watching = false

    @Volatile var closedCount = 0

    override fun watch(listener: MidiSource.Listener) {
        watching = true
        this.listener = listener
        connected.values.toList().forEach(listener::onDeviceAdded)
    }

    override fun unwatch() {
        watching = false
        listener = null
    }

    override fun open(id: String, receiverFor: (Int) -> (ByteArray, Int, Int) -> Unit, opened: (MidiHandle?) -> Unit) {
        receivers[id] = receiverFor(0)
        opened(MidiHandle { closedCount++ })
    }

    fun plug(id: String, name: String) {
        val d = MidiDeviceDescription(id, name)
        connected[id] = d
        listener?.onDeviceAdded(d)
    }

    fun play(id: String, vararg bytes: Int) {
        receivers[id]?.invoke(ByteArray(bytes.size) { bytes[it].toByte() }, 0, bytes.size)
    }
}

/** A fake Bluetooth side: two remembered controllers, the first connected. */
private class FakeBluetooth : BluetoothMidi {
    var devices = mutableListOf(
        BluetoothMidiDeviceStatus("FE:9B:A7:A0:1A:8D", "SMC-PAD", true),
        BluetoothMidiDeviceStatus("00:11:22:33:44:55", "Pad", false),
    )
    @Volatile var reading = false
    @Volatile var adds = 0
    override val status get() = BluetoothMidiStatus(BluetoothMidiState.ON, devices.toList())
    override var onChange: (() -> Unit)? = null
    override fun startReading() { reading = true }
    override fun stopReading() { reading = false }
    override fun add() { adds++; onChange?.invoke() } // the user cancelled the picker
    override fun forget(id: String) {
        devices.removeAll { it.id == id }
        onChange?.invoke()
    }
}

/** A fake keep-alive: records what the app asks; [allow] = whether the platform lets it start. */
private class FakeKeepAlive(val allow: Boolean = true) : MidiKeepAlive {
    val events = java.util.Collections.synchronizedList(mutableListOf<String>())
    var onStop: (() -> Unit)? = null
    override fun start(): Boolean { events += "start"; return allow }
    override fun update(ports: List<String>) { events += "ports $ports" }
    override fun background(on: Boolean) { events += "background $on" }
    override fun stop() { events += "stop" }
}

/**
 * The MIDI part of the bridge end to end: a page served by [TestServer] speaks the protocol with the
 * app, which reads a fake controller source.
 */
@RunWith(AndroidJUnit4::class)
class MidiBridgePageTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val servers = mutableListOf<TestServer>()

    @After
    fun tearDown() = servers.forEach { it.close() }

    /** Sends midiStart after hello (unless ?nomidi), logs every MIDI message received. */
    private val page = """
        <html><body><script>
          window.log = [];
          window.hello = null;
          const app = window.MoonLightApp;
          if (!app) { window.noBridge = true; }
          else {
            window.send = (m) => app.postMessage(JSON.stringify(Object.assign({ v: 1 }, m)));
            app.addEventListener('message', (e) => {
              const m = JSON.parse(e.data);
              if (m.type === 'hello') {
                window.hello = m;
                if (!location.search.includes('nomidi')) app.postMessage(JSON.stringify({ v: 1, type: 'midiStart' }));
              } else {
                window.log.push(m);
              }
            });
            app.postMessage(JSON.stringify({ v: 1, type: 'ready' }));
            window.midiStop = () => app.postMessage(JSON.stringify({ v: 1, type: 'midiStop' }));
          }
        </script></body></html>
    """.trimIndent()

    private fun server() = TestServer.http { TestResponse(body = page) }.also { servers += it }

    private fun webView(): WebView {
        val ref = AtomicReference<WebView?>()
        compose.runOnUiThread { ref.set(find(compose.activity.window.decorView)) }
        return ref.get()!!
    }

    private fun find(view: View): WebView? = when (view) {
        is WebView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { find(view.getChildAt(it)) }
        else -> null
    }

    /** Evaluates [expression] in the page and returns its JSON value as text. */
    private fun js(expression: String): String {
        val result = AtomicReference("null")
        val latch = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView().evaluateJavascript(expression) { value ->
                result.set(value)
                latch.countDown()
            }
        }
        latch.await(15, TimeUnit.SECONDS)
        return result.get()
    }

    /** The page's log of MIDI messages. */
    private fun log(): List<JSONObject> {
        val text = js("JSON.stringify(window.log || [])")
        if (text == "null") return emptyList()
        // evaluateJavascript returns the string as a JSON string literal.
        val inner = JSONTokener(text).nextValue() as String
        val array = JSONArray(inner)
        return (0 until array.length()).map { array.getJSONObject(it) }
    }

    private fun waitForLog(timeoutMs: Long = 10_000, condition: (List<JSONObject>) -> Boolean) {
        compose.waitUntil(timeoutMs) { runCatching { condition(log()) }.getOrDefault(false) }
    }

    private fun JSONObject.type() = getString("type")
    private fun JSONObject.ports() = getJSONArray("ports").let { a -> (0 until a.length()).map { a.getString(it) } }
    private fun JSONObject.data() = getJSONArray("data").let { a -> (0 until a.length()).map { a.getInt(it) } }

    private fun open(
        source: PageFakeSource?,
        url: String,
        origin: String?,
        bluetooth: BluetoothMidi? = null,
        keepAlive: FakeKeepAlive? = null,
    ) {
        compose.setContent {
            MoonLightTheme {
                ConsoleScreen(
                    url = url,
                    origin = origin,
                    onExit = {},
                    midiSourceFactory = { source },
                    bluetoothMidiFactory = { bluetooth },
                    midiKeepAliveFactory = { onStop -> keepAlive?.also { it.onStop = onStop } },
                )
            }
        }
    }

    private fun toBackground() = compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
    private fun toForeground() = compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

    @Test
    fun withTheKeepAliveReadingGoesOnBehindAnotherApp() {
        val source = PageFakeSource()
        source.plug("1", "SINCO")
        val keepAlive = FakeKeepAlive()
        val server = server()
        open(source, server.origin + "/", server.origin, keepAlive = keepAlive)
        waitForLog { l -> l.any { it.type() == "midiPorts" && it.ports() == listOf("SINCO") } }
        assertTrue(js("JSON.stringify(window.hello.features)").contains("midiBackground"))
        assertTrue(keepAlive.events.contains("start"))

        toBackground()
        compose.waitUntil(5_000) { keepAlive.events.contains("background true") }
        assertTrue("reading goes on", source.watching)
        source.play("1", 0x90, 36, 100)
        toForeground()
        waitForLog { l -> l.any { it.type() == "midi" } }
        assertTrue("no [] while in the background", log().none { it.type() == "midiPorts" && it.ports().isEmpty() })
        assertTrue(keepAlive.events.contains("background false"))
    }

    @Test
    fun withoutTheKeepAliveBackgroundStillPauses() {
        val source = PageFakeSource()
        source.plug("1", "SINCO")
        val server = server()
        open(source, server.origin + "/", server.origin, keepAlive = FakeKeepAlive(allow = false))
        waitForLog { l -> l.any { it.type() == "midiPorts" && it.ports() == listOf("SINCO") } }
        toBackground()
        compose.waitUntil(5_000) { !source.watching }
        toForeground()
        compose.waitUntil(10_000) { source.watching }
        waitForLog { l -> l.count { it.type() == "midiPorts" && it.ports() == listOf("SINCO") } >= 2 }
        assertTrue(log().any { it.type() == "midiPorts" && it.ports().isEmpty() })
    }

    @Test
    fun stopInTheNotificationTellsThePageAndStops() {
        val source = PageFakeSource()
        source.plug("1", "SINCO")
        val keepAlive = FakeKeepAlive()
        val server = server()
        open(source, server.origin + "/", server.origin, keepAlive = keepAlive)
        waitForLog { l -> l.any { it.type() == "midiPorts" && it.ports() == listOf("SINCO") } }

        compose.runOnUiThread { keepAlive.onStop!!.invoke() }
        waitForLog { l -> l.any { it.type() == "midiStopped" } }
        val tail = log().takeLast(2)
        assertEquals("midiPorts", tail[0].type())
        assertEquals(0, tail[0].ports().size)
        assertEquals("midiStopped", tail[1].type())
        assertEquals("user", tail[1].getString("reason"))
        assertTrue(!source.watching)
        assertTrue(keepAlive.events.contains("stop"))

        val before = log().size
        source.play("1", 0x90, 36, 100)
        Thread.sleep(700)
        assertEquals("nothing after midiStopped", before, log().size)
    }

    private fun JSONObject.deviceIds() = getJSONArray("devices").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }

    @Test
    fun bluetoothListAndForgetWorkWithoutMidiStart() {
        val bluetooth = FakeBluetooth()
        val server = server()
        open(PageFakeSource(), server.origin + "/?nomidi=1", server.origin, bluetooth)
        compose.waitUntil(10_000) { js("window.hello !== null") == "true" }
        assertTrue(js("JSON.stringify(window.hello.features)").contains("midiBluetooth"))

        js("window.send({ type: 'midiBluetoothList' })")
        waitForLog { l -> l.any { it.type() == "midiBluetooth" } }
        val first = log().first { it.type() == "midiBluetooth" }
        assertEquals("on", first.getString("state"))
        assertEquals(listOf("FE:9B:A7:A0:1A:8D", "00:11:22:33:44:55"), first.deviceIds())
        assertEquals(true, first.getJSONArray("devices").getJSONObject(0).getBoolean("connected"))
        assertEquals("SMC-PAD", first.getJSONArray("devices").getJSONObject(0).getString("name"))

        js("window.send({ type: 'midiBluetoothForget', id: 'fe:9b:a7:a0:1a:8d' })")
        waitForLog { l -> l.count { it.type() == "midiBluetooth" } == 2 }
        assertEquals(listOf("00:11:22:33:44:55"), log().last { it.type() == "midiBluetooth" }.deviceIds())

        // A bad address is refused: nothing happens.
        js("window.send({ type: 'midiBluetoothForget', id: 'nope' })")
        Thread.sleep(500)
        assertEquals(2, log().count { it.type() == "midiBluetooth" })

        // Add with the picker cancelled: the list again, unchanged.
        js("window.send({ type: 'midiBluetoothAdd' })")
        waitForLog { l -> l.count { it.type() == "midiBluetooth" } == 3 }
        assertEquals(1, bluetooth.adds)
        assertTrue("no MIDI data without midiStart", log().none { it.type() == "midi" || it.type() == "midiPorts" })
        assertTrue("connecting happens only while reading", !bluetooth.reading)
    }

    @Test
    fun midiStartAlsoConnectsBluetoothAndMidiStopCloses() {
        val bluetooth = FakeBluetooth()
        val server = server()
        open(PageFakeSource(), server.origin + "/", server.origin, bluetooth)
        waitForLog { l -> l.any { it.type() == "midiBluetooth" } }
        assertEquals("midiPorts", log().first().type())
        assertTrue(bluetooth.reading)
        js("window.midiStop()")
        compose.waitUntil(5_000) { !bluetooth.reading }
    }

    @Test
    fun withoutBluetoothTheFeatureIsNotAnnouncedAndTheListIsUnsupported() {
        val server = server()
        open(PageFakeSource(), server.origin + "/?nomidi=1", server.origin, null)
        compose.waitUntil(20_000) { js("JSON.stringify(window.hello && window.hello.features)") != "null" }
        val features = js("JSON.stringify(window.hello.features)")
        assertTrue(features, features.contains("midi") && !features.contains("midiBluetooth"))
        js("window.send({ type: 'midiBluetoothList' })")
        waitForLog { l -> l.any { it.type() == "midiBluetooth" } }
        assertEquals("unsupported", log().first { it.type() == "midiBluetooth" }.getString("state"))
    }

    @Test
    fun midiStartGetsPortsThenMessagesInOrder() {
        val source = PageFakeSource()
        val server = server()
        open(source, server.origin + "/", server.origin)

        waitForLog { it.isNotEmpty() }
        assertEquals("midiPorts", log().first().type())
        assertEquals(emptyList<String>(), log().first().ports()) // at once, even empty
        assertTrue(js("JSON.stringify(window.hello.features)").contains("midi"))

        compose.runOnUiThread { source.plug("1", "SMC-PAD") }
        waitForLog { l -> l.any { it.type() == "midiPorts" && it.ports() == listOf("SMC-PAD") } }

        source.play("1", 0x90, 36, 100, 0xF8, 0x80, 36, 0) // a clock byte in between is dropped
        waitForLog { l -> l.count { it.type() == "midi" } == 2 }
        val midi = log().filter { it.type() == "midi" }
        assertEquals(listOf(144, 36, 100), midi[0].data())
        assertEquals(listOf(128, 36, 0), midi[1].data())
        assertEquals("SMC-PAD", midi[0].getString("port"))
    }

    @Test
    fun nothingArrivesAfterMidiStop() {
        val source = PageFakeSource()
        source.plug("1", "SMC-PAD")
        val server = server()
        open(source, server.origin + "/", server.origin)
        waitForLog { l -> l.any { it.type() == "midiPorts" && it.ports() == listOf("SMC-PAD") } }

        js("window.midiStop()")
        compose.waitUntil(5_000) { !source.watching }
        val before = log().size
        source.play("1", 0x90, 36, 100)
        Thread.sleep(700)
        assertEquals(before, log().size)
        assertEquals(1, source.closedCount)
    }

    @Test
    fun aNewPageLoadStopsTheReading() {
        val source = PageFakeSource()
        source.plug("1", "SMC-PAD")
        val server = server()
        open(source, server.origin + "/", server.origin)
        waitForLog { l -> l.any { it.type() == "midiPorts" && it.ports() == listOf("SMC-PAD") } }

        // A new document that does not ask for MIDI.
        js("location.href = '/?nomidi=1'")
        compose.waitUntil(10_000) { !source.watching }
        compose.waitUntil(10_000) { js("location.search").contains("nomidi") && js("window.hello !== null") == "true" }
        source.play("1", 0x90, 36, 100)
        Thread.sleep(700)
        assertEquals(0, log().size)
        assertEquals(1, source.closedCount)
    }

    @Test
    fun anotherOriginGetsNoBridgeAndNoMidi() {
        val source = PageFakeSource()
        val server = server()
        open(source, server.origin + "/", "http://127.0.0.1:1")
        compose.waitUntil(10_000) { js("window.noBridge === true") == "true" }
        Thread.sleep(500)
        assertTrue("the source must never be watched", !source.watching)
    }

    @Test
    fun withoutMidiTheFeatureIsNotAnnounced() {
        val server = server()
        open(null, server.origin + "/", server.origin)
        compose.waitUntil(20_000) { js("JSON.stringify(window.hello && window.hello.features)") != "null" }
        val features = js("JSON.stringify(window.hello.features)")
        assertTrue(features, !features.contains("midi"))
    }
}
