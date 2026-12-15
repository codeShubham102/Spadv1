package com.example.data.network.consoles

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import com.example.core.model.GamepadButton
import com.example.core.model.SpadInputState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

data class ConsoleSHost(
    val name: String,
    val ipAddress: String,
    val udpPort: Int = ConsoleSProtocol.DEFAULT_UDP_PORT,
    val wsPort: Int = ConsoleSProtocol.DEFAULT_WS_PORT,
    val isAutoDiscovered: Boolean = true
)

sealed class ConsoleSConnectionState {
    data object Disconnected : ConsoleSConnectionState()
    data class Connecting(val host: ConsoleSHost) : ConsoleSConnectionState()
    data class Connected(val host: ConsoleSHost) : ConsoleSConnectionState()
    data class Error(val message: String) : ConsoleSConnectionState()
}

/**
 * Pure protocol codec, UDP discovery response parser, and QR/manual-IP pairing parser
 * for ConsoleS Hub Mode & Single-Phone Dual-Screen TV Mode.
 */
object ConsoleSProtocol {
    const val SERVICE_TYPE = "_consoles._tcp."
    const val DISCOVER_PAYLOAD = "DISCOVER_CONSOLES"
    const val DEFAULT_UDP_PORT = 9090
    const val DEFAULT_WS_PORT = 8765
    const val DEVICE_NAME = "S!pad"

    // Streaming cadence: ~60Hz during active input, ~25Hz steady heartbeat while idle
    const val ACTIVE_STREAM_INTERVAL_MS = 16L
    const val IDLE_HEARTBEAT_INTERVAL_MS = 40L

    // Exact 17-bit ConsoleS button bitmask positions (bits 0..16)
    const val BIT_CROSS = 1 shl 0       // 0: Cross (A)
    const val BIT_CIRCLE = 1 shl 1      // 1: Circle (B)
    const val BIT_SQUARE = 1 shl 2      // 2: Square (X)
    const val BIT_TRIANGLE = 1 shl 3    // 3: Triangle (Y)
    const val BIT_DPAD_UP = 1 shl 4     // 4: D-Pad Up
    const val BIT_DPAD_DOWN = 1 shl 5   // 5: D-Pad Down
    const val BIT_DPAD_LEFT = 1 shl 6   // 6: D-Pad Left
    const val BIT_DPAD_RIGHT = 1 shl 7  // 7: D-Pad Right
    const val BIT_L1 = 1 shl 8          // 8: L1
    const val BIT_R1 = 1 shl 9          // 9: R1
    const val BIT_OPTIONS = 1 shl 10    // 10: Options / Start
    const val BIT_SHARE = 1 shl 11      // 11: Share / Select
    const val BIT_PS_HOME = 1 shl 12    // 12: PS Home / Guide
    const val BIT_L2 = 1 shl 13         // 13: L2 digital
    const val BIT_R2 = 1 shl 14         // 14: R2 digital
    const val BIT_L3 = 1 shl 15         // 15: L3 stick click
    const val BIT_R3 = 1 shl 16         // 16: R3 stick click

    const val HELLO_PACKET_JSON = """{"type":"HELLO","client":"S!pad","device":"S!pad","version":"1.0"}"""

    /**
     * Packs S!pad's pressed buttons (plus optional analog trigger thresholds) into ConsoleS's
     * exact 17-bit DualShock integer bitmask (bits 0..16).
     */
    fun packDualShockBitmask(
        buttons: Set<GamepadButton>,
        leftTrigger: Float = 0f,
        rightTrigger: Float = 0f
    ): Int {
        var mask = 0
        if (GamepadButton.A in buttons) mask = mask or BIT_CROSS
        if (GamepadButton.B in buttons) mask = mask or BIT_CIRCLE
        if (GamepadButton.X in buttons) mask = mask or BIT_SQUARE
        if (GamepadButton.Y in buttons) mask = mask or BIT_TRIANGLE
        if (GamepadButton.DPAD_UP in buttons) mask = mask or BIT_DPAD_UP
        if (GamepadButton.DPAD_DOWN in buttons) mask = mask or BIT_DPAD_DOWN
        if (GamepadButton.DPAD_LEFT in buttons) mask = mask or BIT_DPAD_LEFT
        if (GamepadButton.DPAD_RIGHT in buttons) mask = mask or BIT_DPAD_RIGHT
        if (GamepadButton.L1 in buttons) mask = mask or BIT_L1
        if (GamepadButton.R1 in buttons) mask = mask or BIT_R1
        if (GamepadButton.START in buttons) mask = mask or BIT_OPTIONS
        if (GamepadButton.SELECT in buttons) mask = mask or BIT_SHARE
        if (GamepadButton.GUIDE in buttons) mask = mask or BIT_PS_HOME
        if (GamepadButton.L2 in buttons || leftTrigger > 0.25f) mask = mask or BIT_L2
        if (GamepadButton.R2 in buttons || rightTrigger > 0.25f) mask = mask or BIT_R2
        if (GamepadButton.L3 in buttons) mask = mask or BIT_L3
        if (GamepadButton.R3 in buttons) mask = mask or BIT_R3
        return mask and 0x1FFFF
    }

    /**
     * Formats ConsoleS UDP INPUT JSON payload:
     * - Contains "device", "buttons" (17-bit bitmask), "lx", "ly", "rx", "ry" (-1.0..1.0, NEGATIVE Y = UP),
     *   and "l2", "r2" (0.0..1.0).
     * - Note: S!pad's internal SpadInputState stores +Y as UP (for Xbox/PC ViGEmBus), so we negate Y
     *   here to match ConsoleS's convention (negative Y = UP).
     */
    fun buildInputJson(state: SpadInputState, deviceName: String = DEVICE_NAME): String {
        val l2 = cleanFloat(state.leftTrigger.coerceIn(0f, 1f))
        val r2 = cleanFloat(state.rightTrigger.coerceIn(0f, 1f))
        val bitmask = packDualShockBitmask(state.pressedButtons, l2, r2)
        val lx = cleanFloat(state.leftStick.x.coerceIn(-1f, 1f))
        val ly = cleanFloat((-state.leftStick.y).coerceIn(-1f, 1f))
        val rx = cleanFloat(state.rightStick.x.coerceIn(-1f, 1f))
        val ry = cleanFloat((-state.rightStick.y).coerceIn(-1f, 1f))
        val safeDevice = deviceName.replace("\"", "").replace("\\", "").ifBlank { DEVICE_NAME }

        return String.format(
            Locale.US,
            """{"type":"INPUT","source":"SPAD","device":"%s","buttons":%d,"lx":%.4f,"ly":%.4f,"rx":%.4f,"ry":%.4f,"l2":%.4f,"r2":%.4f}""",
            safeDevice, bitmask, lx, ly, rx, ry, l2, r2
        )
    }

    private fun cleanFloat(v: Float): Float = if (abs(v) < 0.0001f) 0f else v

    /**
     * Parses a UDP discovery JSON response from ConsoleS after broadcasting "DISCOVER_CONSOLES" on port 9090.
     * Expected JSON includes `ip` and `udpPort` (with optional `wsPort`, `host`/`name`).
     */
    fun parseDiscoveryResponse(rawJson: String, fallbackSenderIp: String? = null): ConsoleSHost? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{")) return null
        return try {
            val json = JSONObject(trimmed)
            val ip = json.optString("ip", "")
                .ifBlank { json.optString("ipAddress", "") }
                .ifBlank { fallbackSenderIp.orEmpty() }
                .trim()
            if (!isValidHostAddress(ip)) return null

            val udpPort = when {
                json.has("udpPort") -> json.optInt("udpPort", DEFAULT_UDP_PORT)
                json.has("udp") -> json.optInt("udp", DEFAULT_UDP_PORT)
                json.has("port") -> json.optInt("port", DEFAULT_UDP_PORT)
                else -> DEFAULT_UDP_PORT
            }.takeIf { it in 1..65535 } ?: DEFAULT_UDP_PORT

            val wsPort = when {
                json.has("wsPort") -> json.optInt("wsPort", DEFAULT_WS_PORT)
                json.has("ws") -> json.optInt("ws", DEFAULT_WS_PORT)
                else -> DEFAULT_WS_PORT
            }.takeIf { it in 1..65535 } ?: DEFAULT_WS_PORT

            val hostName = json.optString("host", "")
                .ifBlank { json.optString("name", "") }
                .ifBlank { json.optString("device", "") }
                .trim()
                .ifEmpty { "ConsoleS ($ip)" }

            ConsoleSHost(
                name = hostName,
                ipAddress = ip,
                udpPort = udpPort,
                wsPort = wsPort,
                isAutoDiscovered = true
            )
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Parses ConsoleS QR pairing URIs and manual targets:
     * 1. `consoles://<ip>:8765?udp=9090&host=ConsoleS`
     * 2. `consoles://pair?ip=<IP>&udp=9090&ws=8765&name=<NAME>`
     * 3. Plain manual target: `192.168.1.50:9090` or `192.168.1.50`
     */
    fun parsePairingInput(rawInput: String): ConsoleSHost? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null

        // 1. URI forms:
        //    - consoles://<ip>:8765?udp=9090&host=ConsoleS
        //    - consoles://pair?ip=<IP>&udp=9090&ws=8765&name=<NAME>
        if (trimmed.startsWith("consoles://", ignoreCase = true)) {
            return try {
                val uri = URI(trimmed)
                val queryParams = parseQueryParams(uri.rawQuery.orEmpty())
                val uriHost = uri.host?.takeIf { !it.equals("pair", ignoreCase = true) }.orEmpty()
                val ip = queryParams["ip"]?.trim().orEmpty().ifEmpty { uriHost }
                if (!isValidHostAddress(ip)) return null

                val udpPort = (queryParams["udp"] ?: queryParams["udpport"])
                    ?.toIntOrNull()?.takeIf { it in 1..65535 } ?: DEFAULT_UDP_PORT
                val wsPort = (queryParams["ws"] ?: queryParams["wsport"])
                    ?.toIntOrNull()?.takeIf { it in 1..65535 }
                    ?: uri.port.takeIf { it in 1..65535 }
                    ?: DEFAULT_WS_PORT
                val name = (queryParams["host"] ?: queryParams["name"])
                    ?.trim().orEmpty().ifEmpty { "ConsoleS ($ip)" }

                ConsoleSHost(
                    name = name,
                    ipAddress = ip,
                    udpPort = udpPort,
                    wsPort = wsPort,
                    isAutoDiscovered = false
                )
            } catch (_: Exception) {
                null
            }
        }

        // 2. Manual IP:PORT or plain IP
        val clean = trimmed.removePrefix("http://").removePrefix("https://").removePrefix("ws://").substringBefore("/")
        val colonIdx = clean.lastIndexOf(':')
        val hostPart: String
        val udpPort: Int
        if (colonIdx > 0 && clean.count { it == ':' } == 1) {
            hostPart = clean.substring(0, colonIdx).trim()
            val parsedPort = clean.substring(colonIdx + 1).trim().toIntOrNull() ?: return null
            if (parsedPort !in 1..65535) return null
            udpPort = parsedPort
        } else {
            hostPart = clean.trim()
            udpPort = DEFAULT_UDP_PORT
        }

        if (!isValidHostAddress(hostPart)) return null

        return ConsoleSHost(
            name = "ConsoleS ($hostPart)",
            ipAddress = hostPart,
            udpPort = udpPort,
            wsPort = DEFAULT_WS_PORT,
            isAutoDiscovered = false
        )
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val key = URLDecoder.decode(pair.substring(0, eq), "UTF-8").lowercase(Locale.US)
                val value = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                map[key] = value
            }
        }
        return map
    }

    private fun isValidHostAddress(host: String): Boolean {
        if (host.isBlank() || host.contains(' ') || host.length > 253) return false
        val ipv4Parts = host.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { part ->
                part.isNotEmpty() && part.all { it.isDigit() } && (part.toIntOrNull() in 0..255)
            }
        ) {
            return true
        }
        return host.matches(Regex("^[A-Za-z0-9][A-Za-z0-9.-]*[A-Za-z0-9]$"))
    }
}

/**
 * Manages ConsoleS Wi-Fi Auto-Discovery (UDP broadcast "DISCOVER_CONSOLES" on port 9090 + NSD _consoles._tcp.),
 * QR/Manual Pairing, HELLO handshake, immediate press/release dispatch, and steady 25–60Hz UDP streaming.
 */
class ConsoleSConnector(
    context: Context,
    private val onHostConnected: ((ConsoleSHost) -> Unit)? = null
) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? = try {
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    } catch (_: Exception) {
        null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdExecutor = Executors.newSingleThreadExecutor()
    private val legacyResolveMutex = Mutex()

    private val _discoveredHost = MutableStateFlow<ConsoleSHost?>(null)
    val discoveredHost: StateFlow<ConsoleSHost?> = _discoveredHost.asStateFlow()

    private val _discoveredHosts = MutableStateFlow<List<ConsoleSHost>>(emptyList())
    val discoveredHosts: StateFlow<List<ConsoleSHost>> = _discoveredHosts.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _connectionState = MutableStateFlow<ConsoleSConnectionState>(ConsoleSConnectionState.Disconnected)
    val connectionState: StateFlow<ConsoleSConnectionState> = _connectionState.asStateFlow()

    private val _packetsPerSecond = MutableStateFlow(0)
    val packetsPerSecond: StateFlow<Int> = _packetsPerSecond.asStateFlow()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val activeServiceCallbacks = CopyOnWriteArrayList<Any>()

    private var udpDiscoveryJob: Job? = null
    private var udpDiscoverySocket: DatagramSocket? = null

    private var udpSocket: DatagramSocket? = null
    private var targetInetAddress: InetAddress? = null
    private var targetUdpPort: Int = ConsoleSProtocol.DEFAULT_UDP_PORT
    private var streamJob: Job? = null

    private val latestInputState = AtomicReference(SpadInputState.IDLE)
    private val lastSentBitmask = AtomicInteger(-1)
    private val lastSentState = AtomicReference<SpadInputState?>(null)
    private val packetsSentInWindow = AtomicInteger(0)
    private val lastPpsTimestampMs = AtomicLong(System.currentTimeMillis())

    companion object {
        private const val TAG = "ConsoleSConnector"

        fun parsePairingInput(rawInput: String): ConsoleSHost? =
            ConsoleSProtocol.parsePairingInput(rawInput)
    }

    /**
     * Starts dual auto-discovery on local Wi-Fi:
     * 1. UDP Broadcast `"DISCOVER_CONSOLES"` on port 9090 (reading JSON response with `ip` & `udpPort`)
     * 2. NSD `_consoles._tcp.` service discovery
     */
    fun startDiscovery() {
        if (_isScanning.value && (udpDiscoveryJob?.isActive == true || discoveryListener != null)) return

        stopDiscovery()
        _isScanning.value = true
        acquireMulticastLock()

        // 1. Start UDP broadcast discovery ("DISCOVER_CONSOLES" -> port 9090)
        startUdpBroadcastDiscovery()

        // 2. Start NSD discovery (_consoles._tcp.) in parallel if available
        val manager = nsdManager ?: return

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _isScanning.value = true
                Log.d(TAG, "ConsoleS NSD discovery started for $regType")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                val type = serviceInfo.serviceType ?: return
                if (!type.contains("_consoles", ignoreCase = true)) return
                Log.d(TAG, "ConsoleS NSD service found: ${serviceInfo.serviceName}")
                resolveDiscoveredService(manager, serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                Log.d(TAG, "ConsoleS NSD service lost: ${serviceInfo.serviceName}")
                val remaining = _discoveredHosts.value.filterNot {
                    it.isAutoDiscovered && it.name.equals(serviceInfo.serviceName, ignoreCase = true)
                }
                _discoveredHosts.value = remaining
                if (_discoveredHost.value?.name.equals(serviceInfo.serviceName, ignoreCase = true)) {
                    _discoveredHost.value = remaining.firstOrNull()
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                if (udpDiscoveryJob?.isActive != true) {
                    _isScanning.value = false
                }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "NSD startDiscovery failed: code=$errorCode")
                safeStopNsd(manager, this)
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }

        discoveryListener = listener
        try {
            manager.discoverServices(ConsoleSProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start NSD discovery", e)
            discoveryListener = null
        }
    }

    private fun startUdpBroadcastDiscovery() {
        udpDiscoveryJob?.cancel()
        udpDiscoveryJob = scope.launch {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply {
                    broadcast = true
                    reuseAddress = true
                    soTimeout = 350
                }
                udpDiscoverySocket = socket

                val discoverBytes = ConsoleSProtocol.DISCOVER_PAYLOAD.toByteArray(StandardCharsets.UTF_8)
                val recvBuf = ByteArray(1024)
                var lastBroadcastMs = 0L

                while (isActive && _isScanning.value) {
                    val now = System.currentTimeMillis()
                    if (now - lastBroadcastMs >= 1500L) {
                        lastBroadcastMs = now
                        val targets = resolveBroadcastAddresses()
                        for (addr in targets) {
                            try {
                                val probe = DatagramPacket(
                                    discoverBytes,
                                    discoverBytes.size,
                                    addr,
                                    ConsoleSProtocol.DEFAULT_UDP_PORT
                                )
                                socket.send(probe)
                            } catch (e: Exception) {
                                Log.d(TAG, "Broadcast send to ${addr.hostAddress} skipped: ${e.message}")
                            }
                        }
                    }

                    // Listen for JSON discovery replies
                    try {
                        val reply = DatagramPacket(recvBuf, recvBuf.size)
                        socket.receive(reply)
                        val senderIp = reply.address?.hostAddress
                        val payload = String(reply.data, reply.offset, reply.length, StandardCharsets.UTF_8).trim()
                        if (payload != ConsoleSProtocol.DISCOVER_PAYLOAD) {
                            val host = ConsoleSProtocol.parseDiscoveryResponse(payload, senderIp)
                            if (host != null) {
                                upsertDiscoveredHost(host)
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // Normal receive timeout, loop to re-broadcast if needed
                    } catch (e: Exception) {
                        if (isActive) {
                            Log.d(TAG, "UDP discovery receive error: ${e.message}")
                            delay(250)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "UDP broadcast discovery stopped: ${e.message}")
            } finally {
                try {
                    socket?.close()
                } catch (_: Exception) {}
                if (udpDiscoverySocket === socket) {
                    udpDiscoverySocket = null
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveBroadcastAddresses(): List<InetAddress> {
        val result = linkedSetOf<InetAddress>()
        try {
            result.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) {}

        try {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val dhcp = wifi?.dhcpInfo
            if (dhcp != null && dhcp.ipAddress != 0 && dhcp.netmask != 0) {
                val broadcast = (dhcp.ipAddress and dhcp.netmask) or dhcp.netmask.inv()
                val quads = ByteArray(4)
                for (k in 0..3) {
                    quads[k] = ((broadcast shr (k * 8)) and 0xFF).toByte()
                }
                result.add(InetAddress.getByAddress(quads))
            }
        } catch (_: Exception) {}

        return result.toList()
    }

    fun stopDiscovery() {
        _isScanning.value = false

        udpDiscoveryJob?.cancel()
        udpDiscoveryJob = null
        try {
            udpDiscoverySocket?.close()
        } catch (_: Exception) {}
        udpDiscoverySocket = null

        val manager = nsdManager
        val listener = discoveryListener
        discoveryListener = null

        if (manager != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                for (cb in activeServiceCallbacks) {
                    try {
                        @Suppress("UNCHECKED_CAST")
                        manager.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback)
                    } catch (_: Exception) {}
                }
                activeServiceCallbacks.clear()
            }
            if (listener != null) {
                safeStopNsd(manager, listener)
            }
        }
        releaseMulticastLock()
    }

    private fun resolveDiscoveredService(manager: NsdManager, serviceInfo: NsdServiceInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    Log.w(TAG, "ServiceInfoCallback registration failed: $errorCode")
                }

                override fun onServiceUpdated(resolved: NsdServiceInfo) {
                    val hostAddr = resolved.hostAddresses
                        .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
                        ?: resolved.hostAddresses.firstOrNull { !it.isLoopbackAddress }
                        ?: return
                    val ip = hostAddr.hostAddress ?: return
                    publishResolvedNsdHost(resolved, ip)
                }

                override fun onServiceLost() {}

                override fun onServiceInfoCallbackUnregistered() {}
            }
            activeServiceCallbacks.add(callback)
            try {
                manager.registerServiceInfoCallback(serviceInfo, nsdExecutor, callback)
            } catch (e: Exception) {
                Log.w(TAG, "registerServiceInfoCallback failed", e)
                activeServiceCallbacks.remove(callback)
            }
        } else {
            scope.launch {
                legacyResolveMutex.withLock {
                    try {
                        @Suppress("DEPRECATION")
                        manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                                Log.w(TAG, "Legacy resolveService failed: code=$errorCode")
                            }

                            override fun onServiceResolved(resolved: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val ip = resolved.host?.hostAddress ?: return
                                publishResolvedNsdHost(resolved, ip)
                            }
                        })
                        delay(250)
                    } catch (e: Exception) {
                        Log.w(TAG, "Legacy resolveService exception", e)
                    }
                }
            }
        }
    }

    private fun publishResolvedNsdHost(resolved: NsdServiceInfo, ip: String) {
        val attrs = try {
            resolved.attributes ?: emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
        val txtUdp = attrs["udp"]?.let { String(it, StandardCharsets.UTF_8).toIntOrNull() }
            ?: attrs["udpPort"]?.let { String(it, StandardCharsets.UTF_8).toIntOrNull() }
        val txtWs = attrs["ws"]?.let { String(it, StandardCharsets.UTF_8).toIntOrNull() }
            ?: attrs["wsPort"]?.let { String(it, StandardCharsets.UTF_8).toIntOrNull() }
        val txtName = attrs["name"]?.let { String(it, StandardCharsets.UTF_8).trim() }

        val advertisedPort = resolved.port
        val udpPort = txtUdp?.takeIf { it in 1..65535 } ?: ConsoleSProtocol.DEFAULT_UDP_PORT
        val wsPort = txtWs?.takeIf { it in 1..65535 }
            ?: if (advertisedPort in 1..65535 && advertisedPort != udpPort) advertisedPort else ConsoleSProtocol.DEFAULT_WS_PORT

        val hostName = txtName?.takeIf { it.isNotBlank() }
            ?: resolved.serviceName?.takeIf { it.isNotBlank() }
            ?: "ConsoleS ($ip)"

        upsertDiscoveredHost(
            ConsoleSHost(
                name = hostName,
                ipAddress = ip,
                udpPort = udpPort,
                wsPort = wsPort,
                isAutoDiscovered = true
            )
        )
    }

    private fun upsertDiscoveredHost(host: ConsoleSHost) {
        val current = _discoveredHosts.value.filterNot { it.ipAddress == host.ipAddress }.toMutableList()
        current.add(0, host)
        _discoveredHosts.value = current
        _discoveredHost.value = host
        Log.i(TAG, "Discovered ConsoleS host: ${host.name} @ ${host.ipAddress} (UDP ${host.udpPort}, WS ${host.wsPort})")
    }

    /**
     * Parses a QR code (`consoles://<ip>:8765?udp=9090&host=ConsoleS` or `consoles://pair?...`)
     * or manual `IP[:PORT]` string and connects immediately.
     */
    fun connectFromQrOrIp(rawInput: String): ConsoleSHost? = connectFromPairingString(rawInput)

    /**
     * Parses a QR code or manual `IP[:PORT]` string and connects immediately.
     */
    fun connectFromPairingString(rawInput: String): ConsoleSHost? {
        val host = ConsoleSProtocol.parsePairingInput(rawInput)
        if (host == null) {
            _connectionState.value = ConsoleSConnectionState.Error("Invalid ConsoleS QR or IP address")
            return null
        }
        connect(host)
        return host
    }

    /**
     * Connects to a ConsoleS host, sends the initial UDP HELLO handshake packet to port 9090,
     * and starts the steady 25–60Hz UDP controller stream & heartbeat loop.
     */
    fun connect(host: ConsoleSHost) {
        disconnect(keepError = false)
        _connectionState.value = ConsoleSConnectionState.Connecting(host)

        scope.launch {
            try {
                val resolvedAddress = InetAddress.getByName(host.ipAddress)
                val socket = DatagramSocket().apply {
                    reuseAddress = true
                    trafficClass = 0x10 // IPTOS_LOWDELAY
                }

                targetInetAddress = resolvedAddress
                targetUdpPort = host.udpPort
                udpSocket = socket

                // Send initial HELLO handshake packet (sent twice 60ms apart for UDP reliability)
                val helloBytes = ConsoleSProtocol.HELLO_PACKET_JSON.toByteArray(StandardCharsets.UTF_8)
                sendRawDatagram(socket, resolvedAddress, host.udpPort, helloBytes)
                delay(60)
                sendRawDatagram(socket, resolvedAddress, host.udpPort, helloBytes)

                // Track in discovered hosts list if not already present
                if (_discoveredHosts.value.none { it.ipAddress == host.ipAddress }) {
                    _discoveredHosts.value = _discoveredHosts.value + host
                }

                lastSentBitmask.set(-1)
                lastSentState.set(null)
                packetsSentInWindow.set(0)
                lastPpsTimestampMs.set(System.currentTimeMillis())

                _connectionState.value = ConsoleSConnectionState.Connected(host)
                onHostConnected?.invoke(host)
                start60HzStreamLoop()
                Log.i(TAG, "Connected to ConsoleS ${host.name} at ${host.ipAddress}:${host.udpPort}")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to connect to ConsoleS ${host.ipAddress}", e)
                _connectionState.value = ConsoleSConnectionState.Error(
                    "Could not reach ConsoleS at ${host.ipAddress}:${host.udpPort}"
                )
            }
        }
    }

    /**
     * Updates the latest controller input state.
     * Every button press/release and joystick release dispatches immediately over UDP,
     * while the background loop maintains a steady 25–60Hz stream/heartbeat.
     */
    fun updateInputState(state: SpadInputState) {
        latestInputState.set(state)
        if (_connectionState.value !is ConsoleSConnectionState.Connected) return

        val newMask = ConsoleSProtocol.packDualShockBitmask(
            state.pressedButtons,
            state.leftTrigger,
            state.rightTrigger
        )
        val prevMask = lastSentBitmask.get()
        val prevState = lastSentState.get()
        val stickJustReleased = prevState != null &&
            (prevState.leftStick.x != 0f || prevState.leftStick.y != 0f ||
                prevState.rightStick.x != 0f || prevState.rightStick.y != 0f) &&
            state.leftStick.x == 0f && state.leftStick.y == 0f &&
            state.rightStick.x == 0f && state.rightStick.y == 0f

        if (newMask != prevMask || stickJustReleased) {
            lastSentBitmask.set(newMask)
            lastSentState.set(state)
            scope.launch {
                dispatchStatePacket(state)
            }
        }
    }

    private fun start60HzStreamLoop() {
        streamJob?.cancel()
        streamJob = scope.launch {
            var lastHeartbeatMs = 0L
            while (isActive && _connectionState.value is ConsoleSConnectionState.Connected) {
                val now = System.currentTimeMillis()
                val state = latestInputState.get()
                val prev = lastSentState.get()
                val hasActiveInput = state.hasAnyInput
                val stateChanged = prev == null ||
                    prev.pressedButtons != state.pressedButtons ||
                    abs(prev.leftStick.x - state.leftStick.x) > 0.002f ||
                    abs(prev.leftStick.y - state.leftStick.y) > 0.002f ||
                    abs(prev.rightStick.x - state.rightStick.x) > 0.002f ||
                    abs(prev.rightStick.y - state.rightStick.y) > 0.002f ||
                    abs(prev.leftTrigger - state.leftTrigger) > 0.004f ||
                    abs(prev.rightTrigger - state.rightTrigger) > 0.004f
                val heartbeatDue = (now - lastHeartbeatMs) >= ConsoleSProtocol.IDLE_HEARTBEAT_INTERVAL_MS

                if (hasActiveInput || stateChanged || heartbeatDue) {
                    val mask = ConsoleSProtocol.packDualShockBitmask(
                        state.pressedButtons,
                        state.leftTrigger,
                        state.rightTrigger
                    )
                    lastSentBitmask.set(mask)
                    lastSentState.set(state)
                    dispatchStatePacket(state)
                    lastHeartbeatMs = now
                }

                // Update 1-second PPS telemetry window
                val elapsed = now - lastPpsTimestampMs.get()
                if (elapsed >= 1000L) {
                    val count = packetsSentInWindow.getAndSet(0)
                    _packetsPerSecond.value = ((count * 1000L) / elapsed.coerceAtLeast(1L)).toInt()
                    lastPpsTimestampMs.set(now)
                }

                delay(ConsoleSProtocol.ACTIVE_STREAM_INTERVAL_MS)
            }
        }
    }

    private fun dispatchStatePacket(state: SpadInputState) {
        val socket = udpSocket ?: return
        val addr = targetInetAddress ?: return
        val payload = ConsoleSProtocol.buildInputJson(state).toByteArray(StandardCharsets.UTF_8)
        if (sendRawDatagram(socket, addr, targetUdpPort, payload)) {
            packetsSentInWindow.incrementAndGet()
        }
    }

    private fun sendRawDatagram(
        socket: DatagramSocket,
        address: InetAddress,
        port: Int,
        bytes: ByteArray
    ): Boolean {
        return try {
            if (!socket.isClosed) {
                val packet = DatagramPacket(bytes, bytes.size, address, port)
                socket.send(packet)
                true
            } else {
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "UDP send failed: ${e.message}")
            false
        }
    }

    fun disconnect(keepError: Boolean = false) {
        streamJob?.cancel()
        streamJob = null

        // Send a final neutral packet so ConsoleS releases any held buttons cleanly
        val sock = udpSocket
        val addr = targetInetAddress
        val port = targetUdpPort
        if (sock != null && addr != null && !sock.isClosed && _connectionState.value is ConsoleSConnectionState.Connected) {
            scope.launch {
                val neutral = ConsoleSProtocol.buildInputJson(SpadInputState.IDLE).toByteArray(StandardCharsets.UTF_8)
                sendRawDatagram(sock, addr, port, neutral)
                try {
                    sock.close()
                } catch (_: Exception) {}
            }
        } else {
            try {
                sock?.close()
            } catch (_: Exception) {}
        }

        udpSocket = null
        targetInetAddress = null
        _packetsPerSecond.value = 0
        if (!keepError) {
            _connectionState.value = ConsoleSConnectionState.Disconnected
        }
    }

    fun close() {
        stopDiscovery()
        disconnect()
        scope.cancel()
        try {
            nsdExecutor.shutdownNow()
        } catch (_: Exception) {}
    }

    private fun safeStopNsd(manager: NsdManager, listener: NsdManager.DiscoveryListener) {
        try {
            manager.stopServiceDiscovery(listener)
        } catch (_: Exception) {}
    }

    private fun acquireMulticastLock() {
        try {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wifi != null && (multicastLock == null || multicastLock?.isHeld == false)) {
                multicastLock = wifi.createMulticastLock("spad_consoles_nsd").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (_: Exception) {}
    }

    private fun releaseMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        } catch (_: Exception) {}
        multicastLock = null
    }
}
