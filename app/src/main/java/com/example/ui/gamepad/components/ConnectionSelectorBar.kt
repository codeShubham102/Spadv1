package com.example.ui.gamepad.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
 * Top-center target selector bar allowing instant switching between PC, Samsung TV, and ConsoleS Hub Mode,
 * plus the glowing electric-blue ConsoleS auto-discovery & QR/Manual pairing banner.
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

    Column(
        modifier = modifier.padding(top = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // Compact Top Target Selector Bar: [ PC ] [ Samsung TV ] [ ConsoleS ]
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = Color(0xD9070D1A),
            border = BorderStroke(
                width = 1.dp,
                color = when (activeTargetMode) {
                    ConnectionTargetMode.CONSOLES -> ElectricBlue.copy(alpha = 0.65f)
                    ConnectionTargetMode.PC -> Color(0xFF00F0FF).copy(alpha = 0.5f)
                    ConnectionTargetMode.SAMSUNG_TV -> Color(0xFF00FF66).copy(alpha = 0.5f)
                }
            ),
            modifier = Modifier.testTag("top_connection_selector_bar")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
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
                    onClick = onSelectPc
                )

                ConnectionTargetChip(
                    label = when {
                        isBtLive -> "TV BT"
                        isTvLive -> "TV ${tvLatencyMs}ms"
                        else -> "Samsung TV"
                    },
                    icon = Icons.Default.Tv,
                    accentColor = if (isTvLive && !isBtLive) Color(0xFFBD00FF) else Color(0xFF00FF66),
                    isSelected = activeTargetMode == ConnectionTargetMode.SAMSUNG_TV,
                    isConnected = isBtLive || isTvLive,
                    testTag = "chip_target_tv",
                    onClick = onSelectTv
                )

                ConnectionTargetChip(
                    label = when {
                        isConsoleSLive && consoleSPps > 0 -> "ConsoleS ${consoleSPps}Hz"
                        isConsoleSLive -> "ConsoleS Live"
                        else -> "ConsoleS"
                    },
                    icon = Icons.Default.CastConnected,
                    accentColor = ElectricBlue,
                    isSelected = activeTargetMode == ConnectionTargetMode.CONSOLES,
                    isConnected = isConsoleSLive,
                    testTag = "chip_target_consoles",
                    onClick = onSelectConsoleS
                )
            }
        }

        // Glowing Electric-Blue Banner:
        // Shown whenever ConsoleS host is auto-discovered (and not connected to it) OR when ConsoleS mode is active & disconnected
        val discoveredNotConnected = discoveredConsoleSHost != null &&
            (consoleSState !is ConsoleSConnectionState.Connected ||
                consoleSState.host.ipAddress != discoveredConsoleSHost.ipAddress)
        val showConsoleSBanner = discoveredNotConnected ||
            (activeTargetMode == ConnectionTargetMode.CONSOLES && !isConsoleSLive)

        AnimatedVisibility(
            visible = showConsoleSBanner,
            enter = fadeIn(tween(200)) + expandVertically(tween(220)),
            exit = fadeOut(tween(180)) + shrinkVertically(tween(180))
        ) {
            ConsoleSGlowingBanner(
                discoveredHost = discoveredConsoleSHost,
                isScanning = isScanningConsoleS,
                isConnecting = consoleSState is ConsoleSConnectionState.Connecting,
                onTapBannerConnect = { host -> onQuickConnectConsoleS(host) },
                onScanQr = onScanConsoleSQr,
                onManualIp = onManualConsoleSIp
            )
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
private fun ConsoleSGlowingBanner(
    discoveredHost: ConsoleSHost?,
    isScanning: Boolean,
    isConnecting: Boolean,
    onTapBannerConnect: (ConsoleSHost) -> Unit,
    onScanQr: () -> Unit,
    onManualIp: () -> Unit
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

    val bannerShape = RoundedCornerShape(14.dp)

    Row(
        modifier = Modifier
            .shadow(
                elevation = 10.dp,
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
                width = 1.4.dp,
                color = ElectricBlue.copy(alpha = glowAlpha),
                shape = bannerShape
            )
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .testTag("consoles_discovery_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Left tappable connect status area
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = discoveredHost != null && !isConnecting) {
                    if (discoveredHost != null) onTapBannerConnect(discoveredHost)
                }
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .testTag("banner_consoles_found_tap"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isConnecting || (discoveredHost == null && isScanning)) {
                CircularProgressIndicator(
                    color = ElectricBlueGlow,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(13.dp)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(ElectricBlueGlow)
                )
            }

            Text(
                text = when {
                    isConnecting -> "Connecting to ConsoleS..."
                    discoveredHost != null -> "ConsoleS Found (${discoveredHost.ipAddress}) — Tap to Connect"
                    isScanning -> "ConsoleS Mode • Scanning Wi-Fi..."
                    else -> "ConsoleS Hub Mode • Pair via QR or IP"
                },
                color = Color.White,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
        }

        // Compact Scan QR action chip
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = ElectricBlue,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onScanQr)
                .testTag("btn_banner_scan_qr")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.QrCodeScanner,
                    contentDescription = "Scan ConsoleS QR",
                    tint = Color.Black,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = "Scan QR",
                    color = Color.Black,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }

        // Compact Manual IP action chip
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF0A192F),
            border = BorderStroke(1.dp, ElectricBlue.copy(alpha = 0.7f)),
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onManualIp)
                .testTag("btn_banner_manual_ip")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Keyboard,
                    contentDescription = "Manual ConsoleS IP",
                    tint = ElectricBlueGlow,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = "IP",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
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
                elevation = 10.dp,
                shape = pillShape,
                ambientColor = ElectricBlue,
                spotColor = emeraldGreen
            )
            .clip(pillShape)
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xE8052A24),
                        Color(0xE8062747),
                        Color(0xE8061F3E)
                    )
                )
            )
            .border(
                width = 1.3.dp,
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        emeraldGreen.copy(alpha = glowAlpha),
                        ElectricBlue.copy(alpha = glowAlpha)
                    )
                ),
                shape = pillShape
            )
            .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
            .testTag("dual_screen_consoles_pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "● Dual-Screen ConsoleS ($displayIp)$hzSuffix",
            color = emeraldGreen,
            fontSize = 10.5.sp,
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
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
            )
        }
    }
}

