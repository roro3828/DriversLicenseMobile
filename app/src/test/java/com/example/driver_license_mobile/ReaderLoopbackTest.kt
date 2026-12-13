package com.example.driver_license_mobile

import com.example.driver_license_mobile.apdu.hexToBytes
import com.example.driver_license_mobile.apdu.toHex
import com.example.driver_license_mobile.card.CardException
import com.example.driver_license_mobile.card.KenmenPin
import com.example.driver_license_mobile.card.LicenseCardData
import com.example.driver_license_mobile.card.MynaLicenseReader
import com.example.driver_license_mobile.card.ReadRequest
import com.example.driver_license_mobile.hce.LoopbackTransport
import com.example.driver_license_mobile.hce.VirtualMynaCard
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 実カードの代わりに仮想カード（将来の HCE と同じ処理）と通信させる */
class ReaderLoopbackTest {
    private val data = TestData.cardData()

    @Test
    fun readsWithExtendedLength() {
        val t = LoopbackTransport(VirtualMynaCard(data), supportsExtendedLength = true)
        val r = MynaLicenseReader(t).read(ReadRequest("1234"))
        assertArrayEquals(data.licenseRecord, r.licenseRecord)
        assertArrayEquals(data.signatureRecord, r.signatureRecord)
        // 001B は拡張 Le 1 コマンドで読む
        assertTrue(t.log.any { it.first.toHex() == "00B00000000000" && it.second.size == 5845 + 2 })
    }

    @Test
    fun readsWithShortApdusOnly() {
        val t = LoopbackTransport(VirtualMynaCard(data), supportsExtendedLength = false)
        val r = MynaLicenseReader(t).read(ReadRequest("1234"))
        assertArrayEquals(data.licenseRecord, r.licenseRecord)
        assertArrayEquals(data.signatureRecord, r.signatureRecord)
    }

    @Test
    fun anyFourDigitPinIsAccepted() {
        for (pin in listOf("0000", "1234", "9999")) {
            val r = MynaLicenseReader(LoopbackTransport(VirtualMynaCard(data))).read(ReadRequest(pin))
            assertArrayEquals(data.licenseRecord, r.licenseRecord)
        }
    }

    @Test
    fun cardPinSettingIsAlwaysReportedAsSet() {
        // 元カードが「PINを設定しない」でも、HCE では C1 01 01 を返す（リーダに **** を送らせない）
        val src = LicenseCardData(0, "C1 01 00".hexToBytes(), data.licenseRecord, data.signatureRecord)
        val r = MynaLicenseReader(LoopbackTransport(VirtualMynaCard(src))).read(ReadRequest("1234"))
        assertEquals("C10101", r.pinSetting.toHex())
    }

    @Test
    fun kenmenApIsSelectOnly() {
        // 券面事項入力補助AP は SELECT だけ。暗証番号の EF を選べないので氏名等は読めない
        try {
            MynaLicenseReader(LoopbackTransport(VirtualMynaCard(data)))
                .read(ReadRequest("1234", KenmenPin.InputHelper("1234"))); fail()
        } catch (e: CardException.Status) {
            assertEquals(0x6A82, e.sw)
        }
    }

    @Test
    fun noStoredData() {
        try {
            MynaLicenseReader(LoopbackTransport(VirtualMynaCard(null))).read(ReadRequest("1234")); fail()
        } catch (_: CardException.NoLicenseApplet) {
        }
    }

    @Test
    fun notALicenseCard() {
        val card = object : com.example.driver_license_mobile.hce.ApduProcessor {
            override fun process(command: ByteArray) = byteArrayOf(0x6A, 0x82.toByte())
            override fun reset() {}
        }
        try {
            MynaLicenseReader(LoopbackTransport(card)).read(ReadRequest("1234")); fail()
        } catch (_: CardException.NotMynaCard) {
        }
    }
}
