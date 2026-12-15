package com.example.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "spad_user_preferences")

data class SpadUserPreferences(
    val themeMode: String = "dark",
    val activeProfileId: String = "builtin_xbox",
    val lastTvIp: String = "",
    val lastTvName: String = "",
    val tvToken: String = "",
    val lastBtTvAddress: String = "",
    val lastBtTvName: String = "",
    val btAutoConnect: Boolean = true,
    val hapticEnabled: Boolean = true,
    val hapticStrength: Float = 0.8f,
    val experimentalGamingHub: Boolean = false,
    val pcReceiverIp: String = "",
    val pcReceiverName: String = "",
    val pcReceiverPort: Int = 5150,
    val pcAutoConnect: Boolean = true,
    val pcRumbleEnabled: Boolean = true,
    val lastConsoleSIp: String = "",
    val lastConsoleSName: String = "",
    val lastConsoleSUdpPort: Int = 9090,
    val lastConsoleSWsPort: Int = 8765,
    val showLiveTelemetryHud: Boolean = true,
    val batterySaverMode: Boolean = true
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        val LAST_TV_IP = stringPreferencesKey("last_tv_ip")
        val LAST_TV_NAME = stringPreferencesKey("last_tv_name")
        val TV_TOKEN = stringPreferencesKey("tv_token")
        val LAST_BT_TV_ADDRESS = stringPreferencesKey("last_bt_tv_address")
        val LAST_BT_TV_NAME = stringPreferencesKey("last_bt_tv_name")
        val BT_AUTO_CONNECT = booleanPreferencesKey("bt_auto_connect")
        val HAPTIC_ENABLED = booleanPreferencesKey("haptic_enabled")
        val HAPTIC_STRENGTH = floatPreferencesKey("haptic_strength")
        val EXPERIMENTAL_GAMING_HUB = booleanPreferencesKey("experimental_gaming_hub")
        val PC_RECEIVER_IP = stringPreferencesKey("pc_receiver_ip")
        val PC_RECEIVER_NAME = stringPreferencesKey("pc_receiver_name")
        val PC_RECEIVER_PORT = intPreferencesKey("pc_receiver_port")
        val PC_AUTO_CONNECT = booleanPreferencesKey("pc_auto_connect")
        val PC_RUMBLE_ENABLED = booleanPreferencesKey("pc_rumble_enabled")
        val LAST_CONSOLES_IP = stringPreferencesKey("last_consoles_ip")
        val LAST_CONSOLES_NAME = stringPreferencesKey("last_consoles_name")
        val LAST_CONSOLES_UDP_PORT = intPreferencesKey("last_consoles_udp_port")
        val LAST_CONSOLES_WS_PORT = intPreferencesKey("last_consoles_ws_port")
        val SHOW_LIVE_TELEMETRY_HUD = booleanPreferencesKey("show_live_telemetry_hud")
        val BATTERY_SAVER_MODE = booleanPreferencesKey("battery_saver_mode")
    }

    val preferencesFlow: Flow<SpadUserPreferences> = context.dataStore.data.map { prefs ->
        SpadUserPreferences(
            themeMode = prefs[Keys.THEME_MODE] ?: "dark",
            activeProfileId = prefs[Keys.ACTIVE_PROFILE_ID] ?: "builtin_xbox",
            lastTvIp = prefs[Keys.LAST_TV_IP] ?: "",
            lastTvName = prefs[Keys.LAST_TV_NAME] ?: "",
            tvToken = prefs[Keys.TV_TOKEN] ?: "",
            lastBtTvAddress = prefs[Keys.LAST_BT_TV_ADDRESS] ?: "",
            lastBtTvName = prefs[Keys.LAST_BT_TV_NAME] ?: "",
            btAutoConnect = prefs[Keys.BT_AUTO_CONNECT] ?: true,
            hapticEnabled = prefs[Keys.HAPTIC_ENABLED] ?: true,
            hapticStrength = prefs[Keys.HAPTIC_STRENGTH] ?: 0.8f,
            experimentalGamingHub = prefs[Keys.EXPERIMENTAL_GAMING_HUB] ?: false,
            pcReceiverIp = prefs[Keys.PC_RECEIVER_IP] ?: "",
            pcReceiverName = prefs[Keys.PC_RECEIVER_NAME] ?: "",
            pcReceiverPort = prefs[Keys.PC_RECEIVER_PORT] ?: 5150,
            pcAutoConnect = prefs[Keys.PC_AUTO_CONNECT] ?: true,
            pcRumbleEnabled = prefs[Keys.PC_RUMBLE_ENABLED] ?: true,
            lastConsoleSIp = prefs[Keys.LAST_CONSOLES_IP] ?: "",
            lastConsoleSName = prefs[Keys.LAST_CONSOLES_NAME] ?: "",
            lastConsoleSUdpPort = prefs[Keys.LAST_CONSOLES_UDP_PORT] ?: 9090,
            lastConsoleSWsPort = prefs[Keys.LAST_CONSOLES_WS_PORT] ?: 8765,
            showLiveTelemetryHud = prefs[Keys.SHOW_LIVE_TELEMETRY_HUD] ?: true,
            batterySaverMode = prefs[Keys.BATTERY_SAVER_MODE] ?: true
        )
    }

    suspend fun setThemeMode(mode: String) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode }
    }

    suspend fun setActiveProfileId(id: String) {
        context.dataStore.edit { it[Keys.ACTIVE_PROFILE_ID] = id }
    }

    suspend fun saveTvConnection(ip: String, name: String, token: String) {
        context.dataStore.edit {
            it[Keys.LAST_TV_IP] = ip
            it[Keys.LAST_TV_NAME] = name
            it[Keys.TV_TOKEN] = token
        }
    }

    suspend fun saveBtTvConnection(address: String, name: String) {
        context.dataStore.edit {
            it[Keys.LAST_BT_TV_ADDRESS] = address
            it[Keys.LAST_BT_TV_NAME] = name
        }
    }

    suspend fun setBtAutoConnect(enabled: Boolean) {
        context.dataStore.edit {
            it[Keys.BT_AUTO_CONNECT] = enabled
        }
    }

    suspend fun setHapticEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.HAPTIC_ENABLED] = enabled }
    }

    suspend fun setHapticStrength(strength: Float) {
        context.dataStore.edit { it[Keys.HAPTIC_STRENGTH] = strength }
    }

    suspend fun setExperimentalGamingHub(enabled: Boolean) {
        context.dataStore.edit { it[Keys.EXPERIMENTAL_GAMING_HUB] = enabled }
    }

    suspend fun setPcReceiver(ip: String, port: Int, name: String = "") {
        context.dataStore.edit {
            it[Keys.PC_RECEIVER_IP] = ip
            it[Keys.PC_RECEIVER_PORT] = port
            if (name.isNotBlank()) {
                it[Keys.PC_RECEIVER_NAME] = name
            }
        }
    }

    suspend fun setPcAutoConnect(enabled: Boolean) {
        context.dataStore.edit { it[Keys.PC_AUTO_CONNECT] = enabled }
    }

    suspend fun setPcRumbleEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.PC_RUMBLE_ENABLED] = enabled }
    }

    suspend fun saveConsoleSHost(ip: String, name: String, udpPort: Int = 9090, wsPort: Int = 8765) {
        context.dataStore.edit {
            it[Keys.LAST_CONSOLES_IP] = ip
            it[Keys.LAST_CONSOLES_NAME] = name
            it[Keys.LAST_CONSOLES_UDP_PORT] = udpPort
            it[Keys.LAST_CONSOLES_WS_PORT] = wsPort
        }
    }

    suspend fun setShowLiveTelemetryHud(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_LIVE_TELEMETRY_HUD] = enabled }
    }

    suspend fun setBatterySaverMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BATTERY_SAVER_MODE] = enabled }
    }

    suspend fun resetToDefaults() {
        context.dataStore.edit {
            it[Keys.THEME_MODE] = "dark"
            it[Keys.ACTIVE_PROFILE_ID] = "builtin_xbox"
            it[Keys.HAPTIC_ENABLED] = true
            it[Keys.HAPTIC_STRENGTH] = 0.8f
            it[Keys.EXPERIMENTAL_GAMING_HUB] = false
            it[Keys.PC_RECEIVER_IP] = ""
            it[Keys.PC_RECEIVER_NAME] = ""
            it[Keys.PC_RECEIVER_PORT] = 5150
            it[Keys.PC_AUTO_CONNECT] = true
            it[Keys.PC_RUMBLE_ENABLED] = true
            it[Keys.LAST_CONSOLES_IP] = ""
            it[Keys.LAST_CONSOLES_NAME] = ""
            it[Keys.LAST_CONSOLES_UDP_PORT] = 9090
            it[Keys.LAST_CONSOLES_WS_PORT] = 8765
            it[Keys.SHOW_LIVE_TELEMETRY_HUD] = true
            it[Keys.BATTERY_SAVER_MODE] = true
        }
    }
}
