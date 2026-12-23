package org.reolinklocal.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * Finds devices with an open camera port in the local network of the phone.
 *
 * The search opens a TCP connection to each address of the Wi-Fi or Ethernet network and closes it at once. It
 * sends no login and no data. All addresses are private addresses of the network that the phone is in, and the
 * connections use that network directly, also when a VPN is on.
 */
class LanSearch(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    private class Probe(val network: Network, val address: Int)

    /** The found addresses in order. Null if the phone is in no local network. */
    suspend fun search(port: Int, onProgress: (done: Int, total: Int) -> Unit): List<String>? {
        val probes = probes()
        if (probes.isEmpty()) return null
        val done = AtomicInteger()
        val parallel = Semaphore(PARALLEL_PROBES)
        onProgress(0, probes.size)
        return withContext(Dispatchers.IO) {
            coroutineScope {
                probes.map { probe ->
                    async {
                        val isOpen = parallel.withPermit { isOpen(probe, port) }
                        onProgress(done.incrementAndGet(), probes.size)
                        probe.address.takeIf { isOpen }
                    }
                }.awaitAll()
            }
        }.filterNotNull().sortedBy { it.toUInt() }.map(::ipv4Text)
    }

    private fun probes(): List<Probe> {
        @Suppress("DEPRECATION") // The callback API gives the same list, but later.
        val networks = manager.allNetworks
        return networks.flatMap { network ->
            val abilities = manager.getNetworkCapabilities(network)
            val isLocal = abilities != null && !abilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (abilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    abilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
            if (!isLocal) return@flatMap emptyList()
            manager.getLinkProperties(network)?.linkAddresses.orEmpty().flatMap { link ->
                val own = link.address as? Inet4Address ?: return@flatMap emptyList()
                subnetHosts(ipv4(own.address), link.prefixLength).map { Probe(network, it) }
            }
        }.distinctBy { it.address }
    }

    private fun isOpen(probe: Probe, port: Int): Boolean = try {
        probe.network.socketFactory.createSocket().use { socket ->
            socket.connect(InetSocketAddress(InetAddress.getByAddress(ipv4Bytes(probe.address)), port), CONNECT_TIMEOUT)
        }
        true
    } catch (_: IOException) {
        false
    }

    private companion object {
        const val PARALLEL_PROBES = 64
        const val CONNECT_TIMEOUT = 1_000
    }
}
