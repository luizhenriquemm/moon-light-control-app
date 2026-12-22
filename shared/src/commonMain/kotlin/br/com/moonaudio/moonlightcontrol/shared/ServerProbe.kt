package br.com.moonaudio.moonlightcontrol.shared

/**
 * What one `GET /api/v1/health` got. Redirects are never followed by the transport: they are
 * reported here and judged by [ServerProbe].
 */
sealed interface HealthAnswer {
    /** The server answered; [location] is the `Location` header (redirects), [body] up to a few KB. */
    data class Response(val status: Int, val location: String? = null, val body: String = "") : HealthAnswer

    /** Nothing usable: refused, timed out, unreachable, or not HTTP/TLS at all. */
    data object NoAnswer : HealthAnswer
}

/**
 * How a server at a host and port answers (BRIEF §4/§7). From 2026-12-21 servers use HTTPS by default
 * on the same port as HTTP: a plain HTTP request gets `307` to the same address with `https://`.
 * Older servers are plain HTTP; an older server with HTTPS on answers plain HTTP with `400`.
 *
 * One way of asking, for discovery, typed addresses and saved servers:
 * 1. plain HTTP, redirects not followed;
 * 2. a valid health body → an HTTP server;
 * 3. a redirect to `https` on the **same host and port**, or a `400` → ask the same host and port
 *    over HTTPS (any certificate: see the app's probe transport), and a valid body there → HTTPS;
 * 4. anything else (no connection, another kind of device, a redirect elsewhere) → no server. A
 *    silent host is never asked twice: a scan has hundreds of them.
 */
object ServerProbe {

    /** What to do after the plain-HTTP answer. */
    sealed interface Step {
        data class HttpServer(val health: ServerHealth) : Step
        data object AskHttps : Step
        data object NoServer : Step
    }

    /** Judges the plain-HTTP answer of [http] (an `http` address). */
    fun afterHttp(http: ServerAddress, answer: HealthAnswer): Step {
        if (answer !is HealthAnswer.Response) return Step.NoServer
        return when (answer.status) {
            200 -> Discovery.parseHealth(answer.body)?.let { Step.HttpServer(it) } ?: Step.NoServer
            301, 302, 303, 307, 308 -> {
                val target = answer.location?.let(ServerAddress::parseUrlOrigin)
                val sameServerOverHttps = target != null && target.https &&
                    target.host == http.host && target.port == http.port
                if (sameServerOverHttps) Step.AskHttps else Step.NoServer
            }
            400 -> Step.AskHttps
            else -> Step.NoServer
        }
    }

    /** Judges the HTTPS answer: only a valid health body counts (redirects are not followed). */
    fun afterHttps(answer: HealthAnswer): ServerHealth? =
        (answer as? HealthAnswer.Response)?.takeIf { it.status == 200 }?.let { Discovery.parseHealth(it.body) }

    /**
     * Finds out how the server at [host]:[port] answers, with [get] doing one request (by the
     * address's scheme). Null when there is no MoonLightControl server there.
     */
    suspend fun probe(
        host: String,
        port: Int,
        get: suspend (ServerAddress) -> HealthAnswer,
    ): DiscoveredServer? {
        val http = ServerAddress.fromParts(https = false, host = host, port = port) ?: return null
        return when (val step = afterHttp(http, get(http))) {
            is Step.HttpServer -> DiscoveredServer(http, step.health)
            Step.AskHttps -> {
                val https = http.copy(https = true)
                afterHttps(get(https))?.let { DiscoveredServer(https, it) }
            }
            Step.NoServer -> null
        }
    }

    /**
     * The address to open for [address]:
     * - `https` is opened as it is (never moved to `http` by the app);
     * - `http` is checked first: a server that moved to HTTPS is opened over HTTPS;
     * - when nothing answers, [assumeHttpsIfSilent] (an address typed without a scheme) picks
     *   HTTPS, the default of current servers; otherwise (typed `http://`, a saved `http` server) the
     *   address is kept and the console shows its error.
     */
    suspend fun resolveForOpening(
        address: ServerAddress,
        assumeHttpsIfSilent: Boolean,
        get: suspend (ServerAddress) -> HealthAnswer,
    ): ServerAddress {
        if (address.https) return address
        val found = probe(address.host, address.port, get)
        return when {
            found != null -> found.address
            assumeHttpsIfSilent -> address.copy(https = true)
            else -> address
        }
    }
}
