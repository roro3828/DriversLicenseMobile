package com.example.driver_license_mobile

import com.example.driver_license_mobile.apdu.hexToBytes
import com.example.driver_license_mobile.apdu.toHex
import com.example.driver_license_mobile.card.LicenseEf
import com.example.driver_license_mobile.card.LicenseImport
import com.example.driver_license_mobile.hce.VirtualMynaCard
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** エクスポートしたバイナリの取り込み（[LicenseImport]）と、取り込んだデータの HCE 応答を確認する */
class LicenseImportTest {
    @Test
    fun fitPadsTailWithZero() {
        val fitted = LicenseImport.fit(byteArrayOf(1, 2, 3), 5)
        assertArrayEquals(byteArrayOf(1, 2, 3, 0, 0), fitted)
    }

    @Test
    fun fitKeepsExactSize() {
        val exact = ByteArray(584) { 7 }
        assertArrayEquals(exact, LicenseImport.fit(exact, 584))
    }

    @Test
    fun fitRejectsTooLarge() {
        assertThrows(IllegalArgumentException::class.java) {
            LicenseImport.fit(ByteArray(5846), LicenseEf.LICENSE_SIZE)
        }
    }

    @Test
    fun withLicensePadsAndFillsSignature() {
        val d = LicenseImport.withLicense(current = null, license = byteArrayOf(0x11, 0x22), now = 123L)
        assertEquals(123L, d.readAtEpochMillis)
        assertEquals(LicenseEf.LICENSE_SIZE, d.licenseRecord.size)
        assertEquals("1122", d.licenseRecord.copyOf(2).toHex())
        assertTrue(d.licenseRecord.drop(2).all { it.toInt() == 0 })
        // 署名は無いので 584 バイトの 0、暗証番号設定は C1 01 01
        assertEquals(LicenseEf.SIGNATURE_SIZE, d.signatureRecord.size)
        assertTrue(d.signatureRecord.all { it.toInt() == 0 })
        assertEquals("C10101", d.pinSetting.toHex())
        assertNull(d.kenmen)
    }

    @Test
    fun eachImportKeepsTheOtherPart() {
        val base = TestData.cardData()
        // 署名だけ取り込む → 免許情報と券面は元のまま
        val afterSig = LicenseImport.withSignature(base, ByteArray(584) { 0x5A }, now = 1L)
        assertArrayEquals(base.licenseRecord, afterSig.licenseRecord)
        assertArrayEquals(base.kenmen?.attributes, afterSig.kenmen?.attributes)
        assertTrue(afterSig.signatureRecord.all { it.toInt() == 0x5A })
        // 免許情報だけ取り込む → 署名は元のまま
        val afterLic = LicenseImport.withLicense(base, ByteArray(100) { 1 }, now = 2L)
        assertArrayEquals(base.signatureRecord, afterLic.signatureRecord)
        assertEquals(LicenseEf.LICENSE_SIZE, afterLic.licenseRecord.size)
    }

    /** 短い（かつ解釈できない）データを取り込んでも、HCE は EF サイズまで 0 で埋めて応答する */
    @Test
    fun hceServesZeroPaddedImport() {
        val d = LicenseImport.withLicense(current = null, license = byteArrayOf(0xAB.toByte(), 0xCD.toByte()), now = 0L)
        val card = VirtualMynaCard(d)
        fun send(a: String) = card.process(a.hexToBytes())
        fun sw(a: String) = send(a).let { it.copyOfRange(it.size - 2, it.size).toHex() }

        assertEquals("9000", sw("00 A4 04 0C 10 A0 00 00 02 31 06 00 00 00 00 00 00 00 00 00 00"))
        assertEquals("9000", sw("00 A4 02 0C 02 00 06"))
        assertEquals("9000", sw("00 20 00 80 04 31 32 33 34"))
        assertEquals("9000", sw("00 A4 02 0C 02 00 1B"))
        // 001B は 5845 バイト、先頭だけ取り込んだ値で残りは 0
        val lic = send("00 B0 00 00 00 00 00")
        assertEquals(LicenseEf.LICENSE_SIZE + 2, lic.size)
        assertEquals("ABCD", lic.copyOf(2).toHex())
        assertTrue(lic.copyOfRange(2, LicenseEf.LICENSE_SIZE).all { it.toInt() == 0 })
        // 001C は取り込んでいないので 584 バイトの 0
        assertEquals("9000", sw("00 A4 02 0C 02 00 1C"))
        val sig = send("00 B0 00 00 00 00 00")
        assertEquals(LicenseEf.SIGNATURE_SIZE + 2, sig.size)
        assertTrue(sig.copyOf(LicenseEf.SIGNATURE_SIZE).all { it.toInt() == 0 })
    }
}
