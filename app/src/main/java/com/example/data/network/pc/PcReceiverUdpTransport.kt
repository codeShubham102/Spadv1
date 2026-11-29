package com.example.data.network.pc

import com.example.core.model.PacketConstants
import com.example.core.model.PcConnectionState
import com.example.core.model.SpadInputState
import com.example.core.model.SpadPacketSerializer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Low-latency bidirectional UDP transport for S!pad PC Receiver.
 *
 * Features:
 * - Handshake verification via PING/PONG before marking PC Connected
 * - Live round-trip latency (ms) and packet rate (Hz) telemetry
 * - Automatic 500ms keep-alive heartbeat so the PC receiver never falsely times out
 * - Bidirectional Rumble feedback: receives 6-byte motor packets from PC games and triggers phone haptics
 * - Clean DISCONNECT packet so virtual Xbox 360 / DS4 controller resets to neutral immediately
 */
class PcReceiverUdpTransport(
    private val onRumbleReceived: (leftMotor: Int, rightMotor: Int) -> Unit = { _, _ -> }
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _connectionState = MutableStateFlow<PcConnectionState>(PcConnectionState.Disconnected)
    val connectionState: StateFlow<PcConnectionState> = _connectionState.asStateFlow()

    private val _latencyMs = MutableStateFlow(0L)
    val latencyMs: StateFlow<Long> = _latencyMs.asStateFlow()

    private val _packetsPerSecond = MutableStateFlow(0)
    val packetsPerSecond: StateFlow<Int> = _packetsPerSecond.asStateFlow()

    @Volatile
    private var socket: DatagramSocket? = null
    @Volatile
    private var targetAddress: InetAddress? = null
    @Volatile
    private var targetPort: Int = PacketConstants.DEFAULT_PC_PORT
    @Volatile
    private var lastPongReceivedAtMs: Long = 0L

    private val pingSequence = AtomicLong(1L)
    private val packetCounterThisSec = AtomicInteger(0)

    private var connectJob: Job? = null
    private var listenerJob: Job? = null
    private var heartbeatJob: Job? = null

    /**
     * Connects to a PC running S!pad PC Receiver and verifies the link via PING/PONG handshake.
     *
     * @param silentFail If true (used for background auto-connect), reverts quietly to Disconnected
     *                   instead of showing a red Error banner if the PC is currently offline.
     */
    fun connect(
        host: String,
        port: Int = PacketConstants.DEFAULT_PC_PORT,
        pcName: String = "",
        silentFail: Boolean = false
    ) {
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) {
            if (!silentFail) {
                _connectionState.value = PcConnectionState.Error("Enter your PC's Wi-Fi IP address first.")
            }
            return
        }

        val displayName = pcName.ifBlank { cleanHost }
        connectJob?.cancel()
        connectJob = scope.launch {
            teardownSocketOnly()
            if (!silentFail) {
                _connectionState.value = PcConnectionState.Connecting(displayName, cleanHost)
            }

            try {
                val resolved = InetAddress.getByName(cleanHost)
                val sock = DatagramSocket().apply {
                    soTimeout = 350
                }
                targetAddress = resolved
                targetPort = port
                socket = sock

                // Perform PING/PONG handshake (up to 5 attempts across ~2.0 seconds)
                var pongModeLabel: String? = null
                var initialRtt = 0L
                val rxBuf = ByteArray(64)

                for (attempt in 0 until 5) {
                    if (!isActive) break
                    val sentAt = System.currentTimeMillis()
                    val pingBytes = SpadPacketSerializer.createPingPacket(
                        sequence = pingSequence.getAndIncrement(),
                        timestampMs = sentAt
                    )
                    sock.send(DatagramPacket(pingBytes, pingBytes.size, resolved, port))

                    val waitUntil = System.currentTimeMillis() + 380L
                    while (System.currentTimeMillis() < waitUntil && isActive) {
                        try {
                            val resp = DatagramPacket(rxBuf, rxBuf.size)
                            sock.receive(resp)
                            val pong = SpadPacketSerializer.parsePongPacket(resp.data, resp.length)
                            if (pong != null) {
                                val now = System.currentTimeMillis()
                                initialRtt = (now - sentAt).coerceIn(1L, 999L)
                                pongModeLabel = SpadPacketSerializer.driverModeLabel(pong.driverModeCode)
                                lastPongReceivedAtMs = now
                                break
                            }
                        } catch (_: SocketTimeoutException) {
                            break
                        }
                    }
                    if (pongModeLabel != null) break
                }

                if (pongModeLabel != null) {
                    _latencyMs.value = initialRtt
                    _connectionState.value = PcConnectionState.Connected(
                        pcName = displayName,
                        ipAddress = cleanHost,
                        port = port,
                        driverMode = pongModeLabel
                    )
                    startBackgroundLoops(sock, resolved, port, displayName, cleanHost)
                } else {
                    teardownSocketOnly()
                    _connectionState.value = if (silentFail) {
                        PcConnectionState.Disconnected
                    } else {
                        PcConnectionState.Error(
                            "No reply from $cleanHost:$port. Start S!pad PC Receiver on your computer and ensure both devices are on the same Wi-Fi."
                        )
                    }
                }
            } catch (e: Exception) {
                teardownSocketOnly()
                _connectionState.value = if (silentFail) {
                    PcConnectionState.Disconnected
                } else {
                    PcConnectionState.Error(e.message ?: "Unable to connect to PC at $cleanHost:$port")
                }
            }
        }
    }

    private fun startBackgroundLoops(
        sock: DatagramSocket,
        dest: InetAddress,
        port: Int,
        pcName: String,
        hostIp: String
    ) {
        listenerJob?.cancel()
        heartbeatJob?.cancel()

        // 1. Incoming UDP listener for PONG latency updates & RUMBLE vibration packets from PC games
        listenerJob = scope.launch {
            val rxBuf = ByteArray(64)
            while (isActive && !sock.isClosed) {
                try {
                    val pkt = DatagramPacket(rxBuf, rxBuf.size)
                    sock.receive(pkt)

                    val rumble = SpadPacketSerializer.parseRumblePacket(pkt.data, pkt.length)
                    if (rumble != null) {
                        onRumbleReceived(rumble.leftMotor, rumble.rightMotor)
                        continue
                    }

                    val pong = SpadPacketSerializer.parsePongPacket(pkt.data, pkt.length)
                    if (pong != null) {
                        val now = System.currentTimeMillis()
                        lastPongReceivedAtMs = now
                        val nowLow32 = (now and 0xFFFFFFFFL).toInt()
                        val rtt = (nowLow32 - pong.echoedTimestampLow32).toLong()
                        if (rtt in 0L..999L) {
                            _latencyMs.value = rtt.coerceAtLeast(1L)
                        }
                        val updatedMode = SpadPacketSerializer.driverModeLabel(pong.driverModeCode)
                        val cur = _connectionState.value
                        if (cur is PcConnectionState.Connected && cur.driverMode != updatedMode) {
                            _connectionState.value = cur.copy(driverMode = updatedMode)
                        }
                    }
                } catch (_: SocketTimeoutException) {
                    // Normal periodic timeout to allow cancellation check
                } catch (_: Exception) {
                    if (sock.isClosed) break
                }
            }
        }

        // 2. Heartbeat & telemetry counter loop (keeps PC session alive & tracks live Hz)
        heartbeatJob = scope.launch {
            var tickCount = 0
            while (isActive && !sock.isClosed) {
                delay(500L)
                tickCount++
                if (tickCount % 2 == 0) {
                    _packetsPerSecond.value = packetCounterThisSec.getAndSet(0)
                }

                // Check if PC stopped responding for > 5 seconds
                val elapsedSincePong = System.currentTimeMillis() - lastPongReceivedAtMs
                if (lastPongReceivedAtMs > 0L && elapsedSincePong > 5500L) {
                    _connectionState.value = PcConnectionState.Error("Lost connection to $pcName ($hostIp)")
                    teardownSocketOnly()
                    break
                }

                try {
                    val pingBytes = SpadPacketSerializer.createPingPacket(
                        sequence = pingSequence.getAndIncrement(),
                        timestampMs = System.currentTimeMillis()
                    )
                    sock.send(DatagramPacket(pingBytes, pingBytes.size, dest, port))
                } catch (_: Exception) {}
            }
        }
    }

    /**
     * Legacy convenience helper to update target details without forcing an immediate error state.
     */
    fun configureTarget(host: String, port: Int = PacketConstants.DEFAULT_PC_PORT) {
        targetPort = port
        if (host.isBlank()) return
        scope.launch {
            try {
                targetAddress = InetAddress.getByName(host.trim())
            } catch (_: Exception) {}
        }
    }

    suspend fun sendInput(state: SpadInputState) = withContext(Dispatchers.IO) {
        if (_connectionState.value !is PcConnectionState.Connected) return@withContext
        val dest = targetAddress ?: return@withContext
        val sock = socket ?: return@withContext
        if (sock.isClosed) return@withContext
        try {
            val bytes = SpadPacketSerializer.toBinary(state, PacketConstants.FLAG_INPUT)
            val packet = DatagramPacket(bytes, bytes.size, dest, targetPort)
            sock.send(packet)
            packetCounterThisSec.incrementAndGet()
        } catch (_: Exception) {}
    }

    fun disconnect() {
        connectJob?.cancel()
        scope.launch {
            val dest = targetAddress
            val sock = socket
            if (dest != null && sock != null && !sock.isClosed) {
                try {
                    val discBytes = SpadPacketSerializer.createDisconnectPacket(
                        sequence = pingSequence.getAndIncrement(),
                        timestampMs = System.currentTimeMillis()
                    )
                    sock.send(DatagramPacket(discBytes, discBytes.size, dest, targetPort))
                } catch (_: Exception) {}
            }
            teardownSocketOnly()
            _latencyMs.value = 0L
            _packetsPerSecond.value = 0
            _connectionState.value = PcConnectionState.Disconnected
        }
    }

    fun close() {
        disconnect()
    }

    private fun teardownSocketOnly() {
        listenerJob?.cancel()
        heartbeatJob?.cancel()
        listenerJob = null
        heartbeatJob = null
        try {
            socket?.close()
        } catch (_: Exception) {}
        socket = null
    }
}
