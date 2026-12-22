package br.com.moonaudio.moonlightcontrol.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import br.com.moonaudio.moonlightcontrol.shared.DiscoveredServer
import br.com.moonaudio.moonlightcontrol.shared.HealthAnswer
import br.com.moonaudio.moonlightcontrol.shared.ServerAddress
import br.com.moonaudio.moonlightcontrol.shared.ServerHealth
import br.com.moonaudio.moonlightcontrol.testutil.DualTestServer
import br.com.moonaudio.moonlightcontrol.testutil.TestResponse
import br.com.moonaudio.moonlightcontrol.testutil.TestServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.net.ServerSocket

/** The real health transport and probe, against loopback test servers (no LAN involved). */
@RunWith(AndroidJUnit4::class)
class HealthClientTest {

    private val closeables = mutableListOf<Closeable>()
    private fun <T : Closeable> track(c: T) = c.also { closeables += it }

    @After
    fun tearDown() = closeables.forEach { it.close() }

    private val healthBody = """{"status":"ok","version":"2.0.0","commit":"abc","uptimeSeconds":7}"""
    private val health = ServerHealth("2.0.0", "abc")
    private val json = mapOf("Content-Type" to "application/json")

    private suspend fun probe(port: Int) = probeServer("127.0.0.1", port, null, ProbeTimeouts.SCAN)

    @Test
    fun plainHttpServer() = runBlocking {
        val server = track(TestServer.http { TestResponse(body = healthBody, headers = json) })
        assertEquals(DiscoveredServer(ServerAddress(false, "127.0.0.1", server.port), health), probe(server.port))
        assertEquals(listOf("/api/v1/health"), server.requests.map { it.path })
    }

    @Test
    fun httpsByDefaultServerIsFoundOverHttpsWithItsSelfSignedCertificate() = runBlocking {
        val server = track(DualTestServer("a") { TestResponse(body = healthBody, headers = json) })
        assertEquals(DiscoveredServer(ServerAddress(true, "127.0.0.1", server.port), health), probe(server.port))
        assertEquals(listOf("/api/v1/health"), server.httpsRequests.map { it.path })
    }

    @Test
    fun olderServerWithHttpsAnswering400IsFoundOverHttps() = runBlocking {
        val server = track(
            DualTestServer("b", plainHttp = DualTestServer::badRequest) { TestResponse(body = healthBody, headers = json) },
        )
        assertEquals(DiscoveredServer(ServerAddress(true, "127.0.0.1", server.port), health), probe(server.port))
    }

    @Test
    fun theProbeSendsNoCookieOrCredential() = runBlocking {
        val server = track(DualTestServer("a") { TestResponse(body = healthBody, headers = json) })
        probe(server.port)
        val request = server.httpsRequests.single()
        assertNull(request.headers["cookie"])
        assertNull(request.headers["authorization"])
    }

    @Test
    fun redirectToAnotherPortIsNotFollowed() = runBlocking {
        val other = track(TestServer.https("a") { TestResponse(body = healthBody, headers = json) })
        val server = track(
            TestServer.http {
                TestResponse(status = 307, headers = mapOf("Location" to "https://127.0.0.1:${other.port}/api/v1/health"))
            },
        )
        assertNull(probe(server.port))
        assertTrue("the other server must never be asked", other.requests.isEmpty())
    }

    @Test
    fun otherDevicesAndErrorsAreNoServer() = runBlocking {
        val html = track(TestServer.http { TestResponse(body = "<html>router</html>") })
        assertNull(probe(html.port))
        val notFound = track(TestServer.http { TestResponse(status = 404, body = healthBody, headers = json) })
        assertNull(probe(notFound.port))
    }

    @Test
    fun nothingListeningIsOneQuickNoAnswer() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val start = System.currentTimeMillis()
        assertEquals(HealthAnswer.NoAnswer, healthGet(ServerAddress(false, "127.0.0.1", port), null, ProbeTimeouts.SCAN))
        assertNull(probe(port))
        assertTrue(System.currentTimeMillis() - start < 3_000)
    }

    @Test
    fun silentDeviceTimesOut() = runBlocking {
        // Accepts connections but never answers.
        val silent = ServerSocket(0)
        closeables += silent
        val start = System.currentTimeMillis()
        assertNull(probe(silent.localPort))
        assertTrue("must give up quickly", System.currentTimeMillis() - start < 4_000)
    }

    @Test
    fun theProbesTrustDoesNotLeakToOtherConnections() = runBlocking {
        // After probing a self-signed server, the download path still refuses it without a pin.
        val server = track(DualTestServer("a") { TestResponse(body = healthBody, headers = json) })
        probe(server.port)
        val result = runCatching {
            download(server.httpsOrigin + "/x", null, null, null, java.io.ByteArrayOutputStream())
        }
        assertTrue(result.isFailure)
    }
}
