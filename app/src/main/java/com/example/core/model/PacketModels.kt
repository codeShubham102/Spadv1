package com.example.core.model

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject

object PacketConstants {
    const val PROTOCOL_VERSION: Byte = 1
    const val MAGIC_HEADER: Short = 0x5350.toShort() // "SP"
    const val PACKET_SIZE_BYTES = 24
    const val RUMBLE_PACKET_SIZE_BYTES = 6

    const val FLAG_INPUT: Byte = 0x00
    const val FLAG_PING: Byte = 0x01
    const val FLAG_PONG: Byte = 0x02
    const val FLAG_RUMBLE: Byte = 0x03
    const val FLAG_DISCONNECT: Byte = 0x04

    const val DEFAULT_PC_PORT = 5150
    const val DISCOVERY_PORT = 5151
    const val DISCOVERY_PROBE = "SPAD_DISCOVER_V2"
}

data class PcRumbleEvent(
    val leftMotor: Int,  // 0..255 (heavy low-frequency motor)
    val rightMotor: Int  // 0..255 (light high-frequency motor)
)

data class PcPongPacket(
    val sequence: Int,
    val echoedTimestampLow32: Int,
    val driverModeCode: Int
)

object SpadPacketSerializer {

    /**
     * Serializes SpadInputState to documented JSON format.
     */
    fun toJson(state: SpadInputState): String {
        val root = JSONObject()
        root.put("version", PacketConstants.PROTOCOL_VERSION.toInt())
        root.put("sequence", state.sequenceNumber)
        root.put("timestamp", state.timestampMs)

        val buttons = JSONObject()
        buttons.put("a", state.isButtonPressed(GamepadButton.A))
        buttons.put("b", state.isButtonPressed(GamepadButton.B))
        buttons.put("x", state.isButtonPressed(GamepadButton.X))
        buttons.put("y", state.isButtonPressed(GamepadButton.Y))
        buttons.put("dpadUp", state.isButtonPressed(GamepadButton.DPAD_UP))
        buttons.put("dpadDown", state.isButtonPressed(GamepadButton.DPAD_DOWN))
        buttons.put("dpadLeft", state.isButtonPressed(GamepadButton.DPAD_LEFT))
        buttons.put("dpadRight", state.isButtonPressed(GamepadButton.DPAD_RIGHT))
        buttons.put("l1", state.isButtonPressed(GamepadButton.L1))
        buttons.put("r1", state.isButtonPressed(GamepadButton.R1))
        buttons.put("l2", state.leftTrigger.toDouble())
        buttons.put("r2", state.rightTrigger.toDouble())
        buttons.put("start", state.isButtonPressed(GamepadButton.START))
        buttons.put("select", state.isButtonPressed(GamepadButton.SELECT))
        buttons.put("l3", state.isButtonPressed(GamepadButton.L3))
        buttons.put("r3", state.isButtonPressed(GamepadButton.R3))
        buttons.put("guide", state.isButtonPressed(GamepadButton.GUIDE))
        root.put("buttons", buttons)

        val analog = JSONObject()
        val leftStick = JSONObject()
        leftStick.put("x", state.leftStick.x.toDouble())
        leftStick.put("y", state.leftStick.y.toDouble())
        analog.put("leftStick", leftStick)

        val rightStick = JSONObject()
        rightStick.put("x", state.rightStick.x.toDouble())
        rightStick.put("y", state.rightStick.y.toDouble())
        analog.put("rightStick", rightStick)

        root.put("analog", analog)
        return root.toString()
    }

    /**
     * Serializes SpadInputState to high-performance 24-byte binary packet for UDP PC streaming.
     */
    fun toBinary(state: SpadInputState, flags: Byte = PacketConstants.FLAG_INPUT): ByteArray {
        val buffer = ByteBuffer.allocate(PacketConstants.PACKET_SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)

        // 0..1 Magic Header: 0x5350
        buffer.putShort(PacketConstants.MAGIC_HEADER)
        // 2 Protocol Version: 1
        buffer.put(PacketConstants.PROTOCOL_VERSION)
        // 3 Flags (0 = standard input, 1 = ping, 4 = disconnect)
        buffer.put(flags)
        // 4..7 Sequence Number
        buffer.putInt((state.sequenceNumber and 0xFFFFFFFFL).toInt())
        // 8..11 Timestamp (relative lower 32 bits)
        buffer.putInt((state.timestampMs and 0xFFFFFFFFL).toInt())

        // 12..13 Button Bitmask (16-bit)
        var bitmask = 0
        if (state.isButtonPressed(GamepadButton.A)) bitmask = bitmask or (1 shl 0)
        if (state.isButtonPressed(GamepadButton.B)) bitmask = bitmask or (1 shl 1)
        if (state.isButtonPressed(GamepadButton.X)) bitmask = bitmask or (1 shl 2)
        if (state.isButtonPressed(GamepadButton.Y)) bitmask = bitmask or (1 shl 3)
        if (state.isButtonPressed(GamepadButton.DPAD_UP)) bitmask = bitmask or (1 shl 4)
        if (state.isButtonPressed(GamepadButton.DPAD_DOWN)) bitmask = bitmask or (1 shl 5)
        if (state.isButtonPressed(GamepadButton.DPAD_LEFT)) bitmask = bitmask or (1 shl 6)
        if (state.isButtonPressed(GamepadButton.DPAD_RIGHT)) bitmask = bitmask or (1 shl 7)
        if (state.isButtonPressed(GamepadButton.L1)) bitmask = bitmask or (1 shl 8)
        if (state.isButtonPressed(GamepadButton.R1)) bitmask = bitmask or (1 shl 9)
        if (state.isButtonPressed(GamepadButton.START)) bitmask = bitmask or (1 shl 10)
        if (state.isButtonPressed(GamepadButton.SELECT)) bitmask = bitmask or (1 shl 11)
        if (state.isButtonPressed(GamepadButton.L3)) bitmask = bitmask or (1 shl 12)
        if (state.isButtonPressed(GamepadButton.R3)) bitmask = bitmask or (1 shl 13)
        if (state.isButtonPressed(GamepadButton.GUIDE)) bitmask = bitmask or (1 shl 14)
        buffer.putShort(bitmask.toShort())

        // 14..15 Left Stick X: int16 [-32768, 32767]
        buffer.putShort((state.leftStick.x.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        // 16..17 Left Stick Y: int16 [-32768, 32767]
        buffer.putShort((state.leftStick.y.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        // 18..19 Right Stick X: int16 [-32768, 32767]
        buffer.putShort((state.rightStick.x.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        // 20..21 Right Stick Y: int16 [-32768, 32767]
        buffer.putShort((state.rightStick.y.coerceIn(-1f, 1f) * 32767f).toInt().toShort())

        // 22 Trigger L2: uint8 [0, 255]
        buffer.put((state.leftTrigger.coerceIn(0f, 1f) * 255f).toInt().toByte())
        // 23 Trigger R2: uint8 [0, 255]
        buffer.put((state.rightTrigger.coerceIn(0f, 1f) * 255f).toInt().toByte())

        return buffer.array()
    }

    /**
     * Builds a 24-byte PING / handshake packet carrying a timestamp for RTT measurement.
     */
    fun createPingPacket(sequence: Long, timestampMs: Long): ByteArray {
        return toBinary(
            SpadInputState(sequenceNumber = sequence, timestampMs = timestampMs),
            flags = PacketConstants.FLAG_PING
        )
    }

    /**
     * Builds a 24-byte clean DISCONNECT packet so the PC receiver resets controls immediately.
     */
    fun createDisconnectPacket(sequence: Long, timestampMs: Long): ByteArray {
        return toBinary(
            SpadInputState(sequenceNumber = sequence, timestampMs = timestampMs),
            flags = PacketConstants.FLAG_DISCONNECT
        )
    }

    /**
     * Parses a PONG packet returned by the PC receiver (at least 14 bytes).
     */
    fun parsePongPacket(data: ByteArray, length: Int = data.size): PcPongPacket? {
        if (length < 14 || data.size < 14) return null
        val buffer = ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buffer.short
        val version = buffer.get()
        val flags = buffer.get()
        if (magic != PacketConstants.MAGIC_HEADER || version != PacketConstants.PROTOCOL_VERSION || flags != PacketConstants.FLAG_PONG) {
            return null
        }
        val seq = buffer.int
        val echoedTs = buffer.int
        val modeCode = buffer.short.toInt() and 0xFFFF
        return PcPongPacket(seq, echoedTs, modeCode)
    }

    /**
     * Parses a 6-byte RUMBLE feedback packet sent by the PC receiver when a PC game triggers vibration.
     */
    fun parseRumblePacket(data: ByteArray, length: Int = data.size): PcRumbleEvent? {
        if (length < PacketConstants.RUMBLE_PACKET_SIZE_BYTES || data.size < PacketConstants.RUMBLE_PACKET_SIZE_BYTES) {
            return null
        }
        val buffer = ByteBuffer.wrap(data, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buffer.short
        val version = buffer.get()
        val flags = buffer.get()
        if (magic != PacketConstants.MAGIC_HEADER || version != PacketConstants.PROTOCOL_VERSION || flags != PacketConstants.FLAG_RUMBLE) {
            return null
        }
        val left = buffer.get().toInt() and 0xFF
        val right = buffer.get().toInt() and 0xFF
        return PcRumbleEvent(leftMotor = left, rightMotor = right)
    }

    fun driverModeLabel(modeCode: Int): String = when (modeCode) {
        1 -> "Xbox 360 Virtual Pad"
        2 -> "DualShock 4 Virtual Pad"
        3 -> "Keyboard & Mouse Mode"
        4 -> "Linux uinput Gamepad"
        else -> "Diagnostic Mode"
    }
}
