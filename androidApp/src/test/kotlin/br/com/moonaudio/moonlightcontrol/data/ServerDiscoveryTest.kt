package br.com.moonaudio.moonlightcontrol.data

import br.com.moonaudio.moonlightcontrol.shared.DiscoveredServer
import br.com.moonaudio.moonlightcontrol.shared.Ipv4Interface
import br.com.moonaudio.moonlightcontrol.shared.ServerAddress
import br.com.moonaudio.moonlightcontrol.shared.ServerHealth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class ServerDiscoveryTest {

    private val health = ServerHealth("4b9dade", "4b9dade")

    @Test
    fun noLocalNetworkMeansNothingToScan() = runBlocking {
        val discovery = ServerDiscovery(networks = { emptyList() }, probe = { _, _, _ -> error("must not probe") })
        assertEquals(emptyList<String>(), discovery.ranges())
        assertEquals(emptyList<Any>(), discovery.scan(onFound = {}))
    }

    @Test
    fun scansEveryLocalNetworkOnceAndReportsServers() = runBlocking {
        val probed = Collections.synchronizedList(mutableListOf<String>())
        val discovery = ServerDiscovery(
            networks = {
                listOf(
                    LocalIpv4Network(null, Ipv4Interface("10.1.1.202", 24)),
                    LocalIpv4Network(null, Ipv4Interface("10.1.1.202", 24)), // same range twice
                    LocalIpv4Network(null, Ipv4Interface("192.168.0.5", 30)),
                )
            },
            probe = { host, port, _ ->
                probed += host
                when (host) {
                    "10.1.1.200" -> DiscoveredServer(ServerAddress(true, host, port), health) // https
                    "192.168.0.6" -> DiscoveredServer(ServerAddress(false, host, port), health) // http
                    else -> null
                }
            },
        )

        assertEquals(listOf("10.1.1.0/24", "192.168.0.4/30"), discovery.ranges())

        val reported = Collections.synchronizedList(mutableListOf<String>())
        val found = discovery.scan(onFound = { reported += it.address.host })

        assertEquals(listOf("10.1.1.200", "192.168.0.6"), found.map { it.address.host })
        assertEquals(found.map { it.address.host }.toSet(), reported.toSet())
        assertEquals("each host is probed once", probed.size, probed.toSet().size)
        assertEquals(253 + 1, probed.size)
        assertTrue(found.all { it.address.port == 23232 && it.health == health })
        assertEquals(listOf(true, false), found.map { it.address.https })
    }
}
