package br.com.moonaudio.moonlightcontrol.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Self-signed HTTPS, trust on first use (BRIEF §5): the SHA-256 fingerprints of the certificates the
 * user accepted, per server origin. A load proceeds only when the server presents one of them; any
 * other certificate is a loud warning, never a silent accept.
 *
 * An origin keeps a small set (up to [MAX_PER_ORIGIN], most recently accepted first): the same IP
 * can belong to different servers at different venues, and each one's certificate is accepted once,
 * not again on every switch.
 */
object TrustedCertificates {

    const val MAX_PER_ORIGIN: Int = 5

    /** What to do with the certificate a server presented. */
    enum class Verdict {
        /** One of the certificates accepted before for this origin: proceed. */
        TRUSTED,

        /** Never accepted one for this origin: ask the user (calmly — this is normal). */
        UNKNOWN,

        /** The origin has accepted certificates, and this is none of them: warn loudly. */
        CHANGED,
    }

    fun verdict(trusted: Map<String, List<String>>, origin: String, fingerprint: String): Verdict {
        val known = trusted[origin].orEmpty()
        if (known.isEmpty()) return Verdict.UNKNOWN
        val presented = runCatching { normalize(fingerprint) }.getOrNull() ?: return Verdict.CHANGED
        return if (presented in known) Verdict.TRUSTED else Verdict.CHANGED
    }

    /** Adds [fingerprint] to [origin]'s set (to the front); the oldest falls off past the limit. */
    fun trust(trusted: Map<String, List<String>>, origin: String, fingerprint: String): Map<String, List<String>> {
        val fp = normalize(fingerprint)
        val set = (listOf(fp) + trusted[origin].orEmpty().filterNot { it == fp }).take(MAX_PER_ORIGIN)
        return trusted + (origin to set)
    }

    /** `AB:CD:…` for display: 32 bytes as upper-case hex pairs. */
    fun formatFingerprint(sha256: ByteArray): String =
        sha256.joinToString(":") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase() }

    /** `AB:CD:…` for display, from the stored 64 hex digits. */
    fun formatFingerprint(hex: String): String =
        normalize(hex).chunked(2).joinToString(":") { it.uppercase() }

    /** Fingerprints are stored as 64 lower-case hex digits; throws if [text] is not a SHA-256 one. */
    fun normalize(text: String): String {
        val hex = text.filter { it != ':' && it != ' ' }.lowercase()
        require(hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' }) { "not a SHA-256 fingerprint" }
        return hex
    }

    private const val VERSION = 2

    /** `{"version":2,"certificates":{"<origin>":["<sha256>", …]}}` */
    fun encode(trusted: Map<String, List<String>>): String = JsonObject(
        mapOf(
            "version" to JsonPrimitive(VERSION),
            "certificates" to JsonObject(
                trusted.filterValues { it.isNotEmpty() }
                    .mapValues { (_, set) -> JsonArray(set.map { JsonPrimitive(it) }) },
            ),
        ),
    ).toString()

    /**
     * Reads [encode]'s output, and the version 1 file (one fingerprint per origin,
     * `{"version":1,"certificates":{"<origin>":"<sha256>"}}`) as a set of one. Invalid entries are
     * dropped; null when the text is unreadable.
     */
    fun decode(text: String): Map<String, List<String>>? {
        if (text.isBlank()) return emptyMap()
        val root = try {
            Json.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            return null
        }
        if ((root["version"] as? JsonPrimitive)?.intOrNull == null) return null
        val certificates = root["certificates"] as? JsonObject ?: return emptyMap()
        return certificates.mapNotNull { (origin, value) ->
            val raw = when (value) {
                is JsonPrimitive -> listOf(value) // version 1
                is JsonArray -> value.mapNotNull { it as? JsonPrimitive }
                else -> emptyList()
            }
            val set = raw.filter { it.isString }
                .mapNotNull { runCatching { normalize(it.content) }.getOrNull() }
                .distinct()
                .take(MAX_PER_ORIGIN)
            if (set.isEmpty()) null else origin to set
        }.toMap()
    }
}
