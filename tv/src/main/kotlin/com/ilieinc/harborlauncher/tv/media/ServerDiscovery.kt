package com.ilieinc.harborlauncher.tv.media

import android.util.Log
import com.ilieinc.harborlauncher.tv.core.ServerUrl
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
import kotlinx.coroutines.ensureActive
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
                    ensureActive()
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    val json = runCatching { JSONObject(String(packet.data, 0, packet.length)) }.getOrNull() ?: continue
                    if (!json.has("Id") && !json.has("Address")) continue
                    val address = ServerUrl.shareable(json.optString("Address")) ?: "http://${packet.address.hostAddress}:8096"
                    val id = json.optString("Id").ifEmpty { address }
                    found[id] = FoundServer(json.optString("Name").ifEmpty { "Jellyfin" }, address)
                }
            }
        }.onFailure {
            ensureActive()
            Log.w(TAG, "jellyfin discovery", it)
        }
        found.values.toList()
    }

    /** The optional Wholphin Jellyfin plugin returns the configured Seerr URL, never a Seerr login. */
    suspend fun wholphin(media: MediaServers): FoundServer? {
        val session = media.jellyfin.value ?: return null
        // The current companion plugin may return a login object. Never import or store it.
        for ((path, field) in listOf("seerrsettings" to "serverUrl", "settings" to "seerrUrl")) {
            if (session != media.jellyfin.value) return null
            val link = runCatching {
                Http.call(
                    session.baseUrl + "/wholphin/" + path,
                    headers = media.jellyfinClient.authHeader(session),
                    timeoutMs = 2_500,
                ).json().optString(field)
            }.getOrNull()
            val address = ServerUrl.shareable(link) ?: continue
            if (session != media.jellyfin.value) return null
            return FoundServer("Wholphin", address)
        }
        return null
    }

    /** Try the connected or advertised Jellyfin host before looking for standalone LAN servers. */
    suspend fun seerr(jellyfinUrl: String?): List<FoundServer> = withContext(Dispatchers.IO) {
        val known = listOfNotNull(jellyfinUrl).ifEmpty { jellyfin(1_000).map { it.address } }
            .mapNotNull { runCatching { java.net.URI(it).host }.getOrNull() }.toSet()
        val nearby = findSeerr(known)
        if (nearby.isNotEmpty()) return@withContext nearby
        val hosts = LinkedHashSet<String>()
        for (local in localAddresses()) {
            val prefix = local.hostAddress!!.substringBeforeLast('.')
            for (i in 1..254) hosts += "$prefix.$i"
        }
        findSeerr(hosts - known)
    }

    private suspend fun findSeerr(hosts: Set<String>): List<FoundServer> = coroutineScope {
        val gate = Semaphore(24)
        hosts.map { host ->
            async {
                gate.withPermit {
                    if (!portOpen(host, SEERR_PORT)) return@withPermit null
                    val base = "http://$host:$SEERR_PORT"
                    val status = runCatching { Http.call("$base/api/v1/status", timeoutMs = 1_500).json() }.getOrNull()
                    if (status?.has("version") == true) FoundServer("Seerr on $host", base) else null
                }
            }
        }.awaitAll().filterNotNull()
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
