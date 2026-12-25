package com.example.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import com.example.data.local.RemoteProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

data class DiscoveredHost(
    val ipAddress: String,
    val port: Int,
    val protocol: RemoteProtocol,
    val latencyMs: Int
)

object NetworkValidators {
    private val hostRegex = Regex("^[a-zA-Z0-9._-]+$")
    private val macRegex = Regex("^([0-9A-Fa-f]{2}[:-]){5}([0-9A-Fa-f]{2})$")

    fun isValidHost(host: String): Boolean {
        val trimmed = host.trim()
        if (trimmed.isEmpty() || trimmed.length > 253) return false
        return hostRegex.matches(trimmed)
    }

    fun isValidPort(portText: String): Boolean {
        val port = portText.trim().toIntOrNull() ?: return false
        return port in 1..65535
    }

    fun isValidMac(mac: String): Boolean {
        val trimmed = mac.trim()
        if (trimmed.isEmpty()) return true // optional field
        return macRegex.matches(trimmed)
    }

    /**
     * Strips ws://, wss://, http://, https://, paths, and splits accidental IP:PORT input.
     */
    fun sanitizeHostAndPort(rawInput: String, fallbackPort: Int? = null): Pair<String, Int?> {
        var s = rawInput.trim()
            .removePrefix("ws://")
            .removePrefix("wss://")
            .removePrefix("http://")
            .removePrefix("https://")
        s = s.substringBefore("/").substringBefore("?").trim()
        if (s.contains(":") && s.count { it == ':' } == 1) {
            val hostPart = s.substringBefore(":").trim()
            val portPart = s.substringAfter(":").filter(Char::isDigit).toIntOrNull()
            return hostPart to (portPart?.takeIf { it in 1..65535 } ?: fallbackPort)
        }
        return s to fallbackPort
    }
}

class NetworkTools(private val context: Context) {

    /**
     * Real TCP socket RTT measurement. Returns latency in ms, or -1 if unreachable.
     */
    suspend fun pingHost(host: String, port: Int, timeoutMs: Int = 1100): Int = withContext(Dispatchers.IO) {
        if (host.isBlank() || port !in 1..65535) return@withContext -1
        val start = System.nanoTime()
        return@withContext try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host.trim(), port), timeoutMs)
            }
            ((System.nanoTime() - start) / 1_000_000L).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            -1
        }
    }

    /**
     * Sends a real 102-byte Wake-on-LAN UDP magic packet to the broadcast address (port 9).
     */
    suspend fun sendWakeOnLan(macAddress: String, broadcastIp: String = "255.255.255.255"): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleaned = macAddress.trim().replace("-", ":")
                require(NetworkValidators.isValidMac(cleaned) && cleaned.isNotEmpty()) {
                    "Неверный формат MAC-адреса. Используйте AA:BB:CC:DD:EE:FF"
                }
                val macBytes = cleaned.split(":").map { it.toInt(16).toByte() }.toByteArray()
                val packet = ByteArray(6 + 16 * macBytes.size)
                for (i in 0 until 6) packet[i] = 0xFF.toByte()
                for (i in 6 until packet.size step macBytes.size) {
                    System.arraycopy(macBytes, 0, packet, i, macBytes.size)
                }

                val targetSubnetBroadcast = detectSubnetBroadcast() ?: broadcastIp
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    val target = InetAddress.getByName(targetSubnetBroadcast)
                    socket.send(DatagramPacket(packet, packet.size, target, 9))
                    if (targetSubnetBroadcast != "255.255.255.255") {
                        socket.send(
                            DatagramPacket(
                                packet,
                                packet.size,
                                InetAddress.getByName("255.255.255.255"),
                                9
                            )
                        )
                    }
                }
            }
        }

    fun getLocalIpv4Address(): String? {
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val lp: LinkProperties? = cm?.getLinkProperties(cm.activeNetwork)
            val linkIp = lp?.linkAddresses
                ?.mapNotNull { it.address as? Inet4Address }
                ?.firstOrNull { !it.isLoopbackAddress }
                ?.hostAddress
            if (linkIp != null) return linkIp
        }
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }

    private fun detectSubnetBroadcast(): String? {
        val localIp = getLocalIpv4Address() ?: return null
        val parts = localIp.split(".")
        if (parts.size != 4) return null
        return "${parts[0]}.${parts[1]}.${parts[2]}.255"
    }

    /**
     * Real local /24 subnet TCP port scanner for PulseDeck WS (8765) and VNC (5900).
     */
    suspend fun scanLocalNetwork(
        onProgress: (Float) -> Unit,
        onHostFound: (DiscoveredHost) -> Unit
    ): List<DiscoveredHost> = withContext(Dispatchers.IO) {
        val localIp = getLocalIpv4Address() ?: return@withContext emptyList()
        val parts = localIp.split(".")
        if (parts.size != 4) return@withContext emptyList()
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"

        val targets = listOf(
            RemoteProtocol.PULSEDECK_WS to RemoteProtocol.PULSEDECK_WS.defaultPort,
            RemoteProtocol.VNC_RFB to RemoteProtocol.VNC_RFB.defaultPort
        )
        val totalHosts = 254
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val semaphore = Semaphore(28)
        val found = java.util.Collections.synchronizedList(mutableListOf<DiscoveredHost>())

        coroutineScope {
            (1..254).map { octet ->
                async {
                    if (!isActive) return@async
                    val ip = "$prefix.$octet"
                    if (ip == localIp) {
                        onProgress(done.incrementAndGet().toFloat() / totalHosts)
                        return@async
                    }
                    semaphore.withPermit {
                        for ((proto, port) in targets) {
                            if (!isActive) break
                            val rtt = pingHost(ip, port, timeoutMs = 280)
                            if (rtt > 0) {
                                val host = DiscoveredHost(ip, port, proto, rtt)
                                found.add(host)
                                onHostFound(host)
                            }
                        }
                    }
                    onProgress(done.incrementAndGet().toFloat() / totalHosts)
                }
            }.awaitAll()
        }
        found.sortedBy { it.latencyMs }
    }
}
