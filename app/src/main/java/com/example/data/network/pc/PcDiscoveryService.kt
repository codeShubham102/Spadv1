package com.example.data.network.pc

import android.content.Context
import android.net.wifi.WifiManager
import com.example.core.model.DiscoveredPc
import com.example.core.model.PacketConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/**
 * Discovers computers running S!pad PC Receiver on the local Wi-Fi network
 * via UDP broadcast probes (255.255.255.255 + active subnet broadcast + saved PC direct probe)
 * and passive listening for receiver beacons on UDP port 5151.
 */
class PcDiscoveryService(private val context: Context) {

    private val _discoveredPcs = MutableStateFlow<List<DiscoveredPc>>(emptyList())
    val discoveredPcs: StateFlow<List<DiscoveredPc>> = _discoveredPcs.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val foundMap = LinkedHashMap<String, DiscoveredPc>()

    fun seedSavedPc(ip: String, port: Int, name: String) {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return
        val displayName = name.ifBlank { "Saved Gaming PC" }
        val key = "$cleanIp:$port"
        if (!foundMap.containsKey(key)) {
            foundMap[key] = DiscoveredPc(
                id = key,
                name = displayName,
                ipAddress = cleanIp,
                port = port,
                osName = "Saved PC",
                driverMode = "Tap to Reconnect",
                isSaved = true
            )
            emitSorted()
        }
    }

    fun addManualPc(ip: String, port: Int = PacketConstants.DEFAULT_PC_PORT) {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return
        val key = "$cleanIp:$port"
        foundMap[key] = DiscoveredPc(
            id = key,
            name = "Gaming PC ($cleanIp)",
            ipAddress = cleanIp,
            port = port,
            osName = "Manual IP",
            driverMode = "UDP Direct"
        )
        emitSorted()
    }

    suspend fun startDiscovery(savedIp: String = "") = withContext(Dispatchers.IO) {
        if (_isScanning.value) return@withContext
        _isScanning.value = true

        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = try {
            wifiManager?.createMulticastLock("spad_pc_discovery_lock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            null
        }

        var probeSocket: DatagramSocket? = null
        var beaconSocket: DatagramSocket? = null

        try {
            probeSocket = DatagramSocket().apply {
                broadcast = true
                soTimeout = 350
            }

            // Optional passive listener for PC receiver beacons on port 5151
            beaconSocket = try {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(PacketConstants.DISCOVERY_PORT))
                    soTimeout = 250
                }
            } catch (_: Exception) {
                null
            }

            val probeBytes = PacketConstants.DISCOVERY_PROBE.toByteArray(Charsets.UTF_8)
            val targets = buildBroadcastTargets(savedIp)

            // Send 3 waves of discovery probes across 3.0 seconds
            val endTime = System.currentTimeMillis() + 3000L
            var lastProbeSent = 0L

            val receiveBuf = ByteArray(1024)
            while (System.currentTimeMillis() < endTime) {
                val now = System.currentTimeMillis()
                if (now - lastProbeSent >= 900L) {
                    lastProbeSent = now
                    for (target in targets) {
                        try {
                            val packet = DatagramPacket(
                                probeBytes,
                                probeBytes.size,
                                target,
                                PacketConstants.DISCOVERY_PORT
                            )
                            probeSocket.send(packet)
                        } catch (_: Exception) {}
                    }
                }

                // Read direct responses to our probe
                try {
                    val resp = DatagramPacket(receiveBuf, receiveBuf.size)
                    probeSocket.receive(resp)
                    handleDiscoveryPayload(resp.data, resp.length, resp.address?.hostAddress)
                } catch (_: SocketTimeoutException) {
                } catch (_: Exception) {}

                // Also read unsolicited PC beacons if bound
                beaconSocket?.let { bSock ->
                    try {
                        val bResp = DatagramPacket(receiveBuf, receiveBuf.size)
                        bSock.receive(bResp)
                        handleDiscoveryPayload(bResp.data, bResp.length, bResp.address?.hostAddress)
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
        } finally {
            try { probeSocket?.close() } catch (_: Exception) {}
            try { beaconSocket?.close() } catch (_: Exception) {}
            try { multicastLock?.release() } catch (_: Exception) {}
            _isScanning.value = false
        }
    }

    private fun handleDiscoveryPayload(data: ByteArray, length: Int, senderIp: String?) {
        if (length <= 0 || senderIp.isNullOrBlank()) return
        val text = String(data, 0, length, Charsets.UTF_8).trim()
        if (!text.startsWith("{")) return

        try {
            val json = JSONObject(text)
            val magic = json.optString("magic", "")
            if (magic != "SPAD_PC" && magic != "SPAD_PC_BEACON") return

            val ip = json.optString("ip", "").ifBlank { senderIp }
            val port = json.optInt("port", PacketConstants.DEFAULT_PC_PORT)
            val name = json.optString("name", "Gaming PC").ifBlank { "Gaming PC" }
            val os = json.optString("os", "PC")
            val driver = json.optString("driver", "Xbox 360")
            val version = json.optString("version", "2.0")

            val key = "$ip:$port"
            foundMap[key] = DiscoveredPc(
                id = key,
                name = name,
                ipAddress = ip,
                port = port,
                osName = os,
                driverMode = driver,
                version = version,
                isSaved = false
            )
            emitSorted()
        } catch (_: Exception) {}
    }

    private fun buildBroadcastTargets(savedIp: String): List<InetAddress> {
        val result = LinkedHashSet<InetAddress>()
        try {
            result.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) {}

        // Collect all interface-specific subnet broadcast addresses (crucial for Android Wi-Fi)
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ifaceAddr in iface.interfaceAddresses) {
                    val addr = ifaceAddr.address
                    val bcast = ifaceAddr.broadcast
                    if (addr is Inet4Address && bcast != null) {
                        result.add(bcast)
                    }
                }
            }
        } catch (_: Exception) {}

        // Also probe the saved PC directly in case the router blocks LAN broadcasts
        if (savedIp.isNotBlank()) {
            try {
                result.add(InetAddress.getByName(savedIp.trim()))
            } catch (_: Exception) {}
        }

        return result.toList()
    }

    private fun emitSorted() {
        // Put live discovered PCs ahead of stale saved placeholders
        _discoveredPcs.value = foundMap.values.sortedWith(
            compareBy<DiscoveredPc> { it.isSaved }.thenBy { it.name }
        )
    }
}
