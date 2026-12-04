package com.eshoes.companion

import com.eshoes.companion.model.ShoeLightMode
import com.eshoes.companion.sensors.BleProtocol
import com.eshoes.companion.sensors.BleShoeStatePacket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BleProtocolTest {

    @Test
    fun gattUuidsAndDeviceName_matchEsp32FirmwareContractExactly() {
        assertEquals("E-ShoeS", BleProtocol.DEVICE_NAME)
        assertEquals(
            "6e400001-b5a3-f393-e0a9-e50e24dcca9e",
            BleProtocol.SERVICE_UUID.toString()
        )
        assertEquals(
            "6e400002-b5a3-f393-e0a9-e50e24dcca9e",
            BleProtocol.COMMAND_CHAR_UUID.toString()
        )
        assertEquals(
            "6e400003-b5a3-f393-e0a9-e50e24dcca9e",
            BleProtocol.STATE_CHAR_UUID.toString()
        )
        assertEquals(
            "00002902-0000-1000-8000-00805f9b34fb",
            BleProtocol.CCCD_UUID.toString()
        )
    }

    @Test
    fun encodeLightModeCommand_encodesAllModesMatchingFirmwareBytes() {
        assertArrayEquals(
            byteArrayOf(0x01, 0x00),
            BleProtocol.encodeLightModeCommand(ShoeLightMode.OFF)
        )
        assertArrayEquals(
            byteArrayOf(0x01, 0x01),
            BleProtocol.encodeLightModeCommand(ShoeLightMode.FRONT_LIGHT)
        )
        assertArrayEquals(
            byteArrayOf(0x01, 0x02),
            BleProtocol.encodeLightModeCommand(ShoeLightMode.RGB_360)
        )
        assertArrayEquals(
            byteArrayOf(0x01, 0x03),
            BleProtocol.encodeLightModeCommand(ShoeLightMode.NIGHT_FLASH)
        )
        // Requesting SOS_FLASH encodes the SOS activation command [0x02, 0x01]
        assertArrayEquals(
            byteArrayOf(0x02, 0x01),
            BleProtocol.encodeLightModeCommand(ShoeLightMode.SOS_FLASH)
        )
    }

    @Test
    fun encodeSosAndSyncCommands_produceExactTwoBytePayloads() {
        assertArrayEquals(byteArrayOf(0x02, 0x01), BleProtocol.encodeSosCommand(active = true))
        assertArrayEquals(byteArrayOf(0x02, 0x00), BleProtocol.encodeSosCommand(active = false))
        assertArrayEquals(byteArrayOf(0x03, 0x00), BleProtocol.encodeSyncRequestCommand())
    }

    @Test
    fun decodeStatePacket_decodesAllFiveLightModesSosFlagAndClampsBattery() {
        assertEquals(
            BleShoeStatePacket(ShoeLightMode.OFF, sosActive = false, batteryPercent = 95),
            BleProtocol.decodeStatePacket(byteArrayOf(0x00, 0x00, 95))
        )
        assertEquals(
            BleShoeStatePacket(ShoeLightMode.FRONT_LIGHT, sosActive = false, batteryPercent = 88),
            BleProtocol.decodeStatePacket(byteArrayOf(0x01, 0x00, 88))
        )
        assertEquals(
            BleShoeStatePacket(ShoeLightMode.RGB_360, sosActive = false, batteryPercent = 100),
            BleProtocol.decodeStatePacket(byteArrayOf(0x02, 0x00, 100))
        )
        assertEquals(
            BleShoeStatePacket(ShoeLightMode.NIGHT_FLASH, sosActive = false, batteryPercent = 0),
            BleProtocol.decodeStatePacket(byteArrayOf(0x03, 0x00, 0))
        )
        assertEquals(
            BleShoeStatePacket(ShoeLightMode.SOS_FLASH, sosActive = true, batteryPercent = 95),
            BleProtocol.decodeStatePacket(byteArrayOf(0x04, 0x01, 95))
        )
        // Unsigned byte values > 100 (e.g. 150, 255) clamp cleanly to 100%
        assertEquals(
            BleShoeStatePacket(ShoeLightMode.FRONT_LIGHT, sosActive = false, batteryPercent = 100),
            BleProtocol.decodeStatePacket(byteArrayOf(0x01, 0x00, 150.toByte()))
        )
        assertEquals(
            BleShoeStatePacket(ShoeLightMode.RGB_360, sosActive = false, batteryPercent = 100),
            BleProtocol.decodeStatePacket(byteArrayOf(0x02, 0x00, 0xFF.toByte()))
        )
        // Extra trailing bytes are tolerated forward-compatibly
        assertEquals(
            BleShoeStatePacket(ShoeLightMode.NIGHT_FLASH, sosActive = false, batteryPercent = 72),
            BleProtocol.decodeStatePacket(byteArrayOf(0x03, 0x00, 72, 0x55))
        )
    }

    @Test
    fun decodeStatePacket_returnsNullForNullShortOrInvalidPackets() {
        assertNull(BleProtocol.decodeStatePacket(null))
        assertNull(BleProtocol.decodeStatePacket(byteArrayOf()))
        assertNull(BleProtocol.decodeStatePacket(byteArrayOf(0x01)))
        assertNull(BleProtocol.decodeStatePacket(byteArrayOf(0x01, 0x00)))
        // Invalid light mode codes
        assertNull(BleProtocol.decodeStatePacket(byteArrayOf(0x05, 0x00, 90)))
        assertNull(BleProtocol.decodeStatePacket(byteArrayOf(0xFF.toByte(), 0x00, 90)))
        // Invalid SOS flag values
        assertNull(BleProtocol.decodeStatePacket(byteArrayOf(0x01, 0x02, 90)))
        assertNull(BleProtocol.decodeStatePacket(byteArrayOf(0x04, 0xFF.toByte(), 90)))
    }
}
