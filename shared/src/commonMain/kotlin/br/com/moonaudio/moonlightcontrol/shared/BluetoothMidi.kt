package br.com.moonaudio.moonlightcontrol.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** Bluetooth as the page sees it in `midiBluetooth` (BRIEF §6, feature "midiBluetooth"). */
enum class BluetoothMidiState(val wire: String) {
    ON("on"),

    /** Bluetooth is off: the web UI asks the user to turn it on in Android. */
    OFF("off"),

    /** The user refused the Bluetooth permission. */
    DENIED("denied"),
    UNSUPPORTED("unsupported"),
}

data class BluetoothMidiDeviceStatus(val id: String, val name: String, val connected: Boolean)

data class BluetoothMidiStatus(val state: BluetoothMidiState, val devices: List<BluetoothMidiDeviceStatus>)

/**
 * The Bluetooth side of MIDI for the bridge, platform-free: the app's implementation finds, remembers
 * and (while reading) connects Bluetooth LE MIDI controllers; once connected they are ordinary MIDI
 * devices read like USB ones. All calls and [onChange] on the main thread.
 */
interface BluetoothMidi {
    val status: BluetoothMidiStatus

    /** Called after every change of [status], and after every [add] (even cancelled or refused). */
    var onChange: (() -> Unit)?

    /** `midiStart`: connect the remembered controllers (retrying) until [stopReading]. */
    fun startReading()

    /** `midiStop`: close every Bluetooth connection, stop retrying. */
    fun stopReading()

    /** `midiBluetoothAdd`: let the user pick a new controller (Android's own dialog). */
    fun add()

    /** `midiBluetoothForget`: close it and forget it. */
    fun forget(id: String)
}

/** Bluetooth device addresses, as `FE:9B:A7:A0:1A:8D`. */
object BluetoothAddress {
    private val pattern = Regex("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$")

    /** Upper-case canonical address, or null when [text] is not one. */
    fun normalize(text: String?): String? = text?.trim()?.uppercase()?.takeIf { pattern.matches(it) }
}

/** A Bluetooth controller the app remembers: address, port name, companion association (if any). */
data class RememberedBluetoothMidi(val id: String, val name: String, val associationId: Int? = null)

/** What the app stores about Bluetooth MIDI, apart from the server's list. */
data class BluetoothMidiMemory(
    val devices: List<RememberedBluetoothMidi> = emptyList(),
    /** The Bluetooth permission was asked at least once (a refusal then reads as "denied"). */
    val permissionAsked: Boolean = false,
) {
    companion object {
        const val MAX_DEVICES: Int = 16

        /**
         * Remembers [id] (a new controller): its name follows the port name rules and is unique
         * among the remembered ones (it is the name the page will see in `midiPorts`). A controller
         * already remembered keeps its entry. Null when [MAX_DEVICES] are already remembered.
         */
        fun add(memory: BluetoothMidiMemory, id: String, name: String?, associationId: Int?): BluetoothMidiMemory? {
            val address = BluetoothAddress.normalize(id) ?: return null
            if (memory.devices.any { it.id == address }) return memory
            if (memory.devices.size >= MAX_DEVICES) return null
            val unique = MidiPortNames.unique(MidiPortNames.baseName(name), memory.devices.map { it.name })
            return memory.copy(devices = memory.devices + RememberedBluetoothMidi(address, unique, associationId))
        }

        fun forget(memory: BluetoothMidiMemory, id: String): BluetoothMidiMemory =
            memory.copy(devices = memory.devices.filterNot { it.id == id })

        private const val VERSION = 1

        fun encode(memory: BluetoothMidiMemory): String = JsonObject(
            mapOf(
                "version" to JsonPrimitive(VERSION),
                "permissionAsked" to JsonPrimitive(memory.permissionAsked),
                "devices" to JsonArray(
                    memory.devices.map { d ->
                        JsonObject(
                            buildMap {
                                put("id", JsonPrimitive(d.id))
                                put("name", JsonPrimitive(d.name))
                                d.associationId?.let { put("associationId", JsonPrimitive(it)) }
                            },
                        )
                    },
                ),
            ),
        ).toString()

        /** Null when unreadable; invalid entries are dropped, at most [MAX_DEVICES] kept. */
        fun decode(text: String): BluetoothMidiMemory? {
            if (text.isBlank()) return BluetoothMidiMemory()
            val root = try {
                Json.parseToJsonElement(text).jsonObject
            } catch (e: Exception) {
                return null
            }
            if ((root["version"] as? JsonPrimitive)?.intOrNull == null) return null
            val asked = (root["permissionAsked"] as? JsonPrimitive)?.booleanOrNull ?: false
            val devices = (root["devices"] as? JsonArray).orEmpty().mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val id = BluetoothAddress.normalize((obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
                    ?: return@mapNotNull null
                val name = (obj["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                RememberedBluetoothMidi(id, MidiPortNames.baseName(name), (obj["associationId"] as? JsonPrimitive)?.intOrNull)
            }.distinctBy { it.id }.take(MAX_DEVICES)
            return BluetoothMidiMemory(devices, asked)
        }
    }
}
