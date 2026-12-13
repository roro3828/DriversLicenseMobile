package com.example.driver_license_mobile

import com.example.driver_license_mobile.apdu.hexToBytes
import com.example.driver_license_mobile.card.LicenseCardDataCodec
import com.example.driver_license_mobile.model.DriverLicense
import com.example.driver_license_mobile.model.EraDate
import com.example.driver_license_mobile.model.Jp2Info
import com.example.driver_license_mobile.model.JisText
import com.example.driver_license_mobile.model.LicenseCategory
import com.example.driver_license_mobile.model.LicenseSignatureRecord
import com.example.driver_license_mobile.tlv.LicenseTlv
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class LicenseParseTest {
    @Test
    fun jisX0208() {
        assertEquals("その他", JisText.decodeJisX0208("24 3D 24 4E 42 3E".hexToBytes()))
        assertEquals("眼鏡等", JisText.decodeJisX0208("34 63 36 40 45 79".hexToBytes()))
        assertArrayEquals("34 63 36 40 45 79".hexToBytes(), JisText.encodeJisX0208("眼鏡等"))
    }

    @Test
    fun eraDate() {
        val d = EraDate.parse("5110120".toByteArray())!!
        assertEquals(LocalDate.of(2029, 1, 20), d.toLocalDate())
        assertEquals(LocalDate.of(2023, 9, 15), EraDate.parse("5050915".toByteArray())!!.toLocalDate())
        assertEquals(LocalDate.of(1989, 1, 8), EraDate.parse("4010108".toByteArray())!!.toLocalDate())
    }

    @Test
    fun twoByteTags() {
        val b = LicenseTlv.encode(listOf(0xC2 to ByteArray(0), 0x107 to ByteArray(2000) { 1 }), padTo = 2100)
        // 0x107 は "01 07 82 07 D0"
        assertEquals("010782 07D0".replace(" ", ""), b.copyOfRange(2, 7).joinToString("") { "%02X".format(it) })
        val t = LicenseTlv.parse(b)
        assertEquals(listOf(0xC2, 0x107), t.map { it.tag })
        assertEquals(2000, t[1].length)
    }

    @Test
    fun parseLicense() {
        val rec = TestData.licenseRecord()
        assertEquals(5845, rec.size)
        val l = DriverLicense.parse(rec)
        assertEquals("その他", l.colorClass)
        assertEquals("ブルー（その他）", l.colorLabel)
        assertEquals(LocalDate.of(2029, 1, 20), l.expiry!!.toLocalDate())
        assertEquals(listOf("眼鏡等"), l.conditions)
        assertEquals("123456789012", l.licenseNumber)
        assertEquals(LocalDate.of(2023, 9, 15), l.issuedOther!!.toLocalDate())
        assertEquals(listOf(LicenseCategory.FUTSU), l.categories)
        assertEquals(2000, l.photoJp2!!.size)
        assertEquals(Jp2Info(384, 480, 1), Jp2Info.parse(l.photoJp2!!))
        // 全タグが順に並ぶ
        assertEquals((0xC2..0x107).toList(), l.fields.map { it.tag })
    }

    @Test
    fun parseSignatureRecord() {
        val s = LicenseSignatureRecord.parse(TestData.signatureRecord())
        assertEquals(256, s.signature.size)
        assertEquals("3330303030313037", s.serialNumber)
        assertArrayEquals(TestData.AICHI_SKI, s.subjectKeyIdentifier)
        assertEquals(true, s.subject!!.startsWith("CN=Aichi PPSC"))
    }

    @Test
    fun codecRoundTrip() {
        val d = TestData.cardData()
        val back = LicenseCardDataCodec.decode(LicenseCardDataCodec.encode(d))
        assertArrayEquals(d.licenseRecord, back.licenseRecord)
        assertArrayEquals(d.signatureRecord, back.signatureRecord)
        assertArrayEquals(d.pinSetting, back.pinSetting)
        assertEquals(null, back.kenmen)
    }
}
