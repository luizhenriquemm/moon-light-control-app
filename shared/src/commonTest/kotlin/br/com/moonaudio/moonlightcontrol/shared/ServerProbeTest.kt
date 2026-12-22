package br.com.moonaudio.moonlightcontrol.shared

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ServerProbeTest {

    private val healthBody = """{"status":"ok","version":"1.2.0","commit":"abc","uptimeSeconds":5}"""
    private val health = ServerHealth("1.2.0", "abc")
    private val http = ServerAddress(false, "10.1.1.20", 23232)
    private val https = http.copy(https = true)

    private fun ok(body: String = healthBody) = HealthAnswer.Response(200, body = body)
    private fun redirect(location: String?, status: Int = 307) = HealthAnswer.Response(status, location = location)

    // --- afterHttp: the decision on the plain-HTTP answer ------------------------------------

    @Test
    fun validHealthOverHttpIsAnHttpServer() {
        assertEquals(ServerProbe.Step.HttpServer(health), ServerProbe.afterHttp(http, ok()))
    }

    @Test
    fun redirectToHttpsOnTheSameHostAndPortAsksHttps() {
        for (status in listOf(301, 302, 303, 307, 308)) {
            assertEquals(
                ServerProbe.Step.AskHttps,
                ServerProbe.afterHttp(http, redirect("https://10.1.1.20:23232/api/v1/health", status)),
                "status $status",
            )
        }
        // Same server, written differently.
        val v6 = ServerAddress(false, "fe80::1", 23232)
        assertEquals(ServerProbe.Step.AskHttps, ServerProbe.afterHttp(v6, redirect("https://[FE80::1]:23232/x")))
    }

    @Test
    fun redirectAnywhereElseIsNoServer() {
        for (location in listOf(
            "https://10.1.1.21:23232/api/v1/health", // another host
            "https://10.1.1.20:9000/api/v1/health",  // another port
            "https://10.1.1.20/api/v1/health",       // port 443
            "http://10.1.1.20:23232/login",          // not https
            "/login",                                // relative
            "https://evil.example:23232/",
            "",
            null,
        )) {
            assertEquals(ServerProbe.Step.NoServer, ServerProbe.afterHttp(http, redirect(location)), "$location")
        }
    }

    @Test
    fun badRequestFromAnOlderHttpsServerAsksHttps() {
        val answer = HealthAnswer.Response(400, body = "Client sent an HTTP request to an HTTPS server.")
        assertEquals(ServerProbe.Step.AskHttps, ServerProbe.afterHttp(http, answer))
    }

    @Test
    fun garbageOtherStatusesAndSilenceAreNoServer() {
        assertEquals(ServerProbe.Step.NoServer, ServerProbe.afterHttp(http, ok("<html>router</html>")))
        assertEquals(ServerProbe.Step.NoServer, ServerProbe.afterHttp(http, HealthAnswer.Response(404)))
        assertEquals(ServerProbe.Step.NoServer, ServerProbe.afterHttp(http, HealthAnswer.Response(500, body = healthBody)))
        assertEquals(ServerProbe.Step.NoServer, ServerProbe.afterHttp(http, HealthAnswer.NoAnswer))
    }

    @Test
    fun afterHttpsAcceptsOnlyAValidBody() {
        assertEquals(health, ServerProbe.afterHttps(ok()))
        assertNull(ServerProbe.afterHttps(ok("nope")))
        assertNull(ServerProbe.afterHttps(redirect("https://10.1.1.20:23232/x")))
        assertNull(ServerProbe.afterHttps(HealthAnswer.NoAnswer))
    }

    // --- probe: both requests together ------------------------------------------------------

    /** A fake transport: answers by scheme, and records what was asked. */
    private class Fake(val overHttp: HealthAnswer, val overHttps: HealthAnswer = HealthAnswer.NoAnswer) {
        val asked = mutableListOf<ServerAddress>()
        suspend fun get(address: ServerAddress): HealthAnswer {
            asked += address
            return if (address.https) overHttps else overHttp
        }
    }

    @Test
    fun probeFindsAnHttpServerWithOneRequest() = runTest {
        val fake = Fake(ok())
        assertEquals(DiscoveredServer(http, health), ServerProbe.probe("10.1.1.20", 23232, fake::get))
        assertEquals(listOf(http), fake.asked)
    }

    @Test
    fun probeFollowsTheServerToHttps() = runTest {
        val fake = Fake(redirect("https://10.1.1.20:23232/api/v1/health"), ok())
        assertEquals(DiscoveredServer(https, health), ServerProbe.probe("10.1.1.20", 23232, fake::get))
        assertEquals(listOf(http, https), fake.asked)
    }

    @Test
    fun probeOfAnOlderHttpsServerUsesHttps() = runTest {
        val fake = Fake(HealthAnswer.Response(400), ok())
        assertEquals(DiscoveredServer(https, health), ServerProbe.probe("10.1.1.20", 23232, fake::get))
    }

    @Test
    fun aSilentHostIsAskedOnce() = runTest {
        val fake = Fake(HealthAnswer.NoAnswer, ok())
        assertNull(ServerProbe.probe("10.1.1.20", 23232, fake::get))
        assertEquals(listOf(http), fake.asked)
    }

    @Test
    fun redirectElsewhereIsNeverFollowed() = runTest {
        val fake = Fake(redirect("https://10.1.1.99:23232/"), ok())
        assertNull(ServerProbe.probe("10.1.1.20", 23232, fake::get))
        assertEquals(listOf(http), fake.asked)
    }

    @Test
    fun httpsThatIsNotAServerIsNoServer() = runTest {
        assertNull(ServerProbe.probe("10.1.1.20", 23232, Fake(redirect("https://10.1.1.20:23232/"), ok("x"))::get))
    }

    @Test
    fun invalidHostIsNoServer() = runTest {
        val fake = Fake(ok())
        assertNull(ServerProbe.probe("10.1.1.256", 23232, fake::get))
        assertEquals(emptyList(), fake.asked)
    }

    // --- resolveForOpening ------------------------------------------------------------------

    @Test
    fun httpsIsOpenedAsItIsWithoutAsking() = runTest {
        val fake = Fake(ok())
        assertEquals(https, ServerProbe.resolveForOpening(https, assumeHttpsIfSilent = false, get = fake::get))
        assertEquals(emptyList(), fake.asked)
    }

    @Test
    fun httpServerThatMovedToHttpsIsOpenedOverHttps() = runTest {
        val fake = Fake(redirect("https://10.1.1.20:23232/api/v1/health"), ok())
        assertEquals(https, ServerProbe.resolveForOpening(http, assumeHttpsIfSilent = false, get = fake::get))
    }

    @Test
    fun httpServerStaysHttp() = runTest {
        assertEquals(http, ServerProbe.resolveForOpening(http, assumeHttpsIfSilent = true, get = Fake(ok())::get))
    }

    @Test
    fun silenceWithoutSchemeAssumesHttps() = runTest {
        val silent = Fake(HealthAnswer.NoAnswer)
        assertEquals(https, ServerProbe.resolveForOpening(http, assumeHttpsIfSilent = true, get = silent::get))
    }

    @Test
    fun silenceWithExplicitHttpKeepsHttp() = runTest {
        val silent = Fake(HealthAnswer.NoAnswer)
        assertEquals(http, ServerProbe.resolveForOpening(http, assumeHttpsIfSilent = false, get = silent::get))
    }
}
