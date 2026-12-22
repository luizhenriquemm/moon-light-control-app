package br.com.moonaudio.moonlightcontrol.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class BluetoothMidiTest {

    private val a = "FE:9B:A7:A0:1A:8D"
    private val b = "00:11:22:33:44:55"

    @Test
    fun addressesAreValidatedAndNormalized() {
        assertEquals(a, BluetoothAddress.normalize(" fe:9b:a7:a0:1a:8d "))
        for (bad in listOf(null, "", "FE:9B:A7:A0:1A", "FE-9B-A7-A0-1A-8D", "FE:9B:A7:A0:1A:8D:00", "GG:9B:A7:A0:1A:8D", "FE9BA7A01A8D")) {
            assertNull(BluetoothAddress.normalize(bad), "$bad")
        }
    }

    @Test
    fun addRemembersWithAUniquePortName() {
        var m = BluetoothMidiMemory()
        m = BluetoothMidiMemory.add(m, a, "  SMC-PAD ", 7)!!
        m = BluetoothMidiMemory.add(m, b, "SMC-PAD", null)!!
        assertEquals(
            listOf(RememberedBluetoothMidi(a, "SMC-PAD", 7), RememberedBluetoothMidi(b, "SMC-PAD #2", null)),
            m.devices,
        )
    }

    @Test
    fun addWithoutNameIsMidiAndAnAddressIsRememberedOnce() {
        var m = BluetoothMidiMemory.add(BluetoothMidiMemory(), a.lowercase(), null, null)!!
        assertEquals("MIDI", m.devices.single().name)
        val again = BluetoothMidiMemory.add(m, a, "Other", 3)!!
        assertSame(m, again)
        assertNull(BluetoothMidiMemory.add(m, "not an address", "x", null))
        m = BluetoothMidiMemory.forget(m, a)
        assertEquals(emptyList(), m.devices)
    }

    @Test
    fun atMostSixteenAreRemembered() {
        var m = BluetoothMidiMemory()
        for (i in 0 until 16) m = BluetoothMidiMemory.add(m, "00:00:00:00:00:" + i.toString(16).padStart(2, '0').uppercase(), "Pad", null)!!
        assertEquals(16, m.devices.size)
        assertNull(BluetoothMidiMemory.add(m, "00:00:00:00:01:00", "Pad", null))
        // One already remembered is still fine.
        assertSame(m, BluetoothMidiMemory.add(m, "00:00:00:00:00:00", "Pad", null))
    }

    @Test
    fun encodeDecode() {
        val m = BluetoothMidiMemory(
            listOf(RememberedBluetoothMidi(a, "SMC-PAD", 7), RememberedBluetoothMidi(b, "Pad", null)),
            permissionAsked = true,
        )
        assertEquals(m, BluetoothMidiMemory.decode(BluetoothMidiMemory.encode(m)))
        assertEquals(BluetoothMidiMemory(), BluetoothMidiMemory.decode(""))
        assertNull(BluetoothMidiMemory.decode("{broken"))
        assertNull(BluetoothMidiMemory.decode("""{"devices":[]}"""))
    }

    @Test
    fun decodeDropsInvalidEntries() {
        val text = """{"version":1,"x":1,"devices":[
            {"id":"fe:9b:a7:a0:1a:8d","name":" SMC-PAD "},
            {"id":"bad","name":"x"},
            {"name":"no id"},
            {"id":"FE:9B:A7:A0:1A:8D","name":"dup"},
            {"id":"00:11:22:33:44:55"}
        ]}"""
        val m = BluetoothMidiMemory.decode(text)!!
        assertEquals(listOf(RememberedBluetoothMidi(a, "SMC-PAD"), RememberedBluetoothMidi(b, "MIDI")), m.devices)
        assertEquals(false, m.permissionAsked)
    }
}
