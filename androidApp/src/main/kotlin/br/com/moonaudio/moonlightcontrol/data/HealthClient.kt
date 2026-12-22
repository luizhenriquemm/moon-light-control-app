package br.com.moonaudio.moonlightcontrol.data

import android.annotation.SuppressLint
import android.net.Network
import br.com.moonaudio.moonlightcontrol.shared.DiscoveredServer
import br.com.moonaudio.moonlightcontrol.shared.Discovery
import br.com.moonaudio.moonlightcontrol.shared.HealthAnswer
import br.com.moonaudio.moonlightcontrol.shared.ServerAddress
import br.com.moonaudio.moonlightcontrol.shared.ServerProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/** How long one health request may take. */
data class ProbeTimeouts(val connectMs: Int, val readMs: Int) {
    companion object {
        /** A scan: hundreds of silent hosts, each costs its connect timeout. */
        val SCAN = ProbeTimeouts(connectMs = 700, readMs = 1500)

        /** Opening one server the user chose: be patient. */
        val OPEN = ProbeTimeouts(connectMs = 2500, readMs = 4000)
    }
}

/** How the server at [host]:[port] answers (http or https), or null if there is none. */
suspend fun probeServer(
    host: String,
    port: Int,
    network: Network?,
    timeouts: ProbeTimeouts,
): DiscoveredServer? = ServerProbe.probe(host, port) { healthGet(it, network, timeouts) }

/**
 * One `GET /api/v1/health` on [address], through [network] when given. Redirects are not followed
 * (they are reported, for [ServerProbe] to judge); no cookie or other credential is ever sent.
 *
 * Over HTTPS this request accepts **any** certificate: it is made before the user has accepted the
 * server's certificate, only to learn that a MoonLightControl server answers there, and it carries
 * nothing secret. That permissive TLS stays private to this function (set on this one connection,
 * never as a default): the WebView and the downloads keep trusting only the accepted certificate.
 */
suspend fun healthGet(address: ServerAddress, network: Network?, timeouts: ProbeTimeouts): HealthAnswer =
    withContext(Dispatchers.IO) {
        val url = URL(address.origin + Discovery.HEALTH_PATH)
        val connection = try {
            (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        } catch (e: Exception) {
            return@withContext HealthAnswer.NoAnswer
        }
        try {
            if (connection is HttpsURLConnection) {
                connection.sslSocketFactory = ProbeTls.socketFactory
                connection.hostnameVerifier = ProbeTls.anyHost
            }
            connection.connectTimeout = timeouts.connectMs
            connection.readTimeout = timeouts.readMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            val status = connection.responseCode
            val location = connection.getHeaderField("Location")
            val body = if (status == HttpURLConnection.HTTP_OK) readLimited(connection) else ""
            HealthAnswer.Response(status, location, body)
        } catch (e: Exception) {
            HealthAnswer.NoAnswer
        } finally {
            connection.disconnect()
        }
    }

private const val MAX_BODY_CHARS = 4096

private fun readLimited(connection: HttpURLConnection): String =
    InputStreamReader(connection.inputStream, Charsets.UTF_8).use { reader ->
        val buffer = CharArray(MAX_BODY_CHARS)
        var length = 0
        while (length < buffer.size) {
            val read = reader.read(buffer, length, buffer.size - length)
            if (read < 0) break
            length += read
        }
        String(buffer, 0, length)
    }

/** TLS for the health probe only: see [healthGet]. Not visible outside this file. */
private object ProbeTls {
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager") // Health probe only, see healthGet.
    private val acceptAny = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    val socketFactory: SSLSocketFactory by lazy {
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(acceptAny), null) }.socketFactory
    }

    @SuppressLint("BadHostnameVerifier") // Health probe only: the address is the one being probed.
    val anyHost = HostnameVerifier { _, _ -> true }
}
