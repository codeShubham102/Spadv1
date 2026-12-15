package com.example.ui.gamepad.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.PcConnectionState
import com.example.core.model.TvConnectionState
import com.example.data.bluetooth.BluetoothControllerState
import com.example.data.network.consoles.ConsoleSConnectionState
import com.example.data.network.consoles.ConsoleSHost
import com.example.ui.gamepad.ConnectionTargetMode

private val ElectricBlue = Color(0xFF00A3FF)
private val ElectricBlueGlow = Color(0xFF38BDF8)

/**
 * Sleek, auto-collapsing top-center connection pill and expandable quick-connect bar.
 *
 * - Automatically collapses into a whisper-quiet status capsule as soon as ANY target connects
 *   (PC, ConsoleS, Samsung TV, or Bluetooth), keeping the gamepad screen completely unobstructed.
 * - Tap the compact pill anytime to expand quick switching ([PC] [TV] [ConsoleS] [QR] [×]).
 * - Auto-discovered ConsoleS hosts show a dismissible one-tap connect banner ONLY while disconnected.
 */
@Composable
fun TopConnectionSelectorOverlay(
    activeTargetMode: ConnectionTargetMode,
    pcState: PcConnectionState,
    pcLatencyMs: Long,
    btState: BluetoothControllerState,
    tvState: TvConnectionState,
    tvLatencyMs: Long,
    consoleSState: ConsoleSConnectionState,
    consoleSPps: Int,
    discoveredConsoleSHost: ConsoleSHost?,
    isScanningConsoleS: Boolean,
    onSelectPc: () -> Unit,
    onSelectTv: () -> Unit,
    onSelectConsoleS: () -> Unit,
    onQuickConnectConsoleS: (ConsoleSHost) -> Unit,
    onScanConsoleSQr: () -> Unit,
    onManualConsoleSIp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isPcLive = pcState is PcConnectionState.Connected
    val isBtLive = btState is BluetoothControllerState.Connected
    val isTvLive = tvState is TvConnectionState.Connected
    val isConsoleSLive = consoleSState is ConsoleSConnectionState.Connected
    val anyConnected = isPcLive || isBtLive || isTvLive || isConsoleSLive

    // Starts collapsed into a sleek minimal pill; auto-collapses immediately when any connection succeeds
    var isBarExpanded by remember { mutableStateOf(false) }
    var dismissedHostIp by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(isPcLive, isBtLive, isTvLive, isConsoleSLive) {
        if (isPcLive || isBtLive || isTvLive || isConsoleSLive) {
            isBarExpanded = false
        }
    }

    // Active status summary for the collapsed pill
    val statusAccent = when {
        isConsoleSLive -> ElectricBlue
        isPcLive -> Color(0xFF00F0FF)
        isBtLive -> Color(0xFF00FF66)
        isTvLive -> Color(0xFFBD00FF)
        discoveredConsoleSHost != null -> ElectricBlueGlow
        else -> Color(0xFF64748B)
    }

    val statusText = when {
        isConsoleSLive && consoleSPps > 0 -> "ConsoleS • ${consoleSPps}Hz"
        isConsoleSLive -> "ConsoleS Connected"
        isPcLive -> "PC • ${pcLatencyMs}ms"
        isBtLive -> "TV Bluetooth"
        isTvLive -> "Samsung TV • ${tvLatencyMs}ms"
        consoleSState is ConsoleSConnectionState.Connecting -> "Connecting ConsoleS..."
        pcState is PcConnectionState.Connecting -> "Connecting PC..."
        else -> "Connect"
    }

    Column(
        modifier = modifier.padding(top = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (!isBarExpanded) {
            // Ultra-minimal collapsed status capsule (auto-shown after connecting)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (anyConnected) Color(0x99050B16) else Color(0xCC070D1A),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (anyConnected) statusAccent.copy(alpha = 0.48f) else Color(0xFF334155)
                ),
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .clickable { isBarExpanded = true }
                    .testTag("top_connection_collapsed_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (consoleSState is ConsoleSConnectionState.Connecting || pcState is PcConnectionState.Connecting) {
                        CircularProgressIndicator(
                            color = statusAccent,
                            strokeWidth = 1.8.dp,
                            modifier = Modifier.size(10.dp)
                        )
                    } else if (anyConnected) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(statusAccent)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Wifi,
                            contentDescription = "Open Connection Bar",
                            tint = statusAccent,
                            modifier = Modifier.size(12.dp)
                        )
                    }

                    Text(
                        text = statusText,
                        color = if (anyConnected) Color.White.copy(alpha = 0.92f) else Color(0xFFCBD5E1),
                        fontSize = 10.sp,
                        fontWeight = if (anyConnected) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 1
                    )

                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Expand connection options",
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }

        // Expandable Quick-Connect Bar (automatically closes on connect or tapping X)
        AnimatedVisibility(
            visible = isBarExpanded,
            enter = fadeIn(tween(160)) + expandVertically(spring()),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(160))
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color(0xE8070D1A),
                border = BorderStroke(
                    width = 1.dp,
                    color = when (activeTargetMode) {
                        ConnectionTargetMode.CONSOLES -> ElectricBlue.copy(alpha = 0.65f)
                        ConnectionTargetMode.PC -> Color(0xFF00F0FF).copy(alpha = 0.55f)
                        ConnectionTargetMode.SAMSUNG_TV -> Color(0xFF00FF66).copy(alpha = 0.55f)
                    }
                ),
                modifier = Modifier.testTag("top_connection_selector_bar")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ConnectionTargetChip(
                        label = if (isPcLive) "PC ${pcLatencyMs}ms" else "PC",
                        icon = Icons.Default.Computer,
                        accentColor = Color(0xFF00F0FF),
                        isSelected = activeTargetMode == ConnectionTargetMode.PC,
                        isConnected = isPcLive,
                        testTag = "chip_target_pc",
                        onClick = {
                            isBarExpanded = false
                            onSelectPc()
                        }
                    )

                    ConnectionTargetChip(
                        label = when {
                            isBtLive -> "TV BT"
                            isTvLive -> "TV ${tvLatencyMs}ms"
                            else -> "TV"
                        },
                        icon = Icons.Default.Tv,
                        accentColor = if (isTvLive && !isBtLive) Color(0xFFBD00FF) else Color(0xFF00FF66),
                        isSelected = activeTargetMode == ConnectionTargetMode.SAMSUNG_TV,
                        isConnected = isBtLive || isTvLive,
                        testTag = "chip_target_tv",
                        onClick = {
                            isBarExpanded = false
                            onSelectTv()
                        }
                    )

                    ConnectionTargetChip(
                        label = when {
                            isConsoleSLive && consoleSPps > 0 -> "ConsoleS ${consoleSPps}Hz"
                            isConsoleSLive -> "ConsoleS"
                            else -> "ConsoleS"
                        },
                        icon = Icons.Default.CastConnected,
                        accentColor = ElectricBlue,
                        isSelected = activeTargetMode == ConnectionTargetMode.CONSOLES,
                        isConnected = isConsoleSLive,
                        testTag = "chip_target_consoles",
                        onClick = {
                            isBarExpanded = false
                            onSelectConsoleS()
                        }
                    )

                    // Quick Scan QR button right inside expanded bar
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ElectricBlue.copy(alpha = 0.18f))
                            .border(1.dp, ElectricBlue.copy(alpha = 0.6f), CircleShape)
                            .clickable {
                                isBarExpanded = false
                                onScanConsoleSQr()
                            }
                            .padding(5.dp)
                            .testTag("btn_bar_quick_qr"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCodeScanner,
                            contentDescription = "Scan ConsoleS QR",
                            tint = ElectricBlueGlow,
                            modifier = Modifier.size(13.dp)
                        )
                    }

                    // Collapse / Close button
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color(0xFF1E293B))
                            .clickable { isBarExpanded = false }
                            .padding(5.dp)
                            .testTag("btn_bar_collapse"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Hide connection bar",
                            tint = Color(0xFFCBD5E1),
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            }
        }

        // Dismissible Electric-Blue Auto-Discovery Banner:
        // ONLY shown when completely disconnected AND a ConsoleS host is discovered on Wi-Fi
        val showDiscoveredBanner = !anyConnected &&
            discoveredConsoleSHost != null &&
            dismissedHostIp != discoveredConsoleSHost.ipAddress

        AnimatedVisibility(
            visible = showDiscoveredBanner,
            enter = fadeIn(tween(180)) + expandVertically(tween(200)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(150))
        ) {
            val host = discoveredConsoleSHost
            if (host != null) {
                ConsoleSDiscoveredQuickBanner(
                    host = host,
                    isConnecting = consoleSState is ConsoleSConnectionState.Connecting,
                    onConnect = {
                        isBarExpanded = false
                        onQuickConnectConsoleS(host)
                    },
                    onDismiss = {
                        dismissedHostIp = host.ipAddress
                    }
                )
            }
        }
    }
}

@Composable
private fun ConnectionTargetChip(
    label: String,
    icon: ImageVector,
    accentColor: Color,
    isSelected: Boolean,
    isConnected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val bgColor = when {
        isSelected && isConnected -> accentColor.copy(alpha = 0.28f)
        isSelected -> accentColor.copy(alpha = 0.18f)
        isConnected -> accentColor.copy(alpha = 0.12f)
        else -> Color.Transparent
    }
    val borderColor = when {
        isSelected -> accentColor
        isConnected -> accentColor.copy(alpha = 0.6f)
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (isSelected || isConnected) accentColor else Color(0xFF94A3B8),
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = label,
            color = if (isSelected || isConnected) Color.White else Color(0xFF94A3B8),
            fontSize = 10.sp,
            fontWeight = if (isSelected || isConnected) FontWeight.ExtraBold else FontWeight.SemiBold,
            maxLines = 1
        )
        if (isConnected) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accentColor)
            )
        }
    }
}

@Composable
private fun ConsoleSDiscoveredQuickBanner(
    host: ConsoleSHost,
    isConnecting: Boolean,
    onConnect: () -> Unit,
    onDismiss: () -> Unit
) {
    val pulseTransition = rememberInfiniteTransition(label = "consoles_banner_glow")
    val glowAlpha by pulseTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow_alpha"
    )

    val bannerShape = RoundedCornerShape(16.dp)

    Row(
        modifier = Modifier
            .shadow(
                elevation = 8.dp,
                shape = bannerShape,
                ambientColor = ElectricBlue,
                spotColor = ElectricBlue
            )
            .clip(bannerShape)
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xEE072549),
                        Color(0xEE0B3A70),
                        Color(0xEE072549)
                    )
                )
            )
            .border(
                width = 1.3.dp,
                color = ElectricBlue.copy(alpha = glowAlpha),
                shape = bannerShape
            )
            .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
            .testTag("consoles_discovery_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = !isConnecting, onClick = onConnect)
                .padding(horizontal = 2.dp, vertical = 2.dp)
                .testTag("banner_consoles_found_tap"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isConnecting) {
                CircularProgressIndicator(
                    color = ElectricBlueGlow,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(12.dp)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(ElectricBlueGlow)
                )
            }

            Text(
                text = if (isConnecting) {
                    "Connecting to ${host.name}..."
                } else {
                    "ConsoleS Found (${host.ipAddress}) — Tap to Connect"
                },
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
        }

        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(Color(0x660F172A))
                .clickable(onClick = onDismiss)
                .padding(4.dp)
                .testTag("btn_banner_dismiss"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Dismiss ConsoleS banner",
                tint = Color(0xFFCBD5E1),
                modifier = Modifier.size(11.dp)
            )
        }
    }
}

/**
 * Compact, non-intrusive glowing green/blue status pill displayed at top-center
 * when Single-Phone Dual-Screen ConsoleS TV Mode is active ("● Dual-Screen ConsoleS (127.0.0.1)")
 * with a one-tap "Disconnect" button to exit back to normal S!pad mode.
 */
@Composable
fun DualScreenConsoleSStatusPill(
    hostIp: String,
    consoleSState: ConsoleSConnectionState,
    pps: Int,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pulseTransition = rememberInfiniteTransition(label = "dual_screen_pill_glow")
    val glowAlpha by pulseTransition.animateFloat(
        initialValue = 0.65f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dual_screen_glow_alpha"
    )

    val emeraldGreen = Color(0xFF00FF88)
    val pillShape = RoundedCornerShape(22.dp)
    val displayIp = when (consoleSState) {
        is ConsoleSConnectionState.Connected -> consoleSState.host.ipAddress
        is ConsoleSConnectionState.Connecting -> consoleSState.host.ipAddress
        else -> hostIp
    }
    val hzSuffix = if (consoleSState is ConsoleSConnectionState.Connected && pps > 0) " • ${pps}Hz" else ""

    Row(
        modifier = modifier
            .padding(top = 6.dp)
            .shadow(
                elevation = 8.dp,
                shape = pillShape,
                ambientColor = ElectricBlue,
                spotColor = emeraldGreen
            )
            .clip(pillShape)
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xE0052A24),
                        Color(0xE0062747),
                        Color(0xE0061F3E)
                    )
                )
            )
            .border(
                width = 1.2.dp,
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        emeraldGreen.copy(alpha = glowAlpha),
                        ElectricBlue.copy(alpha = glowAlpha)
                    )
                ),
                shape = pillShape
            )
            .padding(start = 11.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
            .testTag("dual_screen_consoles_pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "● Dual-Screen ConsoleS ($displayIp)$hzSuffix",
            color = emeraldGreen,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1
        )

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xCC1E293B),
            border = BorderStroke(1.dp, Color(0xFFFF4D6D).copy(alpha = 0.75f)),
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onDisconnect)
                .testTag("btn_dual_screen_disconnect")
        ) {
            Text(
                text = "Disconnect",
                color = Color(0xFFFF6B81),
                fontSize = 9.5.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}
