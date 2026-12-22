package br.com.moonaudio.moonlightcontrol.testutil

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Like a MoonLightControl server from 2026-12-21 on: HTTP and HTTPS on the **same port**, told apart
 * by the first byte of each connection (a TLS handshake starts with 0x16). TLS connections are
 * relayed to an internal [TestServer.https] with test identity [identity]; plain HTTP requests get
 * [plainHttp] — by default `307` to the same address over https, as the real server answers.
 */
class DualTestServer(
    identity: String = "a",
    private val plainHttp: (path: String, port: Int) -> TestResponse = ::redirectToHttps,
    httpsRoutes: (TestRequest) -> TestResponse,
) : Closeable {
    private val front = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val tls = TestServer.https(identity, routes = httpsRoutes)

    val port: Int get() = front.localPort
    val httpOrigin: String get() = "http://127.0.0.1:$port"
    val httpsOrigin: String get() = "https://127.0.0.1:$port"
    val httpsRequests: List<TestRequest> get() = tls.requests

    init {
        thread(isDaemon = true, name = "DualTestServer") {
            while (!front.isClosed) {
                val client = try { front.accept() } catch (e: Exception) { break }
                thread(isDaemon = true) { handle(client) }
            }
        }
    }

    private fun handle(client: Socket) = try {
        val input = client.getInputStream()
        val first = input.read()
        if (first == 0x16) relayToTls(client, first, input) else answerPlain(client, first, input)
    } catch (e: Exception) {
        runCatching { client.close() }
    }

    private fun relayToTls(client: Socket, first: Int, input: InputStream) {
        val upstream = Socket(InetAddress.getByName("127.0.0.1"), tls.port)
        upstream.getOutputStream().apply { write(first); flush() }
        thread(isDaemon = true) { pipe(input, upstream.getOutputStream(), upstream, client) }
        pipe(upstream.getInputStream(), client.getOutputStream(), upstream, client)
    }

    private fun pipe(from: InputStream, to: OutputStream, vararg sockets: Socket) {
        try {
            val buffer = ByteArray(8192)
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                to.write(buffer, 0, n)
                to.flush()
            }
        } catch (e: Exception) {
            // one side closed
        } finally {
            sockets.forEach { runCatching { it.close() } }
        }
    }

    private fun answerPlain(client: Socket, first: Int, input: InputStream) = client.use {
        val reader = input.bufferedReader(Charsets.ISO_8859_1)
        // The first byte was already read to tell HTTP from TLS.
        val requestLine = first.toChar() + (reader.readLine() ?: "")
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
        }
        val path = requestLine.split(' ').getOrElse(1) { "/" }
        val response = plainHttp(path, port)
        val body = response.body.toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 ${response.status} Status\r\n")
            response.headers.forEach { (k, v) -> append("$k: $v\r\n") }
            append("Content-Length: ${body.size}\r\nConnection: close\r\n\r\n")
        }
        it.getOutputStream().apply { write(head.toByteArray(Charsets.ISO_8859_1)); write(body); flush() }
    }

    override fun close() {
        front.close()
        tls.close()
    }

    companion object {
        /** The real server's answer to plain HTTP when HTTPS is on. */
        fun redirectToHttps(path: String, port: Int) = TestResponse(
            status = 307,
            headers = mapOf("Location" to "https://127.0.0.1:$port$path", "Cache-Control" to "no-store"),
        )

        /** An older server with HTTPS on: plain HTTP gets 400. */
        @Suppress("UNUSED_PARAMETER")
        fun badRequest(path: String, port: Int) = TestResponse(status = 400, body = "Client sent an HTTP request to an HTTPS server.")
    }
}
