package com.example.ui.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.DiscoveredPc
import com.example.core.model.PacketConstants
import com.example.core.model.PcConnectionState
import com.example.data.network.pc.PcDiscoveryService
import com.example.ui.gamepad.GamepadViewModel
import kotlinx.coroutines.launch

@Composable
fun PcConnectTab(
    viewModel: GamepadViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val discoveryService = remember { PcDiscoveryService(context) }

    val discoveredPcs by discoveryService.discoveredPcs.collectAsState()
    val isScanning by discoveryService.isScanning.collectAsState()
    val pcState by viewModel.pcConnectionState.collectAsState()
    val pcLatencyMs by viewModel.pcLatencyMs.collectAsState()
    val pcPps by viewModel.pcPacketsPerSecond.collectAsState()
    val prefs by viewModel.preferencesFlow.collectAsState()

    var manualIp by remember(prefs.pcReceiverIp) { mutableStateOf(prefs.pcReceiverIp) }
    var manualPort by remember(prefs.pcReceiverPort) { mutableStateOf(prefs.pcReceiverPort.toString()) }

    LaunchedEffect(prefs.pcReceiverIp, prefs.pcReceiverPort, prefs.pcReceiverName) {
        if (prefs.pcReceiverIp.isNotBlank()) {
            discoveryService.seedSavedPc(prefs.pcReceiverIp, prefs.pcReceiverPort, prefs.pcReceiverName)
        }
        discoveryService.startDiscovery(savedIp = prefs.pcReceiverIp)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Live PC Connection Status Card
        val statusBorderColor = when (pcState) {
            is PcConnectionState.Connected -> Color(0xFF00F0FF)
            is PcConnectionState.Connecting -> Color(0xFFFFD600)
            is PcConnectionState.Error -> Color(0xFFFF0055)
            else -> Color(0xFF1E293B)
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF131D2E),
            border = BorderStroke(1.dp, statusBorderColor),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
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
                                    when (pcState) {
                                        is PcConnectionState.Connected -> Color(0xFF00FF66)
                                        is PcConnectionState.Connecting -> Color(0xFFFFD600)
                                        is PcConnectionState.Error -> Color(0xFFFF0055)
                                        else -> Color(0xFF475569)
                                    }
                                )
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "PC WI-FI GAMEPAD STATUS",
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                            when (val st = pcState) {
                                is PcConnectionState.Connected -> {
                                    Text(
                                        text = "${st.pcName} (${st.ipAddress})",
                                        color = Color(0xFF00FF66),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        text = "${st.driverMode}  •  ${pcLatencyMs}ms ping  •  ${pcPps}Hz",
                                        color = Color(0xFF00F0FF),
                                        fontSize = 11.sp
                                    )
                                }
                                is PcConnectionState.Connecting -> {
                                    Text(
                                        text = "Handshaking with ${st.pcName}...",
                                        color = Color(0xFFFFD600),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                                is PcConnectionState.Error -> {
                                    Text(
                                        text = st.message,
                                        color = Color(0xFFFF6B81),
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp
                                    )
                                }
                                else -> {
                                    Text(
                                        text = "Not connected — tap a discovered PC below",
                                        color = Color(0xFFCBD5E1),
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }

                    if (pcState is PcConnectionState.Connected) {
                        Button(
                            onClick = { viewModel.disconnectPc() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFE11D48),
                                contentColor = Color.White
                            ),
                            modifier = Modifier.testTag("btn_pc_disconnect")
                        ) {
                            Text("Disconnect", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    } else if (pcState is PcConnectionState.Connecting) {
                        CircularProgressIndicator(
                            color = Color(0xFFFFD600),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // 2. Auto-Discovered Computers Section
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Wifi,
                    contentDescription = null,
                    tint = Color(0xFF00F0FF),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "COMPUTERS FOUND ON YOUR WI-FI",
                    color = Color(0xFF00F0FF),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            OutlinedButton(
                onClick = { scope.launch { discoveryService.startDiscovery(savedIp = prefs.pcReceiverIp) } },
                enabled = !isScanning,
                border = BorderStroke(1.dp, Color(0xFF00F0FF).copy(alpha = 0.6f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF00F0FF)),
                modifier = Modifier
                    .height(32.dp)
                    .testTag("btn_scan_pcs")
            ) {
                if (isScanning) {
                    CircularProgressIndicator(
                        color = Color(0xFF00F0FF),
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Scanning...", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "Scan PCs", modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Scan Wi-Fi", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (discoveredPcs.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xFF0B1322),
                border = BorderStroke(1.dp, Color(0xFF1E293B)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Computer,
                        contentDescription = null,
                        tint = Color(0xFF475569),
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = if (isScanning) {
                            "Searching local Wi-Fi for S!pad PC Receiver..."
                        } else {
                            "No PC detected yet. Start S!pad PC Receiver on your computer, then tap Scan Wi-Fi or enter its IP below."
                        },
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (pc in discoveredPcs) {
                    val isThisConnected = pcState is PcConnectionState.Connected &&
                        (pcState as PcConnectionState.Connected).ipAddress == pc.ipAddress &&
                        (pcState as PcConnectionState.Connected).port == pc.port

                    DiscoveredPcRow(
                        pc = pc,
                        isConnected = isThisConnected,
                        onConnect = {
                            manualIp = pc.ipAddress
                            manualPort = pc.port.toString()
                            viewModel.connectToPc(pc.ipAddress, pc.port, pc.name)
                        }
                    )
                }
            }
        }

        // 3. Direct Manual IP + Port Connection
        Text(
            text = "DIRECT IP CONNECT (SHOWN IN PC RECEIVER WINDOW)",
            color = Color(0xFF00F0FF),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = manualIp,
                onValueChange = { manualIp = it },
                placeholder = { Text("PC IP e.g. 192.168.1.45", color = Color(0xFF64748B), fontSize = 11.sp) },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                modifier = Modifier
                    .weight(2f)
                    .testTag("input_manual_pc_ip")
            )
            OutlinedTextField(
                value = manualPort,
                onValueChange = { manualPort = it.filter { ch -> ch.isDigit() } },
                placeholder = { Text("5150", color = Color(0xFF64748B), fontSize = 11.sp) },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                modifier = Modifier
                    .weight(0.9f)
                    .testTag("input_manual_pc_port")
            )
            Button(
                onClick = {
                    val cleanIp = manualIp.trim()
                    val portInt = manualPort.toIntOrNull()?.coerceIn(1024, 65535) ?: PacketConstants.DEFAULT_PC_PORT
                    if (cleanIp.isNotBlank()) {
                        discoveryService.addManualPc(cleanIp, portInt)
                        viewModel.connectToPc(cleanIp, portInt, "PC ($cleanIp)")
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF00F0FF),
                    contentColor = Color.Black
                ),
                modifier = Modifier.testTag("btn_connect_manual_pc")
            ) {
                Text("Connect", fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
        }

        // 4. Smart PC Features (Auto-Connect + Live Game Rumble)
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF0E1726),
            border = BorderStroke(1.dp, Color(0xFF1E293B)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Bolt, contentDescription = null, tint = Color(0xFFFFD600), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text("Auto-Connect to Last PC", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            Text("Silently reconnects when you open S!pad", color = Color(0xFF94A3B8), fontSize = 10.sp)
                        }
                    }
                    Switch(
                        checked = prefs.pcAutoConnect,
                        onCheckedChange = { viewModel.setPcAutoConnect(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF00F0FF),
                            checkedTrackColor = Color(0xFF003840)
                        ),
                        modifier = Modifier.testTag("switch_pc_auto_connect")
                    )
                }

                HorizontalDivider(color = Color(0xFF1E293B))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Vibration, contentDescription = null, tint = Color(0xFFBD00FF), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text("PC Game Rumble Vibration", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            Text("Vibrate phone when PC games trigger Xbox rumble", color = Color(0xFF94A3B8), fontSize = 10.sp)
                        }
                    }
                    Switch(
                        checked = prefs.pcRumbleEnabled,
                        onCheckedChange = { viewModel.setPcRumbleEnabled(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFFBD00FF),
                            checkedTrackColor = Color(0xFF38004C)
                        ),
                        modifier = Modifier.testTag("switch_pc_rumble")
                    )
                }
            }
        }

        // 5. Easy 3-Step PC Setup Guide
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF0A121F),
            border = BorderStroke(1.dp, Color(0xFF1E293B)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "HOW TO CONNECT TO YOUR PC IN 3 EASY STEPS:",
                    color = Color(0xFF00F0FF),
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
                Text(
                    text = "1. Connect your phone & PC to the same Wi-Fi (or phone Hotspot).\n" +
                        "2. On your PC, run receiver/Start_Spad_Receiver_Windows.bat (or python receiver/spad_pc_receiver.py).\n" +
                        "3. Tap your PC above (auto-detected!) — Steam, Xbox PC, GTA, Forza & all PC games will see an Xbox 360 controller instantly!",
                    color = Color(0xFFCBD5E1),
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }
        }
    }
}

@Composable
private fun DiscoveredPcRow(
    pc: DiscoveredPc,
    isConnected: Boolean,
    onConnect: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isConnected) Color(0xFF092329) else Color(0xFF131D2E),
        border = BorderStroke(
            width = 1.dp,
            color = if (isConnected) Color(0xFF00F0FF) else Color(0xFF1E293B)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pc_row_${pc.ipAddress}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isConnected) Color(0xFF00F0FF).copy(alpha = 0.2f) else Color(0xFF1E293B)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Computer,
                        contentDescription = null,
                        tint = if (isConnected) Color(0xFF00FF66) else Color(0xFF00F0FF),
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = pc.name,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "${pc.ipAddress}:${pc.port} • ${pc.osName} • ${pc.driverMode}",
                        color = if (pc.isSaved) Color(0xFF94A3B8) else Color(0xFF00F0FF),
                        fontSize = 10.sp
                    )
                }
            }

            Button(
                onClick = onConnect,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isConnected) Color(0xFF107C10) else Color(0xFF00F0FF),
                    contentColor = if (isConnected) Color.White else Color.Black
                ),
                modifier = Modifier.height(34.dp)
            ) {
                Text(
                    text = if (isConnected) "Active" else "Connect",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
