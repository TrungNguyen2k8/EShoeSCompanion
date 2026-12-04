package com.eshoes.companion.sensors

import com.eshoes.companion.model.ShoeLightMode
import java.util.UUID

/**
 * Decoded 3-byte hardware state notification received from the E-ShoeS ESP32 GATT server.
 */
data class BleShoeStatePacket(
    val lightMode: ShoeLightMode,
    val sosActive: Boolean,
    val batteryPercent: Int
)

/**
 * Shared binary BLE GATT protocol contract between the E-ShoeS Companion Android app
 * and the E-ShoeS ESP32 firmware.
 *
 * Service UUID:      6E400001-B5A3-F393-E0A9-E50E24DCCA9E
 * Command Char UUID: 6E400002-B5A3-F393-E0A9-E50E24DCCA9E (Phone -> ESP32, Write / Write NR)
 * State Char UUID:   6E400003-B5A3-F393-E0A9-E50E24DCCA9E (ESP32 -> Phone, Read / Notify)
 * CCCD UUID:         00002902-0000-1000-8000-00805F9B34FB
 */
object BleProtocol {

    const val DEVICE_NAME: String = "E-ShoeS"

    val SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    val COMMAND_CHAR_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
    val STATE_CHAR_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

    const val CMD_SET_LIGHT_MODE: Byte = 0x01
    const val CMD_SET_SOS: Byte = 0x02
    const val CMD_REQUEST_SYNC: Byte = 0x03

    const val MODE_OFF: Byte = 0x00
    const val MODE_FRONT_LIGHT: Byte = 0x01
    const val MODE_RGB_360: Byte = 0x02
    const val MODE_NIGHT_FLASH: Byte = 0x03
    const val MODE_SOS_FLASH: Byte = 0x04

    const val SOS_INACTIVE: Byte = 0x00
    const val SOS_ACTIVE: Byte = 0x01

    /**
     * Encodes a 2-byte LED mode command `[0x01, mode]` for non-SOS light modes, or delegates
     * to `[0x02, 0x01]` when [ShoeLightMode.SOS_FLASH] is requested.
     */
    fun encodeLightModeCommand(mode: ShoeLightMode): ByteArray = when (mode) {
        ShoeLightMode.OFF -> byteArrayOf(CMD_SET_LIGHT_MODE, MODE_OFF)
        ShoeLightMode.FRONT_LIGHT -> byteArrayOf(CMD_SET_LIGHT_MODE, MODE_FRONT_LIGHT)
        ShoeLightMode.RGB_360 -> byteArrayOf(CMD_SET_LIGHT_MODE, MODE_RGB_360)
        ShoeLightMode.NIGHT_FLASH -> byteArrayOf(CMD_SET_LIGHT_MODE, MODE_NIGHT_FLASH)
        ShoeLightMode.SOS_FLASH -> encodeSosCommand(active = true)
    }

    /**
     * Encodes a 2-byte SOS control command `[0x02, sos]` (`1` = start SOS, `0` = cancel SOS).
     */
    fun encodeSosCommand(active: Boolean): ByteArray =
        byteArrayOf(CMD_SET_SOS, if (active) SOS_ACTIVE else SOS_INACTIVE)

    /**
     * Encodes a 2-byte state sync request `[0x03, 0x00]` prompting the ESP32 to notify
     * its latest `[mode, sos, battery]` state immediately.
     */
    fun encodeSyncRequestCommand(): ByteArray = byteArrayOf(CMD_REQUEST_SYNC, 0x00)

    /**
     * Decodes a 3-byte hardware state notification `[mode(0..4), sos(0/1), battery(0..100)]`.
     * Returns `null` if [bytes] is null, shorter than 3 bytes, or contains invalid enum values.
     */
    fun decodeStatePacket(bytes: ByteArray?): BleShoeStatePacket? {
        if (bytes == null || bytes.size < 3) return null

        val modeCode = bytes[0].toInt() and 0xFF
        val sosCode = bytes[1].toInt() and 0xFF
        val batteryRaw = bytes[2].toInt() and 0xFF

        val lightMode = when (modeCode) {
            0 -> ShoeLightMode.OFF
            1 -> ShoeLightMode.FRONT_LIGHT
            2 -> ShoeLightMode.RGB_360
            3 -> ShoeLightMode.NIGHT_FLASH
            4 -> ShoeLightMode.SOS_FLASH
            else -> return null
        }

        val sosActive = when (sosCode) {
            0 -> false
            1 -> true
            else -> return null
        }

        val batteryPercent = batteryRaw.coerceIn(0, 100)
        return BleShoeStatePacket(
            lightMode = lightMode,
            sosActive = sosActive,
            batteryPercent = batteryPercent
        )
    }
}
