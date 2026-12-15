package com.example.ui.gamepad

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.engine.GamepadInputEngine
import com.example.core.engine.HapticFeedbackManager
import com.example.core.model.DefaultProfiles
import com.example.core.model.GamepadButton
import com.example.core.model.GamepadProfile
import com.example.core.model.PcConnectionState
import com.example.core.model.SpadInputState
import com.example.core.model.StickConfig
import com.example.core.model.TvConnectionState
import com.example.core.rgb.RgbColorEngine
import com.example.data.local.AppDatabase
import com.example.data.network.consoles.ConsoleSConnectionState
import com.example.data.network.consoles.ConsoleSConnector
import com.example.data.network.consoles.ConsoleSHost
import com.example.data.network.pc.PcReceiverUdpTransport
import com.example.data.network.samsung.SamsungTvWebSocketTransport
import com.example.data.repository.ProfileRepository
import com.example.data.repository.ProfileRepositoryImpl
import com.example.data.repository.SpadUserPreferences
import com.example.data.repository.UserPreferencesRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class ConnectionTargetMode {
    PC,
    SAMSUNG_TV,
    CONSOLES
}

class GamepadViewModel(application: Application) : AndroidViewModel(application) {

    private val inputEngine = GamepadInputEngine()
    private val hapticManager = HapticFeedbackManager(application)
    private val database = AppDatabase.getInstance(application)
    val profileRepository: ProfileRepository = ProfileRepositoryImpl(database.profileDao())
    val preferencesRepository = UserPreferencesRepository(application)

    // Transports
    val tvTransport = SamsungTvWebSocketTransport { token ->
        viewModelScope.launch {
            val currentPrefs = preferencesFlow.value
            preferencesRepository.saveTvConnection(currentPrefs.lastTvIp, currentPrefs.lastTvName, token)
        }
    }
    val pcTransport = PcReceiverUdpTransport { leftMotor, rightMotor ->
        if (_preferencesFlow.value.pcRumbleEnabled) {
            hapticManager.performRumble(leftMotor, rightMotor, _activeProfile.value.hapticConfig)
        }
    }
    val bluetoothGamepadManager = com.example.data.bluetooth.BluetoothGamepadManager(application) { address, name ->
        viewModelScope.launch {
            preferencesRepository.saveBtTvConnection(address, name)
        }
    }
    val consoleSConnector = ConsoleSConnector(application) { host ->
        viewModelScope.launch {
            preferencesRepository.saveConsoleSHost(host.ipAddress, host.name, host.udpPort, host.wsPort)
        }
    }

    // State flows
    val inputState: StateFlow<SpadInputState> = inputEngine.inputState
    val tvConnectionState: StateFlow<TvConnectionState> = tvTransport.connectionState
    val latencyMs: StateFlow<Long> = tvTransport.latencyMs
    val pcConnectionState: StateFlow<PcConnectionState> = pcTransport.connectionState
    val pcLatencyMs: StateFlow<Long> = pcTransport.latencyMs
    val pcPacketsPerSecond: StateFlow<Int> = pcTransport.packetsPerSecond
    val bluetoothState = bluetoothGamepadManager.state
    val consoleSDiscoveredHost: StateFlow<ConsoleSHost?> = consoleSConnector.discoveredHost
    val consoleSDiscoveredHosts: StateFlow<List<ConsoleSHost>> = consoleSConnector.discoveredHosts
    val consoleSIsScanning: StateFlow<Boolean> = consoleSConnector.isScanning
    val consoleSConnectionState: StateFlow<ConsoleSConnectionState> = consoleSConnector.connectionState
    val consoleSPacketsPerSecond: StateFlow<Int> = consoleSConnector.packetsPerSecond

    private val _activeTargetMode = MutableStateFlow(ConnectionTargetMode.PC)
    val activeTargetMode: StateFlow<ConnectionTargetMode> = _activeTargetMode.asStateFlow()

    private val _isDualScreenConsoleSMode = MutableStateFlow(false)
    val isDualScreenConsoleSMode: StateFlow<Boolean> = _isDualScreenConsoleSMode.asStateFlow()

    private val _dualScreenHostIp = MutableStateFlow("127.0.0.1")
    val dualScreenHostIp: StateFlow<String> = _dualScreenHostIp.asStateFlow()

    private val _preferencesFlow = MutableStateFlow(SpadUserPreferences())
    val preferencesFlow: StateFlow<SpadUserPreferences> = _preferencesFlow.asStateFlow()

    private val _activeProfile = MutableStateFlow(DefaultProfiles.XBOX)
    val activeProfile: StateFlow<GamepadProfile> = _activeProfile.asStateFlow()

    private var profileBeforeDualScreen: GamepadProfile? = null

    private val _rgbProgress = MutableStateFlow(0.0f)
    val rgbProgress: StateFlow<Float> = _rgbProgress.asStateFlow()

    private var rgbTickerJob: Job? = null
    private var inputDispatchJob: Job? = null
    private var attemptedInitialPcAutoConnect = false

    init {
        viewModelScope.launch {
            profileRepository.seedDefaultsIfEmpty()
        }

        viewModelScope.launch {
            preferencesRepository.preferencesFlow.collectLatest { prefs ->
                _preferencesFlow.value = prefs
                bluetoothGamepadManager.preferredAddress = prefs.lastBtTvAddress
                bluetoothGamepadManager.autoConnectEnabled = prefs.btAutoConnect
                pcTransport.configureTarget(prefs.pcReceiverIp, prefs.pcReceiverPort)
                if (!attemptedInitialPcAutoConnect && !_isDualScreenConsoleSMode.value && prefs.pcAutoConnect && prefs.pcReceiverIp.isNotBlank()) {
                    attemptedInitialPcAutoConnect = true
                    pcTransport.connect(
                        host = prefs.pcReceiverIp,
                        port = prefs.pcReceiverPort,
                        pcName = prefs.pcReceiverName,
                        silentFail = true
                    )
                }
                if (!_isDualScreenConsoleSMode.value) {
                    val profile = profileRepository.getProfileById(prefs.activeProfileId)
                    if (profile != null) {
                        _activeProfile.value = profile
                    }
                }
                updateRgbTickerState()
            }
        }

        startInputDispatcher()
    }

    fun updateRgbTickerState() {
        rgbTickerJob?.cancel()
        val rgb = _activeProfile.value.rgbConfig
        val isBatterySaver = _preferencesFlow.value.batterySaverMode
        // When battery saver is enabled, freeze animation ticker at 0.0f to consume ZERO CPU at idle
        if (isBatterySaver || !rgb.isEnabled || rgb.mode == com.example.core.model.RgbEffectMode.STATIC) {
            _rgbProgress.value = 0.0f
            return
        }

        rgbTickerJob = viewModelScope.launch {
            var step = 0f
            while (isActive) {
                // Eco-friendly 60ms interval (~16 fps) saves phone battery and CPU resources
                delay(60)
                val speed = rgb.animationSpeed
                step = (step + 0.018f * speed) % 1.0f
                _rgbProgress.value = step
            }
        }
    }

    fun setBatterySaverMode(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setBatterySaverMode(enabled)
            updateRgbTickerState()
        }
    }

    private fun startInputDispatcher() {
        inputDispatchJob?.cancel()
        inputDispatchJob = viewModelScope.launch {
            inputEngine.inputState.collect { state ->
                // 1. Send to TV over Wi-Fi WebSocket
                if (tvConnectionState.value is TvConnectionState.Connected) {
                    tvTransport.sendInputState(state)
                }
                // 2. Send to Samsung TV / PC over Bluetooth HID
                bluetoothGamepadManager.sendInputState(state)
                // 3. Send to PC over Wi-Fi UDP (only transmits when handshake-connected)
                if (pcConnectionState.value is PcConnectionState.Connected) {
                    pcTransport.sendInput(state)
                }
                // 4. Stream to ConsoleS Hub over Wi-Fi UDP (60Hz on port 9090)
                if (consoleSConnectionState.value is ConsoleSConnectionState.Connected) {
                    consoleSConnector.updateInputState(state)
                }
            }
        }
    }

    fun onButtonPressed(button: GamepadButton, pressed: Boolean) {
        inputEngine.setButtonPressed(button, pressed)
        if (pressed) {
            if (consoleSConnectionState.value is ConsoleSConnectionState.Connected) {
                hapticManager.performCrispConsoleSHaptic(_activeProfile.value.hapticConfig)
            } else {
                hapticManager.performClickHaptic(_activeProfile.value.hapticConfig)
            }
        }
    }

    fun onLeftStickMoved(rawX: Float, rawY: Float) {
        inputEngine.updateLeftStick(rawX, rawY, _activeProfile.value.leftStickConfig)
    }

    fun onRightStickMoved(rawX: Float, rawY: Float) {
        inputEngine.updateRightStick(rawX, rawY, _activeProfile.value.rightStickConfig)
    }

    fun onLeftTriggerChanged(value: Float) {
        inputEngine.updateLeftTrigger(value)
    }

    fun onRightTriggerChanged(value: Float) {
        inputEngine.updateRightTrigger(value)
    }

    fun selectProfile(profile: GamepadProfile) {
        _activeProfile.value = profile
        updateRgbTickerState()
        viewModelScope.launch {
            preferencesRepository.setActiveProfileId(profile.id)
        }
    }

    fun switchToXboxController() {
        selectProfile(DefaultProfiles.XBOX)
    }

    fun isXboxActive(): Boolean {
        return _activeProfile.value.id == DefaultProfiles.XBOX.id
    }

    fun resetEverythingToDefault(onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            pcTransport.disconnect()
            consoleSConnector.disconnect()
            profileRepository.resetAllToDefaults()
            preferencesRepository.resetToDefaults()
            _activeProfile.value = DefaultProfiles.XBOX
            onComplete()
        }
    }

    fun selectTargetMode(mode: ConnectionTargetMode) {
        _activeTargetMode.value = mode
        if (mode == ConnectionTargetMode.CONSOLES) {
            consoleSConnector.startDiscovery()
        }
    }

    fun startConsoleSDiscovery() {
        consoleSConnector.startDiscovery()
    }

    fun stopConsoleSDiscovery() {
        consoleSConnector.stopDiscovery()
    }

    fun connectToConsoleS(host: ConsoleSHost) {
        _activeTargetMode.value = ConnectionTargetMode.CONSOLES
        consoleSConnector.connect(host)
    }

    fun connectToConsoleSFromInput(rawInput: String): ConsoleSHost? {
        _activeTargetMode.value = ConnectionTargetMode.CONSOLES
        return consoleSConnector.connectFromPairingString(rawInput)
    }

    fun disconnectConsoleS() {
        consoleSConnector.disconnect()
        _isDualScreenConsoleSMode.value = false
    }

    /**
     * Activates Single-Phone Dual-Screen ConsoleS TV Mode:
     * 1. Switches active target directly to ConsoleS Hub Mode
     * 2. Stops any Wi-Fi NSD scan so localhost target is never overridden
     * 3. Connects immediately via UDP (`ip:port`) and sends HELLO handshake
     * 4. Switches to full-screen PlayStation / ConsoleS DualShock Layout
     */
    fun enterDualScreenConsoleSMode(ip: String = "127.0.0.1", port: Int = 9090) {
        val cleanIp = ip.trim().ifBlank { "127.0.0.1" }
        val validPort = port.takeIf { it in 1..65535 } ?: 9090

        if (!_isDualScreenConsoleSMode.value) {
            profileBeforeDualScreen = _activeProfile.value
        }

        _isDualScreenConsoleSMode.value = true
        _dualScreenHostIp.value = cleanIp
        _activeTargetMode.value = ConnectionTargetMode.CONSOLES

        // Stop any active Wi-Fi NSD scan so it cannot override localhost target
        consoleSConnector.stopDiscovery()

        // Immediately connect via UDP and send HELLO handshake
        consoleSConnector.connectFromQrOrIp("$cleanIp:$validPort")

        // Switch immediately to full-screen PlayStation / ConsoleS DualShock Layout
        _activeProfile.value = DefaultProfiles.CONSOLES_DUALSHOCK
        updateRgbTickerState()
    }

    /**
     * Exits Dual-Screen ConsoleS TV Mode, disconnects localhost UDP stream,
     * and restores S!pad back to its normal mode and previous controller layout.
     */
    fun exitDualScreenConsoleSMode() {
        consoleSConnector.disconnect()
        _isDualScreenConsoleSMode.value = false
        val previous = profileBeforeDualScreen
        if (previous != null) {
            _activeProfile.value = previous
            profileBeforeDualScreen = null
            updateRgbTickerState()
        }
    }

    fun connectToTv(ip: String, port: Int = 8002, token: String? = null) {
        _activeTargetMode.value = ConnectionTargetMode.SAMSUNG_TV
        viewModelScope.launch {
            tvTransport.connect(ip, port, token)
        }
    }

    fun disconnectTv() {
        viewModelScope.launch {
            tvTransport.disconnect()
        }
    }

    fun connectToPc(ip: String, port: Int = 5150, name: String = "") {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return
        _activeTargetMode.value = ConnectionTargetMode.PC
        val displayName = name.ifBlank { cleanIp }
        viewModelScope.launch {
            preferencesRepository.setPcReceiver(cleanIp, port, displayName)
        }
        pcTransport.connect(host = cleanIp, port = port, pcName = displayName, silentFail = false)
    }

    fun disconnectPc() {
        pcTransport.disconnect()
    }

    fun setPcAutoConnect(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPcAutoConnect(enabled)
        }
    }

    fun setPcRumbleEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setPcRumbleEnabled(enabled)
        }
    }

    fun setShowLiveTelemetryHud(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setShowLiveTelemetryHud(enabled)
        }
    }

    fun triggerTestHaptic() {
        hapticManager.performHeavyHaptic(_activeProfile.value.hapticConfig)
    }

    fun setBtAutoConnect(enabled: Boolean) {
        bluetoothGamepadManager.autoConnectEnabled = enabled
        viewModelScope.launch {
            preferencesRepository.setBtAutoConnect(enabled)
        }
    }

    fun connectToBluetoothDevice(address: String) {
        bluetoothGamepadManager.connectToDevice(address)
    }

    fun autoConnectBluetoothTv() {
        val prefs = preferencesFlow.value
        bluetoothGamepadManager.autoConnect(prefs.lastBtTvAddress)
    }

    override fun onCleared() {
        super.onCleared()
        rgbTickerJob?.cancel()
        inputDispatchJob?.cancel()
        bluetoothGamepadManager.stop()
        pcTransport.close()
        consoleSConnector.close()
        viewModelScope.launch {
            tvTransport.disconnect()
        }
    }
}
