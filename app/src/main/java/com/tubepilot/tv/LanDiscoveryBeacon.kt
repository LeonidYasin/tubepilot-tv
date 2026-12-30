package com.tubepilot.tv

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.URL
import java.net.HttpURLConnection
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dual-layer LAN discovery responder/beacon for TV boxes (Xiaomi Mi Box 4, Vontar X3):
 * 1) Periodic UDP announcements + on-demand replies (`TUBEPILOT_DISCOVER`) on port 8779
 *    sent to multicast `224.0.0.168` + broadcast `255.255.255.255` + interface broadcast,
 *    bound outside any VPN tunnel when a physical Wi-Fi/Ethernet network is available.
 * 2) Clients on AP-isolated networks can scan `/24` via `GET :8778/api/v1/health`.
 * Never includes Bearer tokens in UDP announcements.
 */
class LanDiscoveryBeacon(
    private val context: Context,
    private val boundHttpPort: Int
) {
    companion object {
        const val DISCOVERY_PORT = 8779
        const val MULTICAST_GROUP = "224.0.0.168"
        const val DISCOVER_PROBE = "TUBEPILOT_DISCOVER"
        private const val ANNOUNCE_INTERVAL_MS = 4_500L

        private val VIRTUAL_PREFIXES = listOf("tun", "tap", "ppp", "dummy", "lo", "rmnet", "ccmni", "v4-rmnet")

        fun isPhysicalLanInterface(name: String?): Boolean {
            val lower = name?.trim()?.lowercase().orEmpty()
            return lower.isNotEmpty() && VIRTUAL_PREFIXES.none { lower.startsWith(it) }
        }

        fun findPhysicalLanIps(): List<String> {
            val ips = linkedSetOf<String>()
            runCatching {
                for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    if (!ni.isUp || ni.isLoopback || !isPhysicalLanInterface(ni.name)) continue
                    for (addr in Collections.list(ni.inetAddresses)) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                            addr.hostAddress?.trim()?.takeIf { it.isNotEmpty() }?.let { ips += it }
                        }
                    }
                }
            }
            return ips.toList()
        }

        fun collectBroadcastTargets(): List<String> {
            val targets = linkedSetOf("255.255.255.255", MULTICAST_GROUP)
            runCatching {
                for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    if (!ni.isUp || ni.isLoopback || !isPhysicalLanInterface(ni.name)) continue
                    for (ia in ni.interfaceAddresses) {
                        val b = ia.broadcast as? Inet4Address ?: continue
                        val addr = b.hostAddress?.trim().orEmpty()
                        if (addr.isNotEmpty() && addr != "0.0.0.0") targets += addr
                    }
                }
            }
            return targets.toList()
        }

        fun buildAnnouncementJson(
            httpPort: Int,
            ips: List<String>,
            versionName: String = BuildConfig.VERSION_NAME,
            deviceModel: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        ): JSONObject {
            val urlArr = JSONArray()
            val ipArr = JSONArray()
            ips.forEach { ip ->
                ipArr.put(ip)
                urlArr.put("http://$ip:$httpPort")
            }
            return JSONObject()
                .put("service", "tubepilot-tv")
                .put("app", "TubePilot TV")
                .put("version", versionName)
                .put("device", deviceModel)
                .put("port", httpPort)
                .put("discoveryPort", DISCOVERY_PORT)
                .put("ips", ipArr)
                .put("urls", urlArr)
                .put("healthPath", "/api/v1/health")
        }

        data class DiscoveredPeer(
            val ip: String,
            val port: Int,
            val device: String,
            val version: String
        )

        fun extractSubnetPrefixes(ips: List<String>): List<String> {
            val prefixes = linkedSetOf<String>()
            ips.forEach { raw ->
                val parts = raw.trim().split('.')
                if (parts.size == 4 && parts.all { p -> p.toIntOrNull() in 0..255 }) {
                    prefixes += "${parts[0]}.${parts[1]}.${parts[2]}"
                }
            }
            return prefixes.toList()
        }

        fun discoverLanPeers(context: Context, timeoutMs: Int = 1_300, httpPort: Int = 8778): List<DiscoveredPeer> {
            val ownIps = findPhysicalLanIps().toSet()
            val results = linkedMapOf<String, DiscoveredPeer>()
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val physNet: Network? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && cm != null) {
                cm.allNetworks.firstOrNull { net ->
                    val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                        (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
                }
            } else null

            runCatching {
                DatagramSocket().use { sock ->
                    sock.broadcast = true
                    sock.soTimeout = 300
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && physNet != null) {
                        runCatching { physNet.bindSocket(sock) }
                    }
                    val probe = DISCOVER_PROBE.toByteArray(Charsets.UTF_8)
                    for (target in collectBroadcastTargets()) {
                        runCatching {
                            val addr = InetAddress.getByName(target)
                            sock.send(DatagramPacket(probe, probe.size, addr, DISCOVERY_PORT))
                        }
                    }
                    val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(400, 2_000)
                    val buf = ByteArray(2048)
                    while (System.currentTimeMillis() < deadline) {
                        val pkt = DatagramPacket(buf, buf.size)
                        val received = runCatching { sock.receive(pkt); true }.getOrDefault(false)
                        if (!received) continue
                        val raw = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                        val json = runCatching { JSONObject(raw) }.getOrNull() ?: continue
                        if (json.optString("service") != "tubepilot-tv") continue
                        val senderIp = pkt.address?.hostAddress?.trim().orEmpty()
                        val peerIp = (0 until (json.optJSONArray("ips")?.length() ?: 0))
                            .mapNotNull { json.optJSONArray("ips")?.optString(it)?.trim()?.takeIf { s -> s.isNotEmpty() } }
                            .firstOrNull { it !in ownIps }
                            ?: senderIp
                        if (peerIp.isBlank() || peerIp in ownIps) continue
                        val peerPort = json.optInt("port", httpPort)
                        results[peerIp] = DiscoveredPeer(
                            ip = peerIp,
                            port = peerPort,
                            device = json.optString("device", "TubePilot TV"),
                            version = json.optString("version", "")
                        )
                    }
                }
            }
            if (results.isEmpty()) {
                discoverHttpSubnetPeers(ownIps, httpPort).forEach { peer ->
                    results.putIfAbsent(peer.ip, peer)
                }
            }
            return results.values.toList()
        }

        private fun discoverHttpSubnetPeers(ownIps: Set<String>, httpPort: Int): List<DiscoveredPeer> {
            val prefixes = extractSubnetPrefixes(ownIps.toList())
            if (prefixes.isEmpty()) return emptyList()
            val found = ConcurrentHashMap<String, DiscoveredPeer>()
            val pool = Executors.newFixedThreadPool(32)
            try {
                for (prefix in prefixes.take(3)) {
                    for (host in 1..254) {
                        val ip = "$prefix.$host"
                        if (ip in ownIps) continue
                        pool.submit {
                            runCatching {
                                val conn = (URL("http://$ip:$httpPort/api/v1/health").openConnection() as HttpURLConnection).apply {
                                    connectTimeout = 260
                                    readTimeout = 450
                                    requestMethod = "GET"
                                }
                                try {
                                    if (conn.responseCode in 200..299) {
                                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                                        val json = JSONObject(body)
                                        val appName = json.optString("app", "")
                                        if (appName.contains("TubePilot", ignoreCase = true)) {
                                            found[ip] = DiscoveredPeer(
                                                ip = ip,
                                                port = json.optInt("port", httpPort),
                                                device = appName,
                                                version = json.optString("version", "")
                                            )
                                        }
                                    }
                                } finally {
                                    conn.disconnect()
                                }
                            }
                        }
                    }
                }
                pool.shutdown()
                pool.awaitTermination(3_200L, TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
            } finally {
                runCatching { pool.shutdownNow() }
            }
            return found.values.sortedBy { it.ip }
        }
    }

    private val running = AtomicBoolean(true)
    private var socket: DatagramSocket? = null
    private var senderThread: Thread? = null
    private var receiverThread: Thread? = null

    fun start() {
        val mcastAddr = runCatching { InetAddress.getByName(MULTICAST_GROUP) }.getOrNull()
        val sock: DatagramSocket? = runCatching {
            MulticastSocket(null).apply {
                reuseAddress = true
                broadcast = true
                timeToLive = 2
                bind(InetSocketAddress(DISCOVERY_PORT))
                if (mcastAddr != null) {
                    runCatching { joinGroup(mcastAddr) }
                    runCatching {
                        for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                            if (ni.isUp && !ni.isLoopback && isPhysicalLanInterface(ni.name)) {
                                runCatching { joinGroup(InetSocketAddress(mcastAddr, DISCOVERY_PORT), ni) }
                            }
                        }
                    }
                }
            }
        }.getOrNull() ?: runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(DISCOVERY_PORT))
            }
        }.getOrNull()

        socket = sock ?: return

        senderThread = Thread({
            while (running.get()) {
                runCatching { sendAnnouncement(sock, null) }
                try {
                    Thread.sleep(ANNOUNCE_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "TubePilotLanBeaconTx").apply { isDaemon = true; start() }

        receiverThread = Thread({
            val buf = ByteArray(1024)
            while (running.get()) {
                val pkt = DatagramPacket(buf, buf.size)
                val ok = runCatching { sock.receive(pkt); true }.getOrDefault(false)
                if (!ok || !running.get()) break
                val msg = runCatching { String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8) }.getOrDefault("")
                if (msg.contains(DISCOVER_PROBE)) {
                    runCatching { sendAnnouncement(sock, pkt.socketAddress) }
                }
            }
        }, "TubePilotLanBeaconRx").apply { isDaemon = true; start() }
    }

    fun stop() {
        running.set(false)
        runCatching { socket?.close() }
        socket = null
        senderThread?.interrupt()
        receiverThread?.interrupt()
    }

    private fun sendAnnouncement(sock: DatagramSocket, directTarget: java.net.SocketAddress?) {
        val ips = findPhysicalLanIps()
        if (ips.isEmpty()) return
        val bytes = buildAnnouncementJson(boundHttpPort, ips).toString().toByteArray(Charsets.UTF_8)
        val physNet = findPhysicalLanNetwork()
        val sender = runCatching {
            DatagramSocket().apply {
                broadcast = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && physNet != null) {
                    runCatching { physNet.bindSocket(this) }
                }
            }
        }.getOrNull()

        try {
            val activeSock = sender ?: sock
            if (directTarget != null) {
                activeSock.send(DatagramPacket(bytes, bytes.size, directTarget))
                return
            }
            for (target in collectBroadcastTargets()) {
                runCatching {
                    val addr = InetAddress.getByName(target)
                    activeSock.send(DatagramPacket(bytes, bytes.size, addr, DISCOVERY_PORT))
                }
            }
        } finally {
            sender?.close()
        }
    }

    @Suppress("DEPRECATION")
    private fun findPhysicalLanNetwork(): Network? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            ) {
                return net
            }
        }
        return null
    }
}
