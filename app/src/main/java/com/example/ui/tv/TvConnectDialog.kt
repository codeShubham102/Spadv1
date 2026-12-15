package com.example.ui.tv

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tv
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.core.model.DiscoveredTv
import com.example.core.model.PcConnectionState
import com.example.core.model.TvConnectionState
import com.example.data.bluetooth.BluetoothControllerState
import com.example.data.network.consoles.ConsoleSConnectionState
import com.example.data.network.samsung.TvDiscoveryService
import com.example.ui.gamepad.GamepadViewModel
import kotlinx.coroutines.launch

/**
 * Unified Connection Hub supporting:
 * - Tab 0: PC Wi-Fi Gaming (Auto-Discovery + Low-Latency UDP + Rumble)
 * - Tab 1: ConsoleS Hub Mode (Zero-Config NSD + QR/IP Pairing + 60Hz UDP Port 9090)
 * - Tab 2: Bluetooth Gamepad (Samsung TV Xbox App / Gaming Hub / PC Bluetooth)
 * - Tab 3: Samsung Smart TV Wi-Fi Remote
 */
@Composable
fun TvConnectDialog(
    viewModel: GamepadViewModel,
    initialTab: Int = 0,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val discoveryService = remember { TvDiscoveryService(context) }
    val discoveredTvs by discoveryService.discoveredTvs.collectAsState()
    val isScanningTv by discoveryService.isScanning.collectAsState()
    val tvState by viewModel.tvConnectionState.collectAsState()
    val tvLatencyMs by viewModel.latencyMs.collectAsState()
    val pcState by viewModel.pcConnectionState.collectAsState()
    val consoleSState by viewModel.consoleSConnectionState.collectAsState()
    val prefs by viewModel.preferencesFlow.collectAsState()
    val btState by viewModel.bluetoothState.collectAsState()

    var manualIp by remember(prefs.lastTvIp) { mutableStateOf(prefs.lastTvIp) }
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 3)) }
    var showConsoleSQrScanner by remember { mutableStateOf(false) }

    val bluetoothPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_SCAN
            )
        } else {
            arrayOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN
            )
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            results[Manifest.permission.BLUETOOTH_CONNECT] == true &&
                results[Manifest.permission.BLUETOOTH_ADVERTISE] == true
        } else {
            true
        }
        if (granted) {
            viewModel.bluetoothGamepadManager.startBluetoothController()
        }
    }

    val enableBtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.bluetoothGamepadManager.startBluetoothController()
    }

    val requestBluetoothAndStart = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val connectGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            val advertiseGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
            if (!connectGranted || !advertiseGranted) {
                permissionLauncher.launch(bluetoothPermissions)
            } else {
                viewModel.bluetoothGamepadManager.startBluetoothController()
            }
        } else {
            viewModel.bluetoothGamepadManager.startBluetoothController()
        }
    }

    // Trigger discovery / Bluetooth setup when user switches tabs
    LaunchedEffect(selectedTab) {
        if (selectedTab == 1) {
            viewModel.startConsoleSDiscovery()
        }
        if (selectedTab == 2) {
            requestBluetoothAndStart()
        }
        if (selectedTab == 3) {
            if (prefs.lastTvIp.isNotBlank()) {
                discoveryService.seedSavedTv(prefs.lastTvIp, prefs.lastTvName)
            }
            discoveryService.startDiscovery()
        }
    }

    // Auto-launch Bluetooth turn-on prompt if Bluetooth is switched off while on Bluetooth tab
    LaunchedEffect(btState, selectedTab) {
        if (selectedTab == 2 && btState is BluetoothControllerState.BluetoothDisabledOnDevice) {
            try {
                enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            } catch (_: Exception) {}
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .fillMaxHeight(0.92f)
                .border(
                    width = 1.5.dp,
                    color = when (selectedTab) {
                        0 -> Color(0xFF00F0FF)
                        1 -> Color(0xFF00A3FF)
                        2 -> Color(0xFF00FF66)
                        else -> Color(0xFFBD00FF)
                    },
                    shape = RoundedCornerShape(20.dp)
                )
                .testTag("connection_hub_dialog"),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFA090E1A),
            tonalElevation = 16.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = when (selectedTab) {
                                0 -> Icons.Default.Computer
                                1 -> Icons.Default.CastConnected
                                2 -> Icons.Default.SportsEsports
                                else -> Icons.Default.Tv
                            },
                            contentDescription = "Connection Hub",
                            tint = when (selectedTab) {
                                0 -> Color(0xFF00F0FF)
                                1 -> Color(0xFF00A3FF)
                                2 -> Color(0xFF00FF66)
                                else -> Color(0xFFBD00FF)
                            },
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "PC, ConsoleS & TV Hub",
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.sp
                            )
                            Text(
                                text = "Connect to PC Wi-Fi, ConsoleS Launcher (UDP 9090), or Samsung TV (BT / Wi-Fi)",
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(34.dp)
                            .background(Color(0xFF1E293B), CircleShape)
                            .testTag("btn_close_connection_hub")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                }

                Spacer(Modifier.height(10.dp))

                // 4-Tab Switcher: PC Wi-Fi | ConsoleS | BT Gamepad | TV Wi-Fi
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF151F33))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    HubTabButton(
                        label = "PC Wi-Fi",
                        icon = Icons.Default.Computer,
                        isSelected = selectedTab == 0,
                        isConnectedDot = pcState is PcConnectionState.Connected,
                        accentColor = Color(0xFF00F0FF),
                        testTag = "tab_pc_wifi",
                        onClick = { selectedTab = 0 },
                        modifier = Modifier.weight(1f)
                    )
                    HubTabButton(
                        label = "ConsoleS",
                        icon = Icons.Default.CastConnected,
                        isSelected = selectedTab == 1,
                        isConnectedDot = consoleSState is ConsoleSConnectionState.Connected,
                        accentColor = Color(0xFF00A3FF),
                        testTag = "tab_consoles_hub",
                        onClick = { selectedTab = 1 },
                        modifier = Modifier.weight(1f)
                    )
                    HubTabButton(
                        label = "BT Xbox/TV",
                        icon = Icons.Default.Bluetooth,
                        isSelected = selectedTab == 2,
                        isConnectedDot = btState is BluetoothControllerState.Connected,
                        accentColor = Color(0xFF00FF66),
                        testTag = "tab_bt_gamepad",
                        onClick = { selectedTab = 2 },
                        modifier = Modifier.weight(1f)
                    )
                    HubTabButton(
                        label = "TV Remote",
                        icon = Icons.Default.Tv,
                        isSelected = selectedTab == 3,
                        isConnectedDot = tvState is TvConnectionState.Connected,
                        accentColor = Color(0xFFBD00FF),
                        testTag = "tab_tv_wifi",
                        onClick = { selectedTab = 3 },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(10.dp))

                // Scrollable Tab Content Area
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (selectedTab) {
                        0 -> {
                            PcConnectTab(viewModel = viewModel)
                        }

                        1 -> {
                            ConsoleSConnectTab(
                                viewModel = viewModel,
                                onOpenQrScanner = { showConsoleSQrScanner = true }
                            )
                        }

                        2 -> {
                            // TAB 2: BLUETOOTH CONTROLLER MODE (SAMSUNG TV XBOX APP & PC BLUETOOTH)
                            BluetoothGamepadTabContent(
                                viewModel = viewModel,
                                btState = btState,
                                btAutoConnect = prefs.btAutoConnect,
                                onRequestBluetoothAndStart = requestBluetoothAndStart,
                                onLaunchPermission = { permissionLauncher.launch(bluetoothPermissions) },
                                onEnableBluetooth = {
                                    try {
                                        enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                                    } catch (_: Exception) {
                                        try {
                                            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                        } catch (_: Exception) {}
                                    }
                                },
                                onOpenAppSettings = {
                                    try {
                                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                            data = Uri.fromParts("package", context.packageName, null)
                                        }
                                        context.startActivity(intent)
                                    } catch (_: Exception) {}
                                }
                            )
                        }

                        else -> {
                            // TAB 3: WI-FI SMART TV REMOTE
                            SamsungTvWifiTabContent(
                                tvState = tvState,
                                latencyMs = tvLatencyMs,
                                discoveredTvs = discoveredTvs,
                                isScanning = isScanningTv,
                                manualIp = manualIp,
                                onManualIpChange = { manualIp = it },
                                onScanTvs = { scope.launch { discoveryService.startDiscovery() } },
                                onConnectTv = { ip, port ->
                                    discoveryService.addManualTv(ip)
                                    viewModel.connectToTv(ip, port, prefs.tvToken)
                                },
                                onDisconnectTv = { viewModel.disconnectTv() }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showConsoleSQrScanner) {
        ConsoleSQrScannerDialog(
            onHostScanned = { host ->
                showConsoleSQrScanner = false
                viewModel.connectToConsoleS(host)
            },
            onSwitchToManual = {
                showConsoleSQrScanner = false
            },
            onDismiss = {
                showConsoleSQrScanner = false
            }
        )
    }
}

@Composable
private fun HubTabButton(
    label: String,
    icon: ImageVector,
    isSelected: Boolean,
    isConnectedDot: Boolean,
    accentColor: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) accentColor else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 6.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (isSelected) Color.Black else Color(0xFF94A3B8),
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                color = if (isSelected) Color.Black else Color(0xFFCBD5E1),
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                maxLines = 1
            )
            if (isConnectedDot) {
                Spacer(Modifier.width(5.dp))
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isSelected) Color.Black else Color(0xFF00FF66))
                )
            }
        }
    }
}

@Composable
private fun BluetoothGamepadTabContent(
    viewModel: GamepadViewModel,
    btState: BluetoothControllerState,
    btAutoConnect: Boolean,
    onRequestBluetoothAndStart: () -> Unit,
    onLaunchPermission: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onOpenAppSettings: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF131D24),
        border = BorderStroke(1.dp, Color(0xFF107C10)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Bluetooth, contentDescription = null, tint = Color(0xFF00FF66))
                    Spacer(Modifier.width(6.dp))
                    Text("BLUETOOTH GAMEPAD STATUS", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }

                when (btState) {
                    is BluetoothControllerState.Connected -> {
                        Text("CONNECTED", color = Color(0xFF00FF66), fontWeight = FontWeight.Black, fontSize = 11.sp)
                    }
                    is BluetoothControllerState.Connecting -> {
                        Text("CONNECTING...", color = Color(0xFF00F0FF), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    is BluetoothControllerState.ReadyToPair -> {
                        Text("READY TO PAIR", color = Color(0xFFFFD600), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    is BluetoothControllerState.PermissionRequired -> {
                        Text("PERMISSION NEEDED", color = Color(0xFFFF5252), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    is BluetoothControllerState.BluetoothDisabledOnDevice -> {
                        Text("BT TURNED OFF", color = Color(0xFFFFB300), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                    else -> {
                        Text("OFF", color = Color(0xFF94A3B8), fontSize = 11.sp)
                    }
                }
            }

            when (val st = btState) {
                is BluetoothControllerState.Connected -> {
                    Surface(
                        color = Color(0xFF0B2414),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color(0xFF107C10)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(
                                "Connected to ${st.deviceName} as Bluetooth Gamepad!",
                                color = Color(0xFF00FF66),
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "Works with Samsung TV Xbox App, Gaming Hub, and Bluetooth-enabled PCs!",
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
                is BluetoothControllerState.Connecting -> {
                    Surface(
                        color = Color(0xFF0B1E2D),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color(0xFF00F0FF)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(color = Color(0xFF00F0FF), modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(
                                "Connecting to ${st.deviceName}...",
                                color = Color(0xFF00F0FF),
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
                is BluetoothControllerState.ReadyToPair -> {
                    Surface(
                        color = Color(0xFF281F0B),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color(0xFFFFD600)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(8.dp)) {
                            Text(
                                "Broadcasting as \"${st.localName}\"",
                                color = Color(0xFFFFD600),
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "Pair from Samsung TV Bluetooth Device List or Windows Bluetooth Settings, or tap a paired device below!",
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
                is BluetoothControllerState.PermissionRequired -> {
                    Surface(
                        color = Color(0xFF2E1212),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color(0xFFFF5252)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Security, contentDescription = null, tint = Color(0xFFFF5252), modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Bluetooth Permission Required", color = Color(0xFFFF8888), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                            Text(
                                "Android requires Nearby Devices (Bluetooth) permission so Samsung TV or PC can discover this phone as a game controller.",
                                color = Color(0xFFCBD5E1),
                                fontSize = 10.sp,
                                lineHeight = 14.sp
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(
                                    onClick = onLaunchPermission,
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF5252), contentColor = Color.White),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Grant Permission", fontWeight = FontWeight.Bold, fontSize = 10.sp)
                                }
                                OutlinedButton(
                                    onClick = onOpenAppSettings,
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                    border = BorderStroke(1.dp, Color(0xFF64748B))
                                ) {
                                    Text("Settings", fontSize = 10.sp)
                                }
                            }
                        }
                    }
                }
                is BluetoothControllerState.BluetoothDisabledOnDevice -> {
                    Surface(
                        color = Color(0xFF281F0B),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color(0xFFFFB300)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.BluetoothDisabled, contentDescription = null, tint = Color(0xFFFFB300), modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Bluetooth Is Turned Off", color = Color(0xFFFFD54F), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                            Text(
                                "Turn on Bluetooth to broadcast your phone as a hardware gamepad.",
                                color = Color(0xFFCBD5E1),
                                fontSize = 10.sp
                            )
                            Button(
                                onClick = onEnableBluetooth,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFB300), contentColor = Color.Black),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Turn On Bluetooth", fontWeight = FontWeight.Bold, fontSize = 10.sp)
                            }
                        }
                    }
                }
                is BluetoothControllerState.Unsupported -> {
                    Surface(
                        color = Color(0xFF281414),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color(0xFFFF6666)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(st.reason, color = Color(0xFFFF8888), fontSize = 10.sp, modifier = Modifier.padding(8.dp))
                    }
                }
                is BluetoothControllerState.Error -> {
                    Surface(
                        color = Color(0xFF281414),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, Color(0xFFFF0055)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(st.message, color = Color(0xFFFF6688), fontSize = 10.sp, modifier = Modifier.padding(8.dp))
                    }
                }
                else -> {
                    Text(
                        "Broadcasts your phone as an authentic Bluetooth HID Gamepad for Samsung TV Xbox Cloud Gaming and Bluetooth-capable PCs.",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (btState is BluetoothControllerState.Connected || btState is BluetoothControllerState.ReadyToPair || btState is BluetoothControllerState.Connecting) {
                    Button(
                        onClick = { viewModel.bluetoothGamepadManager.stop() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155), contentColor = Color.White),
                        modifier = Modifier.weight(1f).testTag("btn_stop_bluetooth_gamepad")
                    ) {
                        Text("Stop Bluetooth Mode", fontSize = 11.sp)
                    }
                } else {
                    Button(
                        onClick = onRequestBluetoothAndStart,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF107C10), contentColor = Color.White),
                        modifier = Modifier.weight(1f).testTag("btn_enable_bluetooth_gamepad")
                    ) {
                        Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Enable Bluetooth Gamepad", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
            }
        }
    }

    // Auto-Connect Paired Devices Card
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF131D24),
        border = BorderStroke(1.dp, Color(0xFF1E293B)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Bolt, contentDescription = null, tint = Color(0xFFFFD600), modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("AUTO-CONNECT TO PAIRED TV", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                Switch(
                    checked = btAutoConnect,
                    onCheckedChange = { viewModel.setBtAutoConnect(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF00FF66),
                        checkedTrackColor = Color(0xFF107C10)
                    )
                )
            }

            val bondedDevices = remember(btState) { viewModel.bluetoothGamepadManager.getBondedDevices() }
            if (bondedDevices.isNotEmpty()) {
                HorizontalDivider(color = Color(0xFF1E293B))
                Text("PAIRED TVS & DEVICES:", color = Color(0xFFCBD5E1), fontSize = 10.sp, fontWeight = FontWeight.Bold)

                for (dev in bondedDevices) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0xFF0B141C),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (dev.isTvOrDisplay) Icons.Default.Tv else Icons.Default.Bluetooth,
                                    contentDescription = null,
                                    tint = if (dev.isTvOrDisplay) Color(0xFF00F0FF) else Color(0xFF94A3B8),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Column {
                                    Text(
                                        dev.name,
                                        color = if (dev.isTvOrDisplay) Color(0xFF00FF66) else Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp
                                    )
                                    Text(dev.address, color = Color(0xFF64748B), fontSize = 9.sp)
                                }
                            }

                            Button(
                                onClick = { viewModel.connectToBluetoothDevice(dev.address) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF107C10), contentColor = Color.White),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text("Connect", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else {
                Text(
                    "No paired Bluetooth TVs found yet. Pair once from your Samsung TV Bluetooth list and it will auto-connect next time!",
                    color = Color(0xFF64748B),
                    fontSize = 10.sp,
                    lineHeight = 13.sp
                )
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF0B141C),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text("HOW TO PAIR WITH SAMSUNG TV:", color = Color(0xFF00FF66), fontWeight = FontWeight.Bold, fontSize = 11.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "1. Tap 'Enable Bluetooth Gamepad' above.\n" +
                    "2. On Samsung TV: Gaming Hub → Controllers (or Settings → General → External Device Manager → Bluetooth Device List).\n" +
                    "3. Select \"S!pad Gamepad\" and choose 'Pair and Connect'.",
                color = Color(0xFFCBD5E1),
                fontSize = 10.sp,
                lineHeight = 14.sp
            )
        }
    }
}

@Composable
private fun SamsungTvWifiTabContent(
    tvState: TvConnectionState,
    latencyMs: Long,
    discoveredTvs: List<DiscoveredTv>,
    isScanning: Boolean,
    manualIp: String,
    onManualIpChange: (String) -> Unit,
    onScanTvs: () -> Unit,
    onConnectTv: (String, Int) -> Unit,
    onDisconnectTv: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF1E293B),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("WI-FI TV STATUS", color = Color(0xFF94A3B8), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                when (val st = tvState) {
                    is TvConnectionState.Connected -> {
                        Text(
                            text = "Connected (${st.deviceName})",
                            color = Color(0xFF00FF66),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        Text("Latency: ${latencyMs}ms", color = Color(0xFF94A3B8), fontSize = 11.sp)
                    }
                    is TvConnectionState.Connecting -> {
                        Text("Connecting to ${st.deviceName}...", color = Color(0xFFFFD600), fontSize = 12.sp)
                    }
                    is TvConnectionState.PairingPrompt -> {
                        Text("Look at TV screen to ALLOW...", color = Color(0xFFFF007F), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("Use TV remote to click ALLOW", color = Color(0xFFCBD5E1), fontSize = 10.sp)
                    }
                    is TvConnectionState.Error -> {
                        Text(st.message, color = Color(0xFFFF0055), fontSize = 11.sp, maxLines = 2)
                    }
                    else -> {
                        Text("Disconnected", color = Color(0xFF94A3B8), fontSize = 12.sp)
                    }
                }
            }

            if (tvState is TvConnectionState.Connected) {
                Button(
                    onClick = onDisconnectTv,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF0055)),
                    modifier = Modifier.testTag("btn_tv_disconnect")
                ) {
                    Text("Disconnect", fontSize = 11.sp)
                }
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Wifi, contentDescription = null, tint = Color(0xFFBD00FF), modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = "DISCOVERED SAMSUNG TVS ON WI-FI",
                color = Color(0xFFBD00FF),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }
        IconButton(
            onClick = onScanTvs,
            enabled = !isScanning,
            modifier = Modifier.size(28.dp)
        ) {
            if (isScanning) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color(0xFFBD00FF))
            } else {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh TVs", tint = Color(0xFFBD00FF), modifier = Modifier.size(16.dp))
            }
        }
    }

    if (discoveredTvs.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .background(Color(0xFF131D2E), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (isScanning) "Searching for Samsung TVs on Wi-Fi..." else "No TVs found automatically. Enter IP below.",
                color = Color(0xFF94A3B8),
                fontSize = 11.sp
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (tv in discoveredTvs) {
                DiscoveredTvRow(
                    tv = tv,
                    onConnect = { onConnectTv(tv.ipAddress, tv.port) }
                )
            }
        }
    }

    Text("MANUAL TV IP ADDRESS (FROM TV NETWORK SETTINGS)", color = Color(0xFFBD00FF), fontSize = 10.sp, fontWeight = FontWeight.Bold)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = manualIp,
            onValueChange = onManualIpChange,
            placeholder = { Text("e.g. 192.168.1.150", color = Color.Gray, fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier
                .weight(1f)
                .testTag("input_manual_tv_ip"),
            textStyle = TextStyle(color = Color.White, fontSize = 12.sp)
        )
        Spacer(Modifier.width(8.dp))
        Button(
            onClick = {
                val ip = manualIp.trim()
                if (ip.isNotBlank()) {
                    onConnectTv(ip, 8002)
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFBD00FF), contentColor = Color.White),
            modifier = Modifier.testTag("btn_connect_manual_ip")
        ) {
            Text("Connect", fontWeight = FontWeight.Bold, fontSize = 11.sp)
        }
    }
}

@Composable
private fun DiscoveredTvRow(
    tv: DiscoveredTv,
    onConnect: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF162032),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(tv.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                Text("${tv.ipAddress}:${tv.port}", color = Color(0xFFBD00FF), fontSize = 10.sp)
            }
            Button(
                onClick = onConnect,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFBD00FF), contentColor = Color.White),
                modifier = Modifier.height(30.dp)
            ) {
                Text("Connect", fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
