package com.example.driver_license_mobile

import com.example.driver_license_mobile.apdu.toHex
import com.example.driver_license_mobile.card.CardException
import com.example.driver_license_mobile.card.KenmenPin
import com.example.driver_license_mobile.card.KenmenRawData
import com.example.driver_license_mobile.card.LicenseCardData
import com.example.driver_license_mobile.card.MynaLicenseReader
import com.example.driver_license_mobile.card.ReadRequest
import com.example.driver_license_mobile.hce.LoopbackTransport
import com.example.driver_license_mobile.hce.VirtualMynaCard
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 実カードの代わりに仮想カード（将来の HCE と同じ処理）と通信させる */
class ReaderLoopbackTest {
    private val data = TestData.cardData()

    @Test
    fun readsWithExtendedLength() {
        val t = LoopbackTransport(VirtualMynaCard(data, pin = "1234"), supportsExtendedLength = true)
        val r = MynaLicenseReader(t).read(ReadRequest("1234"))
        assertArrayEquals(data.licenseRecord, r.licenseRecord)
        assertArrayEquals(data.signatureRecord, r.signatureRecord)
        // 001B は拡張 Le 1 コマンドで読む
        assertTrue(t.log.any { it.first.toHex() == "00B00000000000" && it.second.size == 5845 + 2 })
    }

    @Test
    fun readsWithShortApdusOnly() {
        val t = LoopbackTransport(VirtualMynaCard(data, pin = "1234"), supportsExtendedLength = false)
        val r = MynaLicenseReader(t).read(ReadRequest("1234"))
        assertArrayEquals(data.licenseRecord, r.licenseRecord)
        assertArrayEquals(data.signatureRecord, r.signatureRecord)
    }

    @Test
    fun defaultPinWhenPinNotSet() {
        val card = VirtualMynaCard(data, pin = null)
        val r = MynaLicenseReader(LoopbackTransport(card)).read(ReadRequest("0000"))
        assertArrayEquals(data.licenseRecord, r.licenseRecord)
    }

    @Test
    fun wrongPinReportsRemainingAndGuardStopsAt3() {
        val card = VirtualMynaCard(data, pin = "1234")
        val reader = MynaLicenseReader(LoopbackTransport(card))
        for (expected in 9 downTo 3) {
            try {
                reader.read(ReadRequest("9999")); fail()
            } catch (e: CardException.WrongPin) {
                assertEquals(expected, e.remaining)
            }
        }
        // 残り3回 → 照合しない（正しい PIN でも）
        try {
            reader.read(ReadRequest("1234")); fail()
        } catch (e: CardException.RetryGuard) {
            assertEquals(3, e.remaining)
        }
    }

    @Test
    fun readsKenmenAttributesWithoutCardAuth() {
        val kenmen = KenmenRawData(
            attributes = TestData.ber(0xFF20, TestData.ber(0xDF22, "テスト 太郎".toByteArray())),
            attributeSignature = null, caPublicKey = null, cardPublicKey = null,
            challengeDigestInfo = null, challengeSignature = null,
        )
        val src = LicenseCardData(0, data.pinSetting, data.licenseRecord, data.signatureRecord, kenmen)
        val r = MynaLicenseReader(LoopbackTransport(VirtualMynaCard(src, pin = "1234")))
            .read(ReadRequest("1234", KenmenPin.InputHelper("1234")))
        assertArrayEquals(kenmen.attributes.copyOf(kenmen.attributes.size), r.kenmen!!.attributes)
        assertNull(r.kenmen!!.challengeSignature) // 仮想カードはカード認証できない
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
