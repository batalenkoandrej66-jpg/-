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
    val latencyMs: Int,
    val name: String = "",
    val hostId: String = "",
    val macAddress: String = "",
    val tailscaleIp: String = ""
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

    data class ParsedEndpoint(
        val host: String,
        val port: Int?,
        val useTls: Boolean
    )

    private val tunnelDomains = listOf(".trycloudflare.com", ".ngrok-free.app", ".ngrok.io", ".loca.lt", ".serveo.net")
    private val ipv4Regex = Regex("^(\\d{1,3}\\.){3}\\d{1,3}$")
    private val schemePrefixRegex = Regex("^(?i)(ws|wss|http|https)://")

    fun isIpv4(host: String): Boolean = ipv4Regex.matches(host.trim())

    /**
     * Parses LAN IP, IP:PORT, ws://, wss://, https://, and Cloudflare Tunnel URLs.
     */
    fun parseEndpoint(rawInput: String, fallbackPort: Int? = null, fallbackTls: Boolean = false): ParsedEndpoint {
        val trimmed = rawInput.trim()
        val lower = trimmed.lowercase()
        val explicitTls = lower.startsWith("wss://") || lower.startsWith("https://")
        val explicitPlain = lower.startsWith("ws://") || lower.startsWith("http://")

        var s = trimmed.replaceFirst(schemePrefixRegex, "")
        s = s.substringBefore("/").substringBefore("?").trim()

        val hasExplicitPort = s.contains(":") && s.count { it == ':' } == 1
        var hostPart = s
        var portPart: Int? = fallbackPort
        if (hasExplicitPort) {
            hostPart = s.substringBefore(":").trim()
            portPart = s.substringAfter(":").filter(Char::isDigit).toIntOrNull()
                ?.takeIf { it in 1..65535 } ?: fallbackPort
        }

        val isTunnelDomain = tunnelDomains.any { hostPart.lowercase().endsWith(it) }
        val isPlainIp = isIpv4(hostPart)
        val useTls = when {
            explicitTls -> true
            explicitPlain -> false
            isTunnelDomain -> true
            isPlainIp -> false
            else -> fallbackTls
        }
        val finalPort = when {
            useTls && !hasExplicitPort && (fallbackPort == null || fallbackPort == 8765 || fallbackPort == 5900) -> 443
            !useTls && !hasExplicitPort && fallbackPort == 443 -> RemoteProtocol.PULSEDECK_WS.defaultPort
            else -> portPart
        }
        return ParsedEndpoint(hostPart, finalPort, useTls)
    }

    /**
     * Strips ws://, wss://, http://, https://, paths, and splits accidental IP:PORT input.
     */
    fun sanitizeHostAndPort(rawInput: String, fallbackPort: Int? = null): Pair<String, Int?> {
        val parsed = parseEndpoint(rawInput, fallbackPort)
        return parsed.host to parsed.port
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
     * Instant UDP auto-discovery on port 8766 followed by /24 TCP port scan (8765 / 5900).
     */
    suspend fun scanLocalNetwork(
        onProgress: (Float) -> Unit,
        onHostFound: (DiscoveredHost) -> Unit
    ): List<DiscoveredHost> = withContext(Dispatchers.IO) {
        val found = java.util.Collections.synchronizedList(mutableListOf<DiscoveredHost>())
        val localIp = getLocalIpv4Address() ?: return@withContext emptyList()

        // 1. Instant UDP broadcast discovery for PulseDeck PC Host
        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 350
                val payload = "PULSEDECK_DISCOVER".toByteArray(Charsets.UTF_8)
                val bcastList = listOfNotNull(
                    detectSubnetBroadcast(),
                    "255.255.255.255"
                ).distinct()
                val sentAt = System.nanoTime()
                for (bcast in bcastList) {
                    runCatching {
                        sock.send(DatagramPacket(payload, payload.size, InetAddress.getByName(bcast), 8766))
                    }
                }
                val buf = ByteArray(1024)
                val deadline = System.currentTimeMillis() + 900L
                while (isActive && System.currentTimeMillis() < deadline) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                        val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        val json = org.json.JSONObject(text)
                        if (json.optString("app") == "PulseDeck") {
                            val ip = pkt.address.hostAddress ?: continue
                            val port = json.optInt("port", RemoteProtocol.PULSEDECK_WS.defaultPort)
                            val rtt = ((System.nanoTime() - sentAt) / 1_000_000L).toInt().coerceAtLeast(1)
                            val host = DiscoveredHost(
                                ipAddress = ip,
                                port = port,
                                protocol = RemoteProtocol.PULSEDECK_WS,
                                latencyMs = rtt,
                                name = json.optString("name", ""),
                                hostId = json.optString("host_id", ""),
                                macAddress = json.optString("mac", ""),
                                tailscaleIp = json.optString("tailscale_ip", "")
                            )
                            if (found.none { it.ipAddress == ip && it.port == port }) {
                                found.add(host)
                                onHostFound(host)
                            }
                        }
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        }
        onProgress(0.15f)

        val parts = localIp.split(".")
        if (parts.size != 4) return@withContext found.sortedBy { it.latencyMs }
        val prefix = "${parts[0]}.${parts[1]}.${parts[2]}"

        val targets = listOf(
            RemoteProtocol.PULSEDECK_WS to RemoteProtocol.PULSEDECK_WS.defaultPort,
            RemoteProtocol.VNC_RFB to RemoteProtocol.VNC_RFB.defaultPort
        )
        val totalHosts = 254
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val semaphore = Semaphore(28)

        coroutineScope {
            (1..254).map { octet ->
                async {
                    if (!isActive) return@async
                    val ip = "$prefix.$octet"
                    if (ip == localIp) {
                        onProgress(0.15f + 0.85f * (done.incrementAndGet().toFloat() / totalHosts))
                        return@async
                    }
                    semaphore.withPermit {
                        for ((proto, port) in targets) {
                            if (!isActive) break
                            if (found.any { it.ipAddress == ip && it.port == port }) continue
                            val rtt = pingHost(ip, port, timeoutMs = 280)
                            if (rtt > 0) {
                                val host = DiscoveredHost(ip, port, proto, rtt)
                                if (found.none { it.ipAddress == ip && it.port == port }) {
                                    found.add(host)
                                    onHostFound(host)
                                }
                            }
                        }
                    }
                    onProgress(0.15f + 0.85f * (done.incrementAndGet().toFloat() / totalHosts))
                }
            }.awaitAll()
        }
        found.sortedBy { it.latencyMs }
    }

    /**
     * Fast UDP 8766 broadcast lookup to locate a previously saved PC even after DHCP changed its IP.
     */
    suspend fun findHostByIdentity(hostId: String, macAddress: String, timeoutMs: Long = 1200L): DiscoveredHost? =
        withContext(Dispatchers.IO) {
            val cleanId = hostId.trim()
            val cleanMac = macAddress.trim().lowercase().replace("-", ":")
            if (cleanId.isEmpty() && cleanMac.isEmpty()) return@withContext null
            runCatching {
                DatagramSocket().use { sock ->
                    sock.broadcast = true
                    sock.soTimeout = 350
                    val payload = "PULSEDECK_DISCOVER".toByteArray(Charsets.UTF_8)
                    val bcastList = listOfNotNull(
                        detectSubnetBroadcast(),
                        "255.255.255.255"
                    ).distinct()
                    val sentAt = System.nanoTime()
                    for (bcast in bcastList) {
                        runCatching {
                            sock.send(DatagramPacket(payload, payload.size, InetAddress.getByName(bcast), 8766))
                        }
                    }
                    val buf = ByteArray(1024)
                    val deadline = System.currentTimeMillis() + timeoutMs
                    while (isActive && System.currentTimeMillis() < deadline) {
                        val pkt = DatagramPacket(buf, buf.size)
                        try {
                            sock.receive(pkt)
                            val text = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                            val json = org.json.JSONObject(text)
                            if (json.optString("app") != "PulseDeck") continue
                            val replyId = json.optString("host_id", "").trim()
                            val replyMac = json.optString("mac", "").trim().lowercase().replace("-", ":")
                            val idMatch = cleanId.isNotEmpty() && replyId.equals(cleanId, ignoreCase = true)
                            val macMatch = cleanMac.isNotEmpty() && replyMac == cleanMac
                            if (idMatch || macMatch) {
                                val ip = pkt.address.hostAddress ?: continue
                                val port = json.optInt("port", RemoteProtocol.PULSEDECK_WS.defaultPort)
                                val rtt = ((System.nanoTime() - sentAt) / 1_000_000L).toInt().coerceAtLeast(1)
                                return@withContext DiscoveredHost(
                                    ipAddress = ip,
                                    port = port,
                                    protocol = RemoteProtocol.PULSEDECK_WS,
                                    latencyMs = rtt,
                                    name = json.optString("name", ""),
                                    hostId = replyId,
                                    macAddress = json.optString("mac", ""),
                                    tailscaleIp = json.optString("tailscale_ip", "")
                                )
                            }
                        } catch (_: java.net.SocketTimeoutException) {
                            continue
                        } catch (_: Exception) {
                            break
                        }
                    }
                    null
                }
            }.getOrNull()
        }
}
