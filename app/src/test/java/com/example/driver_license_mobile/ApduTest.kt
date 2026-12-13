package com.example.driver_license_mobile

import com.example.driver_license_mobile.apdu.CommandApdu
import com.example.driver_license_mobile.apdu.hexToBytes
import com.example.driver_license_mobile.apdu.toHex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApduTest {
    @Test
    fun encodesCommandsSeenInTrace() {
        // docs/driver.md の通信例
        assertEquals(
            "00A4040C10A0000002310600000000000000000000",
            CommandApdu(0x00, 0xA4, 0x04, 0x0C, "A0000002310600000000000000000000".hexToBytes()).encode().toHex(),
        )
        assertEquals("00B0000000", CommandApdu(0x00, 0xB0, 0, 0, ne = 256).encode().toHex())
        assertEquals("00B00000000000", CommandApdu(0x00, 0xB0, 0, 0, ne = 65536).encode().toHex())
        assertEquals("0020008004" + "31323334", CommandApdu(0x00, 0x20, 0, 0x80, "1234".toByteArray()).encode().toHex())
    }

    @Test
    fun parseRoundTrip() {
        val cases = listOf(
            CommandApdu(0, 0x20, 0, 0x80),
            CommandApdu(0, 0xB0, 0, 0, ne = 256),
            CommandApdu(0, 0xB0, 0, 0, ne = 65536),
            CommandApdu(0, 0xA4, 2, 0x0C, byteArrayOf(0, 0x1B)),
            CommandApdu(0x80, 0x2A, 0, 0, ByteArray(51), ne = 256),
            CommandApdu(0, 0xD6, 0, 0, ByteArray(300), ne = 1000),
        )
        for (c in cases) {
            val p = CommandApdu.parse(c.encode())
            assertEquals(c.encode().toHex(), p.encode().toHex())
        }
        assertNull(CommandApdu.parse(CommandApdu(0, 0x20, 0, 0x80).encode()).ne)
    }
}
