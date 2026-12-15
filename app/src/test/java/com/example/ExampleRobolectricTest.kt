package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.engine.DeadzoneCalculator
import com.example.core.model.DefaultProfiles
import com.example.core.model.GamepadButton
import com.example.core.model.PacketConstants
import com.example.core.model.SpadInputState
import com.example.core.model.SpadPacketSerializer
import com.example.core.model.StickConfig
import com.example.core.model.StickPosition
import com.example.core.model.TvKeyCommand
import com.example.data.network.samsung.TizenKeyMapper
import com.example.data.repository.ProfileRepositoryImpl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

    @Test
    fun read_string_from_context() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("S!pad", appName)
    }

    @Test
    fun deadzone_calculator_filters_small_movement() {
        val config = StickConfig(deadzonePercent = 0.15f, sensitivity = 1.0f)

        // Movement inside deadzone
        val zeroResult = DeadzoneCalculator.processStickInput(0.08f, 0.05f, config)
        assertEquals(0f, zeroResult.x, 0.001f)
        assertEquals(0f, zeroResult.y, 0.001f)

        // Movement outside deadzone
        val activeResult = DeadzoneCalculator.processStickInput(0.80f, 0.0f, config)
        assertTrue(activeResult.x > 0.5f)
        assertEquals(0f, activeResult.y, 0.001f)
    }

    @Test
    fun trigger_deadzone_processing() {
        val deadTrigger = DeadzoneCalculator.processTrigger(0.03f, 0.05f)
        assertEquals(0f, deadTrigger, 0.001f)

        val fullTrigger = DeadzoneCalculator.processTrigger(1.0f, 0.05f)
        assertEquals(1.0f, fullTrigger, 0.001f)
    }

    @Test
    fun packet_serialization_json() {
        val state = SpadInputState(
            sequenceNumber = 42L,
            pressedButtons = setOf(GamepadButton.A, GamepadButton.R1),
            leftStick = StickPosition(0.5f, -0.7f),
            rightTrigger = 0.9f
        )

        val jsonString = SpadPacketSerializer.toJson(state)
        val json = JSONObject(jsonString)

        assertEquals(PacketConstants.PROTOCOL_VERSION.toInt(), json.getInt("version"))
        assertEquals(42L, json.getLong("sequence"))

        val buttons = json.getJSONObject("buttons")
        assertTrue(buttons.getBoolean("a"))
        assertFalse(buttons.getBoolean("b"))
        assertTrue(buttons.getBoolean("r1"))

        val analog = json.getJSONObject("analog")
        val leftStick = analog.getJSONObject("leftStick")
        assertEquals(0.5, leftStick.getDouble("x"), 0.01)
        assertEquals(-0.7, leftStick.getDouble("y"), 0.01)
    }

    @Test
    fun packet_serialization_binary_24_bytes() {
        val state = SpadInputState(
            sequenceNumber = 100L,
            pressedButtons = setOf(GamepadButton.A, GamepadButton.START),
            leftStick = StickPosition(1.0f, -1.0f),
            leftTrigger = 0.5f,
            rightTrigger = 1.0f
        )

        val bytes = SpadPacketSerializer.toBinary(state)
        assertEquals(PacketConstants.PACKET_SIZE_BYTES, bytes.size)

        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buffer.short
        assertEquals(PacketConstants.MAGIC_HEADER, magic)

        val ver = buffer.get()
        assertEquals(PacketConstants.PROTOCOL_VERSION, ver)

        val flags = buffer.get()
        assertEquals(0.toByte(), flags)

        val seq = buffer.int
        assertEquals(100, seq)
    }

    @Test
    fun profile_json_roundtrip_validation() {
        val original = DefaultProfiles.BALANCED
        val serialized = ProfileRepositoryImpl.serializeProfile(original)

        val parsed = ProfileRepositoryImpl.parseProfileJson(serialized)
        assertNotNull(parsed)
        assertEquals(original.name, parsed?.name)
        assertEquals(original.controls.size, parsed?.controls?.size)
        assertEquals(original.rgbConfig.mode, parsed?.rgbConfig?.mode)
    }

    @Test
    fun xbox_profile_validation() {
        val xbox = DefaultProfiles.XBOX
        assertEquals("Xbox Controller", xbox.name)
        assertTrue(xbox.controls.any { it.id == "ls_btn" })
        assertTrue(xbox.controls.any { it.id == "rs_btn" })
        assertTrue(xbox.controls.any { it.id == "xbox_guide_btn" })

        val serialized = ProfileRepositoryImpl.serializeProfile(xbox)
        val parsed = ProfileRepositoryImpl.parseProfileJson(serialized)
        assertNotNull(parsed)
        assertEquals("Xbox Controller", parsed?.name)
        assertEquals(xbox.controls.size, parsed?.controls?.size)
    }

    @Test
    fun tizen_key_mapper_maps_keys() {
        val mapper = TizenKeyMapper()
        assertEquals(TvKeyCommand.KEY_ENTER, mapper.mapButtonToTvKey(GamepadButton.A))
        assertEquals(TvKeyCommand.KEY_RETURN, mapper.mapButtonToTvKey(GamepadButton.B))
        assertEquals(TvKeyCommand.KEY_UP, mapper.mapButtonToTvKey(GamepadButton.DPAD_UP))
        assertEquals(TvKeyCommand.KEY_DOWN, mapper.mapButtonToTvKey(GamepadButton.DPAD_DOWN))
        assertEquals(TvKeyCommand.KEY_HOME, mapper.mapButtonToTvKey(GamepadButton.START))
        assertEquals(TvKeyCommand.KEY_HOME, mapper.mapButtonToTvKey(GamepadButton.GUIDE))
    }

    @Test
    fun layout_editor_moves_control_by_delta() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = com.example.ui.editor.LayoutEditorViewModel(app)
        val initialX = vm.draftProfile.value.controls.first().xPercent
        val controlId = vm.draftProfile.value.controls.first().id

        vm.moveControlByDelta(controlId, 0.05f, 0.02f)
        val updated = vm.draftProfile.value.controls.first { it.id == controlId }
        assertEquals(initialX + 0.05f, updated.xPercent, 0.001f)

        vm.nudgeControl(controlId, -0.02f, 0f)
        val nudged = vm.draftProfile.value.controls.first { it.id == controlId }
        assertEquals(initialX + 0.03f, nudged.xPercent, 0.001f)
    }

    @Test
    fun settings_button_is_in_central_space_and_movable_in_customization_editor() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = com.example.ui.editor.LayoutEditorViewModel(app)
        val settingsControl = vm.draftProfile.value.controls.firstOrNull { it.type == com.example.core.model.ControlType.SETTINGS_BUTTON }
        assertNotNull(settingsControl)

        val id = settingsControl!!.id
        val initialX = settingsControl.xPercent
        val initialY = settingsControl.yPercent

        // Verify default position is in central space
        assertEquals(0.50f, initialX, 0.01f)
        assertEquals(0.48f, initialY, 0.01f)

        // Move settings button in customization editor
        vm.moveControlByDelta(id, 0.10f, 0.15f)
        val moved = vm.draftProfile.value.controls.first { it.id == id }
        assertEquals(initialX + 0.10f, moved.xPercent, 0.001f)
        assertEquals(initialY + 0.15f, moved.yPercent, 0.001f)
    }

    @Test
    fun reset_everything_to_default_restores_all_defaults() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = com.example.ui.gamepad.GamepadViewModel(app)

        // Modify active profile
        val modifiedProfile = vm.activeProfile.value.copy(
            name = "Modified Profile",
            backgroundBrightness = 0.2f
        )
        vm.selectProfile(modifiedProfile)

        // Execute reset everything to default
        vm.resetEverythingToDefault()

        // Assert active profile is restored to factory Xbox with central settings button
        val active = vm.activeProfile.value
        assertEquals("builtin_xbox", active.id)
        val settingsBtn = active.controls.firstOrNull { it.type == com.example.core.model.ControlType.SETTINGS_BUTTON }
        assertNotNull(settingsBtn)
        assertEquals(0.50f, settingsBtn!!.xPercent, 0.01f)
        assertEquals(0.48f, settingsBtn.yPercent, 0.01f)
    }

    @Test
    fun xbox_profile_contains_polished_view_menu_guide_controls() {
        val xbox = com.example.core.model.DefaultProfiles.XBOX
        val viewBtn = xbox.controls.firstOrNull { it.id == "select_btn" }
        val menuBtn = xbox.controls.firstOrNull { it.id == "start_btn" }
        val guideBtn = xbox.controls.firstOrNull { it.id == "xbox_guide_btn" }
        val actionCluster = xbox.controls.firstOrNull { it.id == "action_cluster" }

        assertNotNull(viewBtn)
        assertNotNull(menuBtn)
        assertNotNull(guideBtn)
        assertNotNull(actionCluster)

        assertEquals(com.example.core.model.ControlShape.CIRCLE, viewBtn!!.shape)
        assertEquals(com.example.core.model.ControlShape.CIRCLE, menuBtn!!.shape)
        assertEquals(com.example.core.model.ControlShape.CIRCLE, guideBtn!!.shape)
    }

    @Test
    fun battery_saver_mode_pauses_rgb_ticker_when_rgb_disabled_or_static() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = com.example.ui.gamepad.GamepadViewModel(app)

        vm.switchToXboxController()
        assertEquals(com.example.core.model.RgbEffectMode.STATIC, vm.activeProfile.value.rgbConfig.mode)
        assertEquals(0f, vm.rgbProgress.value, 0.001f)

        val disabled = vm.activeProfile.value.copy(
            rgbConfig = vm.activeProfile.value.rgbConfig.copy(isEnabled = false)
        )
        vm.selectProfile(disabled)
        assertEquals(0f, vm.rgbProgress.value, 0.001f)
    }

    @Test
    fun bluetooth_gamepad_manager_safety_and_lifecycle() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val btManager = com.example.data.bluetooth.BluetoothGamepadManager(app)

        // Initial state is Disabled
        assertEquals(com.example.data.bluetooth.BluetoothControllerState.Disabled, btManager.state.value)

        // Starting controller must NEVER crash with uncaught SecurityException
        btManager.startBluetoothController()

        // State is safely captured (PermissionRequired or Unsupported on test JVM)
        val currentState = btManager.state.value
        assertTrue(
            currentState is com.example.data.bluetooth.BluetoothControllerState.PermissionRequired ||
            currentState is com.example.data.bluetooth.BluetoothControllerState.Unsupported ||
            currentState is com.example.data.bluetooth.BluetoothControllerState.BluetoothDisabledOnDevice ||
            currentState is com.example.data.bluetooth.BluetoothControllerState.ReadyToPair
        )

        // Bonded devices list and autoConnect must execute safely without throwing exceptions
        val bonded = btManager.getBondedDevices()
        assertNotNull(bonded)

        val autoConnectResult = btManager.autoConnect("00:11:22:33:44:55")
        // In JVM test environment with no physical radio, autoConnect returns false without crashing
        assertFalse(autoConnectResult)

        // Stopping restores Disabled safely
        btManager.stop()
        assertEquals(com.example.data.bluetooth.BluetoothControllerState.Disabled, btManager.state.value)
    }

    @Test
    fun pc_wifi_ping_pong_rumble_and_disconnect_packets() {
        // 1. PING packet format
        val pingBytes = SpadPacketSerializer.createPingPacket(sequence = 77L, timestampMs = 123456L)
        assertEquals(PacketConstants.PACKET_SIZE_BYTES, pingBytes.size)
        val pingBuf = ByteBuffer.wrap(pingBytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(PacketConstants.MAGIC_HEADER, pingBuf.short)
        assertEquals(PacketConstants.PROTOCOL_VERSION, pingBuf.get())
        assertEquals(PacketConstants.FLAG_PING, pingBuf.get())
        assertEquals(77, pingBuf.int)
        assertEquals(123456, pingBuf.int)

        // 2. DISCONNECT packet format
        val discBytes = SpadPacketSerializer.createDisconnectPacket(sequence = 78L, timestampMs = 123500L)
        assertEquals(PacketConstants.PACKET_SIZE_BYTES, discBytes.size)
        val discBuf = ByteBuffer.wrap(discBytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(PacketConstants.MAGIC_HEADER, discBuf.short)
        assertEquals(PacketConstants.PROTOCOL_VERSION, discBuf.get())
        assertEquals(PacketConstants.FLAG_DISCONNECT, discBuf.get())

        // 3. PONG packet parsing (14 bytes matching PC receiver struct <HBBIIH)
        val pongBuf = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(PacketConstants.MAGIC_HEADER)
            .put(PacketConstants.PROTOCOL_VERSION)
            .put(PacketConstants.FLAG_PONG)
            .putInt(77)
            .putInt(123456)
            .putShort(1.toShort()) // Xbox 360 mode
        val parsedPong = SpadPacketSerializer.parsePongPacket(pongBuf.array())
        assertNotNull(parsedPong)
        assertEquals(77, parsedPong!!.sequence)
        assertEquals(123456, parsedPong.echoedTimestampLow32)
        assertEquals(1, parsedPong.driverModeCode)
        assertEquals("Xbox 360 Virtual Pad", SpadPacketSerializer.driverModeLabel(parsedPong.driverModeCode))
        assertEquals("DualShock 4 Virtual Pad", SpadPacketSerializer.driverModeLabel(2))
        assertEquals("Keyboard & Mouse Mode", SpadPacketSerializer.driverModeLabel(3))

        // 4. RUMBLE packet parsing (6 bytes matching PC receiver struct <HBBBB)
        val rumbleBuf = ByteBuffer.allocate(PacketConstants.RUMBLE_PACKET_SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(PacketConstants.MAGIC_HEADER)
            .put(PacketConstants.PROTOCOL_VERSION)
            .put(PacketConstants.FLAG_RUMBLE)
            .put(220.toByte())
            .put(140.toByte())
        val parsedRumble = SpadPacketSerializer.parseRumblePacket(rumbleBuf.array())
        assertNotNull(parsedRumble)
        assertEquals(220, parsedRumble!!.leftMotor)
        assertEquals(140, parsedRumble.rightMotor)

        // 5. Invalid packet rejection
        assertNull(SpadPacketSerializer.parsePongPacket(ByteArray(4)))
        assertNull(SpadPacketSerializer.parseRumblePacket(ByteArray(3)))
    }

    @Test
    fun consoles_dualshock_16bit_bitmask_and_json_schema() {
        val protocol = com.example.data.network.consoles.ConsoleSProtocol

        // Verify HELLO handshake JSON exact format
        assertEquals("""{"type":"HELLO","client":"S!pad","version":"1.0"}""", protocol.HELLO_PACKET_JSON)

        // Verify every individual DualShock button bit
        assertEquals(0x0001, protocol.packDualShockBitmask(setOf(GamepadButton.A)))          // Cross
        assertEquals(0x0002, protocol.packDualShockBitmask(setOf(GamepadButton.B)))          // Circle
        assertEquals(0x0004, protocol.packDualShockBitmask(setOf(GamepadButton.X)))          // Square
        assertEquals(0x0008, protocol.packDualShockBitmask(setOf(GamepadButton.Y)))          // Triangle
        assertEquals(0x0010, protocol.packDualShockBitmask(setOf(GamepadButton.L1)))         // L1
        assertEquals(0x0020, protocol.packDualShockBitmask(setOf(GamepadButton.R1)))         // R1
        assertEquals(0x0040, protocol.packDualShockBitmask(setOf(GamepadButton.START)))      // Options / Start
        assertEquals(0x0080, protocol.packDualShockBitmask(setOf(GamepadButton.SELECT)))     // Share / Select
        assertEquals(0x0100, protocol.packDualShockBitmask(setOf(GamepadButton.DPAD_UP)))    // D-Pad Up
        assertEquals(0x0200, protocol.packDualShockBitmask(setOf(GamepadButton.DPAD_DOWN)))  // D-Pad Down
        assertEquals(0x0400, protocol.packDualShockBitmask(setOf(GamepadButton.DPAD_LEFT)))  // D-Pad Left
        assertEquals(0x0800, protocol.packDualShockBitmask(setOf(GamepadButton.DPAD_RIGHT))) // D-Pad Right
        assertEquals(0x1000, protocol.packDualShockBitmask(setOf(GamepadButton.GUIDE)))      // PS Home

        // Verify combined buttons + analog sticks + triggers JSON payload
        val state = SpadInputState(
            pressedButtons = setOf(GamepadButton.A, GamepadButton.R1, GamepadButton.DPAD_UP, GamepadButton.GUIDE),
            leftStick = StickPosition(0.75f, -0.50f),
            rightStick = StickPosition(-0.25f, 1.0f),
            leftTrigger = 0.40f,
            rightTrigger = 0.95f
        )
        val json = JSONObject(protocol.buildInputJson(state))
        assertEquals("INPUT", json.getString("type"))
        assertEquals("SPAD", json.getString("source"))
        assertEquals(0x0001 or 0x0020 or 0x0100 or 0x1000, json.getInt("buttons"))
        assertEquals(0.75, json.getDouble("lx"), 0.001)
        assertEquals(-0.50, json.getDouble("ly"), 0.001)
        assertEquals(-0.25, json.getDouble("rx"), 0.001)
        assertEquals(1.0, json.getDouble("ry"), 0.001)
        assertEquals(0.40, json.getDouble("l2"), 0.001)
        assertEquals(0.95, json.getDouble("r2"), 0.001)
    }

    @Test
    fun consoles_qr_uri_and_manual_ip_pairing_parser() {
        val connector = com.example.data.network.consoles.ConsoleSConnector

        // 1. Full ConsoleS QR pairing URI
        val qrHost = connector.parsePairingInput(
            "consoles://pair?ip=192.168.1.42&udp=9090&ws=8765&name=Living%20Room%20TV"
        )
        assertNotNull(qrHost)
        assertEquals("192.168.1.42", qrHost!!.ipAddress)
        assertEquals(9090, qrHost.udpPort)
        assertEquals(8765, qrHost.wsPort)
        assertEquals("Living Room TV", qrHost.name)

        // 2. Manual IP:PORT
        val manualPortHost = connector.parsePairingInput("192.168.0.108:9191")
        assertNotNull(manualPortHost)
        assertEquals("192.168.0.108", manualPortHost!!.ipAddress)
        assertEquals(9191, manualPortHost.udpPort)
        assertEquals(8765, manualPortHost.wsPort)

        // 3. Plain IP (defaults to UDP 9090, WS 8765)
        val plainIpHost = connector.parsePairingInput("10.0.0.25")
        assertNotNull(plainIpHost)
        assertEquals("10.0.0.25", plainIpHost!!.ipAddress)
        assertEquals(9090, plainIpHost.udpPort)
        assertEquals(8765, plainIpHost.wsPort)

        // 4. Invalid strings rejected cleanly
        assertNull(connector.parsePairingInput(""))
        assertNull(connector.parsePairingInput("consoles://pair?udp=9090"))
        assertNull(connector.parsePairingInput("not a valid host"))
        assertNull(connector.parsePairingInput("192.168.1.10:99999"))
    }

    @Test
    fun consoles_connector_lifecycle_safety() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val consoleS = com.example.data.network.consoles.ConsoleSConnector(app)

        assertEquals(
            com.example.data.network.consoles.ConsoleSConnectionState.Disconnected,
            consoleS.connectionState.value
        )
        assertNull(consoleS.discoveredHost.value)

        // Safe discovery start/stop & close in Robolectric JVM
        consoleS.startDiscovery()
        consoleS.stopDiscovery()
        consoleS.disconnect()
        consoleS.close()
    }

    @Test
    fun consoles_dual_screen_launch_intent_parser() {
        // 1. Full Single-Phone Dual-Screen TV Mode intent from ConsoleS
        val fullIntent = android.content.Intent().apply {
            putExtra("AUTO_CONNECT_IP", "127.0.0.1")
            putExtra("AUTO_CONNECT_PORT", 9090)
            putExtra("AUTO_MODE", "CONSOLES")
        }
        val parsedFull = ConsoleSLaunchIntentParser.parse(fullIntent)
        assertNotNull(parsedFull)
        assertEquals("127.0.0.1", parsedFull!!.ip)
        assertEquals(9090, parsedFull.port)
        assertEquals("CONSOLES", parsedFull.mode)

        // 2. AUTO_MODE only defaults cleanly to 127.0.0.1:9090
        val modeOnlyIntent = android.content.Intent().apply {
            putExtra("AUTO_MODE", "CONSOLES")
        }
        val parsedModeOnly = ConsoleSLaunchIntentParser.parse(modeOnlyIntent)
        assertNotNull(parsedModeOnly)
        assertEquals("127.0.0.1", parsedModeOnly!!.ip)
        assertEquals(9090, parsedModeOnly.port)

        // 3. Explicit IP + custom port without AUTO_MODE still triggers ConsoleS auto-connect
        val ipOnlyIntent = android.content.Intent().apply {
            putExtra("AUTO_CONNECT_IP", " 192.168.1.50 ")
            putExtra("AUTO_CONNECT_PORT", 9191)
        }
        val parsedIpOnly = ConsoleSLaunchIntentParser.parse(ipOnlyIntent)
        assertNotNull(parsedIpOnly)
        assertEquals("192.168.1.50", parsedIpOnly!!.ip)
        assertEquals(9191, parsedIpOnly.port)

        // 4. Normal app launch intent without extras returns null
        assertNull(ConsoleSLaunchIntentParser.parse(android.content.Intent()))
        assertNull(ConsoleSLaunchIntentParser.parse(null))
    }

    @Test
    fun dual_screen_consoles_viewmodel_auto_connect_and_exit_flow() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = com.example.ui.gamepad.GamepadViewModel(app)

        // Start in default Xbox profile
        val initialProfileId = vm.activeProfile.value.id
        assertFalse(vm.isDualScreenConsoleSMode.value)

        // Enter Single-Phone Dual-Screen ConsoleS Mode
        vm.enterDualScreenConsoleSMode(ip = "127.0.0.1", port = 9090)

        assertTrue(vm.isDualScreenConsoleSMode.value)
        assertEquals("127.0.0.1", vm.dualScreenHostIp.value)
        assertEquals(com.example.ui.gamepad.ConnectionTargetMode.CONSOLES, vm.activeTargetMode.value)
        assertEquals(DefaultProfiles.CONSOLES_DUALSHOCK.id, vm.activeProfile.value.id)
        assertFalse(vm.consoleSIsScanning.value)

        // Exit Dual-Screen mode restores previous profile cleanly
        vm.exitDualScreenConsoleSMode()

        assertFalse(vm.isDualScreenConsoleSMode.value)
        assertEquals(initialProfileId, vm.activeProfile.value.id)
        assertEquals(
            com.example.data.network.consoles.ConsoleSConnectionState.Disconnected,
            vm.consoleSConnectionState.value
        )
    }

    @Test
    fun consoles_dualshock_profile_roundtrip_and_controls() {
        val ds = DefaultProfiles.CONSOLES_DUALSHOCK
        assertEquals("builtin_consoles_dualshock", ds.id)
        assertTrue(ds.controls.any { it.type == com.example.core.model.ControlType.ACTION_CLUSTER })
        assertTrue(ds.controls.any { it.type == com.example.core.model.ControlType.XBOX_GUIDE_BUTTON })
        assertTrue(ds.controls.any { it.type == com.example.core.model.ControlType.L2_TRIGGER })
        assertTrue(ds.controls.any { it.type == com.example.core.model.ControlType.R2_TRIGGER })

        val serialized = ProfileRepositoryImpl.serializeProfile(ds)
        val parsed = ProfileRepositoryImpl.parseProfileJson(serialized)
        assertNotNull(parsed)
        assertEquals(ds.name, parsed?.name)
        assertEquals(ds.controls.size, parsed?.controls?.size)
    }
}
