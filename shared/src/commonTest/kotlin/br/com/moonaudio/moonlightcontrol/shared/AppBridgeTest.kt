package br.com.moonaudio.moonlightcontrol.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppBridgeTest {

    @Test
    fun readyWithAndWithoutServerVersion() {
        assertEquals(
            AppBridge.Incoming.Ready("4b9dade"),
            AppBridge.parse("""{"v":1,"type":"ready","serverVersion":"4b9dade"}"""),
        )
        assertEquals(AppBridge.Incoming.Ready(null), AppBridge.parse("""{"v":1,"type":"ready"}"""))
        assertEquals(AppBridge.Incoming.Ready(null), AppBridge.parse("""{"v":1,"type":"ready","serverVersion":7}"""))
    }

    @Test
    fun logoutAndSwitchHost() {
        assertEquals(AppBridge.Incoming.Logout, AppBridge.parse("""{"v":1,"type":"logout"}"""))
        assertEquals(AppBridge.Incoming.SwitchHost, AppBridge.parse("""{"v":1,"type":"switchHost"}"""))
    }

    @Test
    fun newerProtocolAndExtraFieldsAreAccepted() {
        assertEquals(AppBridge.Incoming.Logout, AppBridge.parse("""{"v":2,"type":"logout","reason":"everywhere"}"""))
        assertEquals(AppBridge.Incoming.SwitchHost, AppBridge.parse("""{"type":"switchHost","v":1.5,"x":[1]}"""))
    }

    @Test
    fun invalidMessagesAreIgnored() {
        for (message in listOf(
            null,
            "",
            "logout",
            "[]",
            "\"logout\"",
            """{"type":"logout"}""",            // no v
            """{"v":0,"type":"logout"}""",      // v < 1
            """{"v":"1","type":"logout"}""",    // v not a number
            """{"v":1}""",                      // no type
            """{"v":1,"type":1}""",             // type not a string
            """{"v":1,"type":"hello"}""",       // the app's own message
            """{"v":1,"type":"selfDestruct"}""", // unknown type
        )) {
            assertNull(AppBridge.parse(message), message)
        }
    }

    @Test
    fun helloAnnouncesTheFeatures() {
        val hello = Json.parseToJsonElement(AppBridge.hello("0.1.0", AppBridge.features(midi = false))).jsonObject
        assertEquals("1", hello["v"]!!.jsonPrimitive.content)
        assertEquals("hello", hello["type"]!!.jsonPrimitive.content)
        assertEquals("android", hello["app"]!!.jsonPrimitive.content)
        assertEquals("0.1.0", hello["appVersion"]!!.jsonPrimitive.content)
        assertEquals(listOf("logout", "switchHost"), hello["features"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun helloWithMidi() {
        val hello = Json.parseToJsonElement(AppBridge.hello("0.4.0", AppBridge.features(midi = true))).jsonObject
        assertEquals(listOf("logout", "switchHost", "midi"), hello["features"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun helloEscapesTheVersion() {
        val hello = Json.parseToJsonElement(AppBridge.hello("1.0 \"beta\"", AppBridge.features(false))).jsonObject
        assertEquals("1.0 \"beta\"", hello["appVersion"]!!.jsonPrimitive.content)
    }

    @Test
    fun midiStartAndStop() {
        assertEquals(AppBridge.Incoming.MidiStart, AppBridge.parse("""{"v":1,"type":"midiStart"}"""))
        assertEquals(AppBridge.Incoming.MidiStop, AppBridge.parse("""{"v":1,"type":"midiStop","extra":true}"""))
        assertNull(AppBridge.parse("""{"type":"midiStart"}"""))
        assertNull(AppBridge.parse("""{"v":0,"type":"midiStop"}"""))
    }

    @Test
    fun midiPortsEncoding() {
        assertEquals("""{"v":1,"type":"midiPorts","ports":[]}""", AppBridge.midiPorts(emptyList()))
        assertEquals(
            """{"v":1,"type":"midiPorts","ports":["SMC-PAD","SMC-PAD #2","Ação \"x\""]}""",
            AppBridge.midiPorts(listOf("SMC-PAD", "SMC-PAD #2", "Ação \"x\"")),
        )
    }

    @Test
    fun midiEncoding() {
        assertEquals(
            """{"v":1,"type":"midi","port":"SMC-PAD","data":[144,36,100]}""",
            AppBridge.midi("SMC-PAD", intArrayOf(144, 36, 100)),
        )
        assertEquals(
            """{"v":1,"type":"midi","port":"P","data":[192,5]}""",
            AppBridge.encode(MidiOutgoing.Message("P", intArrayOf(192, 5))),
        )
        assertEquals("""{"v":1,"type":"midiPorts","ports":["P"]}""", AppBridge.encode(MidiOutgoing.Ports(listOf("P"))))
    }

    @Test
    fun helloWithBluetoothOnlyAlongsideMidi() {
        assertEquals(listOf("logout", "switchHost", "midi", "midiBluetooth"), AppBridge.features(midi = true, midiBluetooth = true))
        assertEquals(listOf("logout", "switchHost"), AppBridge.features(midi = false, midiBluetooth = true))
    }

    @Test
    fun bluetoothMessages() {
        assertEquals(AppBridge.Incoming.MidiBluetoothList, AppBridge.parse("""{"v":1,"type":"midiBluetoothList"}"""))
        assertEquals(AppBridge.Incoming.MidiBluetoothAdd, AppBridge.parse("""{"v":1,"type":"midiBluetoothAdd"}"""))
        assertEquals(
            AppBridge.Incoming.MidiBluetoothForget("FE:9B:A7:A0:1A:8D"),
            AppBridge.parse("""{"v":1,"type":"midiBluetoothForget","id":"fe:9b:a7:a0:1a:8d"}"""),
        )
    }

    @Test
    fun forgetWithABadAddressIsRefused() {
        for (m in listOf(
            """{"v":1,"type":"midiBluetoothForget"}""",
            """{"v":1,"type":"midiBluetoothForget","id":""}""",
            """{"v":1,"type":"midiBluetoothForget","id":"FE:9B:A7:A0:1A"}""",
            """{"v":1,"type":"midiBluetoothForget","id":7}""",
            """{"v":1,"type":"midiBluetoothForget","id":"../../x"}""",
        )) {
            assertNull(AppBridge.parse(m), m)
        }
    }

    @Test
    fun midiBluetoothEncoding() {
        val status = BluetoothMidiStatus(
            BluetoothMidiState.ON,
            listOf(BluetoothMidiDeviceStatus("FE:9B:A7:A0:1A:8D", "SMC-PAD", true)),
        )
        assertEquals(
            """{"v":1,"type":"midiBluetooth","state":"on","devices":[{"id":"FE:9B:A7:A0:1A:8D","name":"SMC-PAD","connected":true}]}""",
            AppBridge.midiBluetooth(status),
        )
        assertEquals(
            """{"v":1,"type":"midiBluetooth","state":"unsupported","devices":[]}""",
            AppBridge.midiBluetooth(BluetoothMidiStatus(BluetoothMidiState.UNSUPPORTED, emptyList())),
        )
        assertEquals("off", BluetoothMidiState.OFF.wire)
        assertEquals("denied", BluetoothMidiState.DENIED.wire)
    }

    @Test
    fun midiBackgroundFeatureAndStoppedMessage() {
        assertEquals(
            listOf("logout", "switchHost", "midi", "midiBluetooth", "midiBackground"),
            AppBridge.features(midi = true, midiBluetooth = true, midiBackground = true),
        )
        assertEquals(listOf("logout", "switchHost"), AppBridge.features(midi = false, midiBackground = true))
        assertEquals("""{"v":1,"type":"midiStopped","reason":"user"}""", AppBridge.midiStopped("user"))
    }
}
