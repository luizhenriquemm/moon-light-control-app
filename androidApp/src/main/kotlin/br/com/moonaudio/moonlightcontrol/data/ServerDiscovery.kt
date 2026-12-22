package br.com.moonaudio.moonlightcontrol.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import br.com.moonaudio.moonlightcontrol.shared.DiscoveredServer
import br.com.moonaudio.moonlightcontrol.shared.Discovery
import br.com.moonaudio.moonlightcontrol.shared.Ipv4Interface
import java.net.Inet4Address

/** A local network this device is on (Wi-Fi or Ethernet) and its IPv4 address there. */
data class LocalIpv4Network(val network: Network?, val iface: Ipv4Interface)

/** Scans the device's local networks for MoonLightControl servers (BRIEF §7). */
class ServerDiscovery(
    private val networks: () -> List<LocalIpv4Network>,
    /** How the server at a host and port answers, through a network ([probeServer]). */
    private val probe: suspend (host: String, port: Int, network: Network?) -> DiscoveredServer?,
    private val parallelism: Int = PARALLELISM,
) {
    /** The ranges that [scan] would cover, e.g. `10.1.1.0/24`; empty when not on a local network. */
    fun ranges(): List<String> = networks().mapNotNull { Discovery.scanRange(it.iface) }.distinct()

    suspend fun scan(onFound: (DiscoveredServer) -> Unit): List<DiscoveredServer> {
        val networkOf = LinkedHashMap<String, Network?>()
        for (local in networks()) {
            for (host in Discovery.candidateHosts(local.iface)) networkOf.putIfAbsent(host, local.network)
        }
        return Discovery.scan(
            hosts = networkOf.keys.toList(),
            probe = { host, port -> probe(host, port, networkOf[host]) },
            parallelism = parallelism,
            onFound = onFound,
        )
    }

    companion object {
        /** Unanswered hosts cost a connect timeout each, so probe many at once. */
        const val PARALLELISM = 64

        fun create(context: Context): ServerDiscovery {
            val appContext = context.applicationContext
            return ServerDiscovery(
                networks = { localIpv4Networks(appContext) },
                probe = { host, port, network -> probeServer(host, port, network, ProbeTimeouts.SCAN) },
            )
        }
    }
}

/**
 * Wi-Fi and Ethernet networks with an IPv4 address. All of them, not only the default network: on a
 * phone the lighting Wi-Fi (no internet) may not be the default while mobile data is on.
 */
@Suppress("DEPRECATION") // allNetworks: still the simplest way to list current networks once.
fun localIpv4Networks(context: Context): List<LocalIpv4Network> {
    val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
    return cm.allNetworks.flatMap { network ->
        val caps = cm.getNetworkCapabilities(network)
        val isLan = caps != null && (
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            )
        if (!isLan) return@flatMap emptyList()
        cm.getLinkProperties(network)?.linkAddresses.orEmpty()
            .filter { it.address is Inet4Address && !it.address.isLoopbackAddress }
            .mapNotNull { link -> link.address.hostAddress?.let { LocalIpv4Network(network, Ipv4Interface(it, link.prefixLength)) } }
    }
}
