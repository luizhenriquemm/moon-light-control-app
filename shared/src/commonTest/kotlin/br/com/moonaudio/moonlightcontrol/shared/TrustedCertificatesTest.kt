package br.com.moonaudio.moonlightcontrol.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class TrustedCertificatesTest {

    private fun fp(byte: Int) = (byte.toString(16).padStart(2, '0')).repeat(32)

    private val a = fp(0xAB)
    private val b = fp(0xCD)
    private val origin = "https://10.1.1.20:23232"

    @Test
    fun verdicts() {
        val trusted = TrustedCertificates.trust(emptyMap(), origin, a)
        assertEquals(TrustedCertificates.Verdict.TRUSTED, TrustedCertificates.verdict(trusted, origin, a))
        assertEquals(TrustedCertificates.Verdict.TRUSTED, TrustedCertificates.verdict(trusted, origin, a.uppercase()))
        assertEquals(
            TrustedCertificates.Verdict.TRUSTED,
            TrustedCertificates.verdict(trusted, origin, TrustedCertificates.formatFingerprint(ByteArray(32) { 0xAB.toByte() })),
        )
        assertEquals(TrustedCertificates.Verdict.CHANGED, TrustedCertificates.verdict(trusted, origin, b))
        assertEquals(TrustedCertificates.Verdict.CHANGED, TrustedCertificates.verdict(trusted, origin, "garbage"))
        assertEquals(TrustedCertificates.Verdict.UNKNOWN, TrustedCertificates.verdict(trusted, "https://10.1.1.21:23232", a))
        assertEquals(TrustedCertificates.Verdict.UNKNOWN, TrustedCertificates.verdict(emptyMap(), origin, a))
        assertEquals(TrustedCertificates.Verdict.UNKNOWN, TrustedCertificates.verdict(mapOf(origin to emptyList()), origin, a))
    }

    @Test
    fun acceptingAnotherCertificateAddsToTheSet() {
        // Two venues, same IP: both servers stay trusted.
        var trusted = TrustedCertificates.trust(emptyMap(), origin, a)
        trusted = TrustedCertificates.trust(trusted, origin, b)
        assertEquals(mapOf(origin to listOf(b, a)), trusted)
        assertEquals(TrustedCertificates.Verdict.TRUSTED, TrustedCertificates.verdict(trusted, origin, a))
        assertEquals(TrustedCertificates.Verdict.TRUSTED, TrustedCertificates.verdict(trusted, origin, b))
    }

    @Test
    fun acceptingAgainMovesToTheFrontWithoutDuplicate() {
        var trusted = TrustedCertificates.trust(emptyMap(), origin, a)
        trusted = TrustedCertificates.trust(trusted, origin, b)
        trusted = TrustedCertificates.trust(trusted, origin, a.uppercase())
        assertEquals(listOf(a, b), trusted[origin])
    }

    @Test
    fun theSetKeepsTheMostRecentFive() {
        var trusted = emptyMap<String, List<String>>()
        for (i in 1..7) trusted = TrustedCertificates.trust(trusted, origin, fp(i))
        assertEquals(TrustedCertificates.MAX_PER_ORIGIN, trusted[origin]!!.size)
        assertEquals(listOf(fp(7), fp(6), fp(5), fp(4), fp(3)), trusted[origin])
        assertEquals(TrustedCertificates.Verdict.CHANGED, TrustedCertificates.verdict(trusted, origin, fp(1)))
    }

    @Test
    fun originsAreIndependent() {
        val trusted = TrustedCertificates.trust(TrustedCertificates.trust(emptyMap(), origin, a), "https://10.1.1.21:23232", b)
        assertEquals(listOf(a), trusted[origin])
        assertEquals(listOf(b), trusted["https://10.1.1.21:23232"])
    }

    @Test
    fun formatting() {
        val bytes = ByteArray(32) { it.toByte() }
        val text = TrustedCertificates.formatFingerprint(bytes)
        assertEquals("00:01:02:03", text.take(11))
        assertEquals(32 * 3 - 1, text.length)
        val hex = bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        assertEquals(hex, TrustedCertificates.normalize(text))
        assertEquals(text, TrustedCertificates.formatFingerprint(hex))
    }

    @Test
    fun normalizeRejectsNonFingerprints() {
        assertFailsWith<IllegalArgumentException> { TrustedCertificates.normalize("abc") }
        assertFailsWith<IllegalArgumentException> { TrustedCertificates.normalize("zz".repeat(32)) }
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val trusted = mapOf(origin to listOf(a, b), "https://[fe80::1]:23232" to listOf(b))
        assertEquals(trusted, TrustedCertificates.decode(TrustedCertificates.encode(trusted)))
        assertEquals(emptyMap(), TrustedCertificates.decode(""))
        assertNull(TrustedCertificates.decode("{nope"))
        assertNull(TrustedCertificates.decode("""{"certificates":{}}""")) // no version
    }

    @Test
    fun version1FileIsMigratedToSetsOfOne() {
        val v1 = """{"version":1,"certificates":{"$origin":"${a.uppercase()}","https://10.1.1.21:23232":"$b"}}"""
        assertEquals(
            mapOf(origin to listOf(a), "https://10.1.1.21:23232" to listOf(b)),
            TrustedCertificates.decode(v1),
        )
        // Written back as version 2.
        val rewritten = TrustedCertificates.encode(TrustedCertificates.decode(v1)!!)
        assertEquals(true, rewritten.contains("\"version\":2"))
        assertEquals(TrustedCertificates.decode(v1), TrustedCertificates.decode(rewritten))
    }

    @Test
    fun invalidEntriesAreDroppedAndUnknownFieldsIgnored() {
        val text = """{"version":2,"future":true,"certificates":{
            "$origin":["${a.uppercase()}","bad",7,"$a","$b"],
            "https://x:1":"bad",
            "https://y:1":[],
            "https://z:1":{"weird":1}
        }}"""
        assertEquals(mapOf(origin to listOf(a, b)), TrustedCertificates.decode(text))
    }
}
