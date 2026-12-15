package com.example

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.editor.LayoutEditorScreen
import com.example.ui.editor.LayoutEditorViewModel
import com.example.ui.gamepad.GamepadScreen
import com.example.ui.gamepad.GamepadViewModel
import com.example.ui.profiles.ProfileManagerDialog
import com.example.ui.settings.SettingsScreen
import com.example.ui.splash.SplashScreen
import com.example.ui.theme.SpadTheme
import com.example.ui.tv.TvConnectDialog

data class ConsoleSLaunchExtras(
    val ip: String,
    val port: Int,
    val mode: String?
)

object ConsoleSLaunchIntentParser {
    const val ACTION_CONTROLLER = "com.shubhamkumar.spad.ACTION_CONTROLLER"

    fun parse(intent: Intent?): ConsoleSLaunchExtras? {
        if (intent == null) return null
        val autoIp = intent.getStringExtra("AUTO_CONNECT_IP")
        val autoPort = intent.getIntExtra("AUTO_CONNECT_PORT", 9090)
        val autoMode = intent.getStringExtra("AUTO_MODE")
        val isControllerAction = intent.action == ACTION_CONTROLLER

        if (isControllerAction || autoMode.equals("CONSOLES", ignoreCase = true) || !autoIp.isNullOrBlank()) {
            val targetIp = autoIp?.trim().takeUnless { it.isNullOrBlank() } ?: "127.0.0.1"
            val targetPort = autoPort.takeIf { it in 1..65535 } ?: 9090
            return ConsoleSLaunchExtras(
                ip = targetIp,
                port = targetPort,
                mode = autoMode ?: "CONSOLES"
            )
        }
        return null
    }
}

class MainActivity : ComponentActivity() {

    private val gamepadViewModel: GamepadViewModel by viewModels()
    private var bypassSplashForDualScreen by mutableStateOf(false)
    private var dismissDialogsSignal by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        enableEdgeToEdge()

        // Keep screen on during controller gameplay
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Setup immersive sticky system bars
        val windowInsetsController = WindowCompat.getInsetsController(window, window.decorView)
        windowInsetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())

        // Handle incoming ConsoleS Dual-Screen auto-connect extras immediately after ViewModel init
        handleConsoleSLaunchIntent(intent)

        setContent {
            SpadAppRoot(
                gamepadViewModel = gamepadViewModel,
                bypassSplash = bypassSplashForDualScreen,
                dismissDialogsSignal = dismissDialogsSignal
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleConsoleSLaunchIntent(intent)
    }

    private fun handleConsoleSLaunchIntent(intent: Intent?) {
        val extras = ConsoleSLaunchIntentParser.parse(intent) ?: return

        // Keep screen awake while controlling TV game
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Immediately switch to ConsoleS Hub Mode, stop NSD discovery, connect to ip:port,
        // and switch to full-screen PlayStation / ConsoleS DualShock Layout
        gamepadViewModel.enterDualScreenConsoleSMode(
            ip = extras.ip,
            port = extras.port
        )

        // Skip splash and dismiss any open connection setup modal
        bypassSplashForDualScreen = true
        dismissDialogsSignal++
    }
}

@Composable
fun SpadAppRoot(
    gamepadViewModel: GamepadViewModel = viewModel(),
    bypassSplash: Boolean = false,
    dismissDialogsSignal: Int = 0
) {
    val layoutEditorViewModel: LayoutEditorViewModel = viewModel()
    val prefs by gamepadViewModel.preferencesFlow.collectAsState()
    val activeProfile by gamepadViewModel.activeProfile.collectAsState()

    var showTvDialog by remember { mutableStateOf(false) }
    var hubInitialTab by remember { mutableStateOf(0) }
    var showProfileDialog by remember { mutableStateOf(false) }

    val navController = rememberNavController()
    val startDestination = remember { if (bypassSplash) "gamepad" else "splash" }

    // Dismiss connection/profile modals and jump to full-screen gamepad whenever ConsoleS launches S!pad
    LaunchedEffect(dismissDialogsSignal) {
        if (dismissDialogsSignal > 0) {
            showTvDialog = false
            showProfileDialog = false
            if (navController.currentDestination?.route != "gamepad") {
                navController.navigate("gamepad") {
                    popUpTo(0) { inclusive = true }
                }
            }
        }
    }

    SpadTheme(themeMode = prefs.themeMode) {
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.fillMaxSize()
        ) {
            composable("splash") {
                SplashScreen(
                    onSplashFinished = {
                        navController.navigate("gamepad") {
                            popUpTo("splash") { inclusive = true }
                        }
                    }
                )
            }

            composable("gamepad") {
                GamepadScreen(
                    viewModel = gamepadViewModel,
                    onNavigateToEditor = {
                        navController.navigate("editor")
                    },
                    onNavigateToSettings = {
                        navController.navigate("settings")
                    },
                    onOpenTvDialog = {
                        hubInitialTab = 2
                        showTvDialog = true
                    },
                    onOpenPcDialog = {
                        hubInitialTab = 0
                        showTvDialog = true
                    },
                    onOpenConsoleSDialog = {
                        hubInitialTab = 1
                        showTvDialog = true
                    },
                    onOpenProfilesDialog = {
                        showProfileDialog = true
                    }
                )

                if (showTvDialog) {
                    TvConnectDialog(
                        viewModel = gamepadViewModel,
                        initialTab = hubInitialTab,
                        onDismiss = { showTvDialog = false }
                    )
                }

                if (showProfileDialog) {
                    ProfileManagerDialog(
                        profileRepository = gamepadViewModel.profileRepository,
                        activeProfileId = activeProfile.id,
                        onSelectProfile = { p ->
                            gamepadViewModel.selectProfile(p)
                            showProfileDialog = false
                        },
                        onDismiss = { showProfileDialog = false }
                    )
                }
            }

            composable("editor") {
                LayoutEditorScreen(
                    profileId = activeProfile.id,
                    viewModel = layoutEditorViewModel,
                    onNavigateBack = {
                        navController.popBackStack()
                        gamepadViewModel.selectProfile(layoutEditorViewModel.draftProfile.value)
                    }
                )
            }

            composable("settings") {
                SettingsScreen(
                    viewModel = gamepadViewModel,
                    onNavigateBack = {
                        navController.popBackStack()
                    },
                    onOpenTvDialog = {
                        hubInitialTab = 2
                        showTvDialog = true
                    },
                    onOpenPcDialog = {
                        hubInitialTab = 0
                        showTvDialog = true
                    },
                    onOpenConsoleSDialog = {
                        hubInitialTab = 1
                        showTvDialog = true
                    },
                    onOpenProfilesDialog = {
                        showProfileDialog = true
                    },
                    onNavigateToEditor = {
                        navController.navigate("editor")
                    }
                )

                if (showTvDialog) {
                    TvConnectDialog(
                        viewModel = gamepadViewModel,
                        initialTab = hubInitialTab,
                        onDismiss = { showTvDialog = false }
                    )
                }

                if (showProfileDialog) {
                    ProfileManagerDialog(
                        profileRepository = gamepadViewModel.profileRepository,
                        activeProfileId = activeProfile.id,
                        onSelectProfile = { p ->
                            gamepadViewModel.selectProfile(p)
                            showProfileDialog = false
                        },
                        onDismiss = { showProfileDialog = false }
                    )
                }
            }
        }
    }
}
