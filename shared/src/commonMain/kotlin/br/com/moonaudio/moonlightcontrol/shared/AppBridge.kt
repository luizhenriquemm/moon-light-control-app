package br.com.moonaudio.moonlightcontrol.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

/**
 * App ↔ web UI bridge, protocol 1 (BRIEF §6; server side: `web/src/lib/appBridge.ts`).
 * Messages are JSON strings `{"v": <protocol>, "type": "…", …}`. Unknown types, extra fields and any
 * `v` ≥ 1 are accepted, so the app and the server can be updated in any order.
 */
object AppBridge {
    /** Name of the object injected into the page (`window.MoonLightApp`). */
    const val OBJECT_NAME: String = "MoonLightApp"
    const val PROTOCOL: Int = 1

    /**
     * Features announced in `hello`: the web UI shows the matching options only. "midi" only when
     * the device can read MIDI controllers (Android's FEATURE_MIDI).
     */
    fun features(midi: Boolean, midiBluetooth: Boolean = false, midiBackground: Boolean = false): List<String> =
        listOf("logout", "switchHost") +
            (if (midi) listOf("midi") else emptyList()) +
            (if (midi && midiBluetooth) listOf("midiBluetooth") else emptyList()) +
            (if (midi && midiBackground) listOf("midiBackground") else emptyList())

    /** Messages the app reacts to. */
    sealed interface Incoming {
        /** The page loaded; [serverVersion] is null when its health request failed. */
        data class Ready(val serverVersion: String?) : Incoming

        /** Explicit logout (server already cleared the cookie): back to the start screen. */
        data object Logout : Incoming

        /** "Change server" (login kept): back to the start screen. */
        data object SwitchHost : Incoming

        /** Start reading MIDI controllers; answer `midiPorts` at once, even when empty. */
        data object MidiStart : Incoming

        /** Stop reading: close everything, send nothing more. */
        data object MidiStop : Incoming

        /** Answer `midiBluetooth` at once. */
        data object MidiBluetoothList : Incoming

        /** Find a new Bluetooth controller (Android's picker), remember it and connect it. */
        data object MidiBluetoothAdd : Incoming

        /** Close and forget the Bluetooth controller [id] (a valid address, upper case). */
        data class MidiBluetoothForget(val id: String) : Incoming
    }

    /** Parses a message from the page; null for anything that is not a known protocol message. */
    fun parse(message: String?): Incoming? {
        if (message == null) return null
        val obj: JsonObject = try {
            Json.parseToJsonElement(message).jsonObject
        } catch (e: Exception) { // not JSON, or not an object
            return null
        }
        val v = (obj["v"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: return null
        if (v < PROTOCOL) return null
        val type = (obj["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        return when (type) {
            "ready" -> Incoming.Ready(
                (obj["serverVersion"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull,
            )
            "logout" -> Incoming.Logout
            "switchHost" -> Incoming.SwitchHost
            "midiStart" -> Incoming.MidiStart
            "midiStop" -> Incoming.MidiStop
            "midiBluetoothList" -> Incoming.MidiBluetoothList
            "midiBluetoothAdd" -> Incoming.MidiBluetoothAdd
            "midiBluetoothForget" -> BluetoothAddress.normalize(
                (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            )?.let { Incoming.MidiBluetoothForget(it) }
            else -> null
        }
    }

    /** The reply to every `ready`; [features] from [features]. */
    fun hello(appVersion: String, features: List<String>): String = JsonObject(
        mapOf(
            "v" to JsonPrimitive(PROTOCOL),
            "type" to JsonPrimitive("hello"),
            "app" to JsonPrimitive("android"),
            "appVersion" to JsonPrimitive(appVersion),
            "features" to JsonArray(features.map { JsonPrimitive(it) }),
        ),
    ).toString()

    /** Every controller connected now (`[]` = none). */
    fun midiPorts(names: List<String>): String = JsonObject(
        mapOf(
            "v" to JsonPrimitive(PROTOCOL),
            "type" to JsonPrimitive("midiPorts"),
            "ports" to JsonArray(names.map { JsonPrimitive(it) }),
        ),
    ).toString()

    /** One complete MIDI message from [port] (a name of the last `midiPorts`), bytes 0–255. */
    fun midi(port: String, data: IntArray): String = JsonObject(
        mapOf(
            "v" to JsonPrimitive(PROTOCOL),
            "type" to JsonPrimitive("midi"),
            "port" to JsonPrimitive(port),
            "data" to JsonArray(data.map { JsonPrimitive(it and 0xFF) }),
        ),
    ).toString()

    /**
     * The app stopped reading by itself ([reason] "user": the "Stop" button of its notification),
     * after a `midiPorts []`. The web UI turns "use this device's controllers" off (and remembers it);
     * the app reads nothing until the next `midiStart`.
     */
    fun midiStopped(reason: String): String = JsonObject(
        mapOf(
            "v" to JsonPrimitive(PROTOCOL),
            "type" to JsonPrimitive("midiStopped"),
            "reason" to JsonPrimitive(reason),
        ),
    ).toString()

    /** The Bluetooth controllers this app remembers, and the Bluetooth state. */
    fun midiBluetooth(status: BluetoothMidiStatus): String = JsonObject(
        mapOf(
            "v" to JsonPrimitive(PROTOCOL),
            "type" to JsonPrimitive("midiBluetooth"),
            "state" to JsonPrimitive(status.state.wire),
            "devices" to JsonArray(
                status.devices.map { d ->
                    JsonObject(
                        mapOf(
                            "id" to JsonPrimitive(d.id),
                            "name" to JsonPrimitive(d.name),
                            "connected" to JsonPrimitive(d.connected),
                        ),
                    )
                },
            ),
        ),
    ).toString()

    fun encode(item: MidiOutgoing): String = when (item) {
        is MidiOutgoing.Ports -> midiPorts(item.names)
        is MidiOutgoing.Message -> midi(item.port, item.data)
        is MidiOutgoing.Bluetooth -> midiBluetooth(item.status)
        is MidiOutgoing.Stopped -> midiStopped(item.reason)
    }
}
