package com.example.ui.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.network.consoles.ConsoleSConnectionState
import com.example.data.network.consoles.ConsoleSConnector
import com.example.data.network.consoles.ConsoleSHost
import com.example.data.network.consoles.ConsoleSProtocol
import com.example.ui.gamepad.GamepadViewModel

private val ConsoleSElectricBlue = Color(0xFF00A3FF)
private val ConsoleSDeepBlue = Color(0xFF081B33)

@Composable
fun ConsoleSConnectTab(
    viewModel: GamepadViewModel,
    onOpenQrScanner: () -> Unit,
    modifier: Modifier = Modifier
) {
    val connectionState by viewModel.consoleSConnectionState.collectAsState()
    val discoveredHost by viewModel.consoleSDiscoveredHost.collectAsState()
    val discoveredHosts by viewModel.consoleSDiscoveredHosts.collectAsState()
    val isScanning by viewModel.consoleSIsScanning.collectAsState()
    val pps by viewModel.consoleSPacketsPerSecond.collectAsState()
    val prefs by viewModel.preferencesFlow.collectAsState()

    var manualInput by remember(prefs.lastConsoleSIp, prefs.lastConsoleSUdpPort) {
        mutableStateOf(
            if (prefs.lastConsoleSIp.isNotBlank()) {
                "${prefs.lastConsoleSIp}:${prefs.lastConsoleSUdpPort}"
            } else {
                ""
            }
        )
    }
    var parseError by remember { mutableStateOf<String?>(null) }

    // Automatically begin _consoles._tcp. zero-config NSD scan when ConsoleS Hub tab opens
    LaunchedEffect(Unit) {
        viewModel.startConsoleSDiscovery()
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Live ConsoleS Hub Status Card
        val statusBorderColor = when (connectionState) {
            is ConsoleSConnectionState.Connected -> ConsoleSElectricBlue
            is ConsoleSConnectionState.Connecting -> Color(0xFFFFD600)
            is ConsoleSConnectionState.Error -> Color(0xFFFF4D6D)
            else -> Color(0xFF1E3A5F)
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF0B182C),
            border = BorderStroke(1.2.dp, statusBorderColor),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(
                                when (connectionState) {
                                    is ConsoleSConnectionState.Connected -> ConsoleSElectricBlue
                                    is ConsoleSConnectionState.Connecting -> Color(0xFFFFD600)
                                    is ConsoleSConnectionState.Error -> Color(0xFFFF4D6D)
                                    else -> Color(0xFF475569)
                                }
                            )
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "CONSOLES HUB WI-FI STATUS",
                            color = Color(0xFF94A3B8),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                        when (val st = connectionState) {
                            is ConsoleSConnectionState.Connected -> {
                                Text(
                                    text = "${st.host.name} (${st.host.ipAddress})",
                                    color = ConsoleSElectricBlue,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                val hzLabel = if (pps > 0) "${pps}Hz active" else "60Hz ready"
                                Text(
                                    text = "UDP ${st.host.udpPort} • WS ${st.host.wsPort} • $hzLabel",
                                    color = Color(0xFF7DD3FC),
                                    fontSize = 11.sp
                                )
                            }
                            is ConsoleSConnectionState.Connecting -> {
                                Text(
                                    text = "Sending HELLO handshake to ${st.host.ipAddress}:${st.host.udpPort}...",
                                    color = Color(0xFFFFD600),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                            is ConsoleSConnectionState.Error -> {
                                Text(
                                    text = st.message,
                                    color = Color(0xFFFF6B81),
                                    fontSize = 11.sp
                                )
                            }
                            else -> {
                                Text(
                                    text = "Ready to pair — scan QR, tap discovered host, or enter IP",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                when (connectionState) {
                    is ConsoleSConnectionState.Connected -> {
                        Button(
                            onClick = { viewModel.disconnectConsoleS() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFE11D48),
                                contentColor = Color.White
                            ),
                            modifier = Modifier.testTag("btn_consoles_disconnect")
                        ) {
                            Text("Disconnect", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    is ConsoleSConnectionState.Connecting -> {
                        CircularProgressIndicator(
                            color = Color(0xFFFFD600),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    else -> {
                        Button(
                            onClick = onOpenQrScanner,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ConsoleSElectricBlue,
                                contentColor = Color.Black
                            ),
                            modifier = Modifier.testTag("btn_consoles_tab_scan_qr")
                        ) {
                            Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Scan ConsoleS QR", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }

        // 2. Electric-Blue Auto-Discovered Banner (when host is found and not yet connected)
        val bannerHost = discoveredHost
        if (bannerHost != null && (connectionState !is ConsoleSConnectionState.Connected ||
                (connectionState as ConsoleSConnectionState.Connected).host.ipAddress != bannerHost.ipAddress)
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color.Transparent,
                border = BorderStroke(1.5.dp, ConsoleSElectricBlue),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color(0xFF0A2E57), Color(0xFF061B38))
                        )
                    )
                    .testTag("consoles_tab_found_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = Icons.Default.CastConnected,
                            contentDescription = null,
                            tint = ConsoleSElectricBlue,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "ConsoleS Found (${bannerHost.ipAddress}) — Tap to Connect",
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 12.sp
                            )
                            Text(
                                text = "${bannerHost.name} • UDP ${bannerHost.udpPort} • WS ${bannerHost.wsPort}",
                                color = Color(0xFF7DD3FC),
                                fontSize = 10.sp
                            )
                        }
                    }
                    Button(
                        onClick = { viewModel.connectToConsoleS(bannerHost) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ConsoleSElectricBlue,
                            contentColor = Color.Black
                        ),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("Connect", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }

        // 3. Auto-Discovered ConsoleS Hosts via NSD (_consoles._tcp.)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Wifi, contentDescription = null, tint = ConsoleSElectricBlue, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "AUTO-DISCOVERED CONSOLES HOSTS (UDP 9090 + NSD)",
                    color = ConsoleSElectricBlue,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onOpenQrScanner,
                    border = BorderStroke(1.dp, ConsoleSElectricBlue.copy(alpha = 0.7f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ConsoleSElectricBlue),
                    modifier = Modifier.height(32.dp)
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Scan QR", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = { viewModel.startConsoleSDiscovery() },
                    border = BorderStroke(1.dp, ConsoleSElectricBlue.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = ConsoleSElectricBlue),
                    modifier = Modifier
                        .height(32.dp)
                        .testTag("btn_consoles_rescan")
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            color = ConsoleSElectricBlue,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text("Scanning...", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "Rescan", modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Rescan", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Build list combining live NSD hosts + saved last ConsoleS host if not already listed
        val savedFallbackHost = remember(prefs.lastConsoleSIp, prefs.lastConsoleSName, prefs.lastConsoleSUdpPort, prefs.lastConsoleSWsPort) {
            if (prefs.lastConsoleSIp.isNotBlank()) {
                ConsoleSHost(
                    name = prefs.lastConsoleSName.ifBlank { "Saved ConsoleS (${prefs.lastConsoleSIp})" },
                    ipAddress = prefs.lastConsoleSIp,
                    udpPort = prefs.lastConsoleSUdpPort,
                    wsPort = prefs.lastConsoleSWsPort,
                    isAutoDiscovered = false
                )
            } else {
                null
            }
        }
        val combinedHosts = remember(discoveredHosts, savedFallbackHost) {
            val list = discoveredHosts.toMutableList()
            if (savedFallbackHost != null && list.none { it.ipAddress == savedFallbackHost.ipAddress }) {
                list.add(savedFallbackHost)
            }
            list
        }

        if (combinedHosts.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ConsoleSDeepBlue.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, Color(0xFF1E3A5F)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.Tv, contentDescription = null, tint = ConsoleSElectricBlue.copy(alpha = 0.6f), modifier = Modifier.size(24.dp))
                    Text(
                        text = if (isScanning) {
                            "Broadcasting DISCOVER_CONSOLES on Wi-Fi UDP 9090..."
                        } else {
                            "No ConsoleS launcher detected yet. Tap Scan ConsoleS QR or enter its IP below."
                        },
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (host in combinedHosts) {
                    val isThisConnected = connectionState is ConsoleSConnectionState.Connected &&
                        (connectionState as ConsoleSConnectionState.Connected).host.ipAddress == host.ipAddress

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isThisConnected) Color(0xFF0A2847) else Color(0xFF0E1B30),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isThisConnected) ConsoleSElectricBlue else Color(0xFF1E3A5F)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("consoles_host_row_${host.ipAddress}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = host.name,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = "${host.ipAddress} • UDP ${host.udpPort} • WS ${host.wsPort}" +
                                        if (host.isAutoDiscovered) " • NSD Auto" else " • Saved",
                                    color = if (host.isAutoDiscovered) ConsoleSElectricBlue else Color(0xFF94A3B8),
                                    fontSize = 10.sp
                                )
                            }
                            Button(
                                onClick = {
                                    manualInput = "${host.ipAddress}:${host.udpPort}"
                                    viewModel.connectToConsoleS(host)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isThisConnected) Color(0xFF107C10) else ConsoleSElectricBlue,
                                    contentColor = if (isThisConnected) Color.White else Color.Black
                                ),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text(
                                    text = if (isThisConnected) "Connected" else "Connect",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Manual IP:PORT or consoles://pair?... Entry
        Text(
            text = "MANUAL IP:PORT OR CONSOLES://PAIR URI",
            color = ConsoleSElectricBlue,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = manualInput,
                onValueChange = {
                    manualInput = it
                    parseError = null
                },
                placeholder = {
                    Text(
                        "192.168.1.40:9090 or consoles://192.168.1.40:8765?udp=9090",
                        color = Color(0xFF64748B),
                        fontSize = 11.sp
                    )
                },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("input_consoles_manual_ip")
            )
            Button(
                onClick = {
                    val parsed = ConsoleSConnector.parsePairingInput(manualInput)
                    if (parsed != null) {
                        parseError = null
                        viewModel.connectToConsoleS(parsed)
                    } else {
                        parseError = "Enter a valid IP:PORT (default ${ConsoleSProtocol.DEFAULT_UDP_PORT}) or consoles://pair URI"
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ConsoleSElectricBlue,
                    contentColor = Color.Black
                ),
                modifier = Modifier.testTag("btn_consoles_manual_connect")
            ) {
                Text("Connect", fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
        }
        if (parseError != null) {
            Text(parseError!!, color = Color(0xFFFF5252), fontSize = 10.sp)
        }

        // 5. Quick Setup Guide
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF071324),
            border = BorderStroke(1.dp, Color(0xFF1E3A5F)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "HOW CONSOLES HUB MODE WORKS:",
                    color = ConsoleSElectricBlue,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
                Text(
                    text = "1. Open ConsoleS on your Android TV or tablet on the same Wi-Fi.\n" +
                        "2. Tap the auto-discovered ConsoleS banner, or tap 'Scan ConsoleS QR' to pair instantly.\n" +
                        "3. S!pad sends a HELLO handshake and streams DualShock buttons + analog sticks at 60Hz over UDP port 9090.",
                    color = Color(0xFFCBD5E1),
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }
        }
    }
}
