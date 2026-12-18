package com.ilieinc.harborlauncher.tv.media

import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A server found on the home network. */
data class FoundServer(val name: String, val address: String)

/**
 * Finds Jellyfin and Seerr servers on the TV's network, so nobody has to type an address with a remote.
 * Jellyfin answers its own UDP discovery broadcast (port 7359). Seerr has no discovery, so Harbor looks for its
 * default port (5055) on the Jellyfin hosts first and then on the rest of the TV's /24 network.
 */
object ServerDiscovery {
    private const val TAG = "HarborDiscovery"
    private const val JELLYFIN_PORT = 7359
    private const val SEERR_PORT = 5055

    suspend fun jellyfin(timeoutMs: Int = 2_500): List<FoundServer> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, FoundServer>()
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 400
                val ask = "Who is JellyfinServer?".toByteArray()
                for (target in broadcastAddresses()) {
                    runCatching { socket.send(DatagramPacket(ask, ask.size, target, JELLYFIN_PORT)) }
                }
                val end = System.currentTimeMillis() + timeoutMs
                val buffer = ByteArray(4096)
                while (System.currentTimeMillis() < end) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    val json = runCatching { JSONObject(String(packet.data, 0, packet.length)) }.getOrNull() ?: continue
                    val address = json.optString("Address").trimEnd('/').ifEmpty { "http://${packet.address.hostAddress}:8096" }
                    val id = json.optString("Id").ifEmpty { address }
                    found[id] = FoundServer(json.optString("Name").ifEmpty { "Jellyfin" }, address)
                }
            }
        }.onFailure { Log.w(TAG, "jellyfin discovery", it) }
        found.values.toList()
    }

    /** Looks for Seerr on [likelyHosts] first, then on every address of the TV's /24 networks. */
    suspend fun seerr(likelyHosts: List<String> = emptyList()): List<FoundServer> = withContext(Dispatchers.IO) {
        val hosts = LinkedHashSet<String>()
        hosts += likelyHosts
        for (local in localAddresses()) {
            val prefix = local.hostAddress!!.substringBeforeLast('.')
            for (i in 1..254) hosts += "$prefix.$i"
        }
        val gate = Semaphore(48)
        val open = coroutineScope {
            hosts.map { host -> async { gate.withPermit { host.takeIf { portOpen(it, SEERR_PORT) } } } }.awaitAll().filterNotNull()
        }
        open.mapNotNull { host ->
            val base = "http://$host:$SEERR_PORT"
            val status = runCatching { Http.call("$base/api/v1/status").json() }.getOrNull()
            if (status?.has("version") == true) FoundServer("Seerr on $host", base) else null
        }
    }

    private fun portOpen(host: String, port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(host, port), 350) }
        true
    }.getOrDefault(false)

    private fun localAddresses(): List<Inet4Address> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }
            .mapNotNull { it.address as? Inet4Address }
            .filter { it.isSiteLocalAddress }
    }.getOrDefault(emptyList())

    private fun broadcastAddresses(): List<InetAddress> {
        val own = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses }
                .mapNotNull { it.broadcast }
        }.getOrDefault(emptyList())
        return (own + InetAddress.getByName("255.255.255.255")).distinct()
    }
}
