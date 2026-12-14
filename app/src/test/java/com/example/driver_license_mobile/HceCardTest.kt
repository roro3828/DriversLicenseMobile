package com.example.driver_license_mobile

import com.example.driver_license_mobile.apdu.hexToBytes
import com.example.driver_license_mobile.apdu.toHex
import com.example.driver_license_mobile.hce.VirtualMynaCard
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** HCE のカード側（[VirtualMynaCard]）を APDU 単位で確認する */
class HceCardTest {
    private val data = TestData.cardData()
    private val card = VirtualMynaCard(data)

    /** 応答の SW を16進4桁で返す */
    private fun sw(apdu: String): String = card.process(apdu.hexToBytes()).let { it.copyOfRange(it.size - 2, it.size).toHex() }

    private fun body(apdu: String): ByteArray = card.process(apdu.hexToBytes()).let { it.copyOfRange(0, it.size - 2) }

    private val selectKenmen = "00 A4 04 0C 0A D3 92 10 00 31 00 01 01 04 08"
    private val selectPolice = "00 A4 04 0C 10 A0 00 00 02 31 06 00 00 00 00 00 00 00 00 00 00"

    private fun verify(pin: String) = sw("00 20 00 80 04 " + pin.toByteArray().toHex(" "))

    /** docs/driver.md「通信の流れ」#2〜#10 をそのまま送る */
    @Test
    fun replaysTraceFromDocs() {
        assertEquals("6A82", sw("00 A4 04 00 07 D2 76 00 00 85 01 01 00")) // NDEF AP は無い
        assertEquals("6A82", sw("00 A4 04 00 07 D2 76 00 00 85 01 00"))
        assertEquals("9000", sw(selectKenmen))                                // #5
        assertEquals("9000", sw(selectPolice))                                // #6
        assertEquals("9000", sw("00 A4 02 0C 02 00 1A"))                     // #7
        assertEquals("C101019000", card.process("00 B0 00 00 00".hexToBytes()).toHex())
        assertEquals("9000", sw("00 A4 02 0C 02 00 06"))                     // #8
        assertEquals("9000", verify("1234"))
        assertEquals("9000", sw("00 A4 02 0C 02 00 1B"))                     // #9 拡張 Le
        val license = card.process("00 B0 00 00 00 00 00".hexToBytes())
        assertEquals(5845 + 2, license.size)
        assertArrayEquals(data.licenseRecord, license.copyOf(5845))
        assertEquals("9000", license.copyOfRange(5845, 5847).toHex())
        assertEquals("9000", sw("00 A4 02 0C 02 00 1C"))                     // #10
        assertArrayEquals(data.signatureRecord, body("00 B0 00 00 00 00 00"))
    }

    @Test
    fun kenmenApAnswersOnlySelect() {
        assertEquals("9000", sw(selectKenmen))
        assertEquals("6A82", sw("00 A4 02 0C 02 00 15"))
        assertEquals("6A82", sw("00 A4 02 0C 02 00 02"))
        assertEquals("6D00", sw("00 B0 00 00 00"))
        assertEquals("6D00", sw("00 20 00 80 04 31 32 33 34"))
        assertEquals("6D00", sw("80 2A 00 00 01 00 00"))
    }

    @Test
    fun verifyAcceptsAnyFourDigits() {
        sw(selectPolice); sw("00 A4 02 0C 02 00 06")
        assertEquals("63CA", sw("00 20 00 80"))       // 照合前の残り回数
        for (pin in listOf("0000", "1234", "5678", "9999")) assertEquals(pin, "9000", verify(pin))
        assertEquals("9000", sw("00 20 00 80"))       // 照合済み
    }

    @Test
    fun verifyRejectsAnythingElse() {
        sw(selectPolice); sw("00 A4 02 0C 02 00 06")
        // 失敗しても残り回数は減らない（常に 63 CA）
        assertEquals("63CA", verify("****"))           // デフォルトPIN も数字ではないので不可
        assertEquals("63CA", verify("12a4"))
        assertEquals("63CA", sw("00 20 00 80 05 31 32 33 34 35"))  // 5桁
        assertEquals("63CA", sw("00 20 00 80 03 31 32 33"))        // 3桁
        assertEquals("63CA", sw("00 20 00 80"))
        assertEquals("9000", verify("4321"))
        assertEquals("9000", sw("00 20 00 80"))
    }

    @Test
    fun neverBlocks() {
        sw(selectPolice); sw("00 A4 02 0C 02 00 06")
        repeat(50) { assertEquals("63CA", verify("abcd")) }
        assertEquals("9000", verify("1234"))
    }

    @Test
    fun failedVerifyClearsVerifiedState() {
        sw(selectPolice); sw("00 A4 02 0C 02 00 06")
        assertEquals("9000", verify("1234"))
        assertEquals("63CA", verify("abcd"))
        sw("00 A4 02 0C 02 00 1B")
        assertEquals("6982", sw("00 B0 00 00 00"))
    }

    @Test
    fun verifyWithShortEfId() {
        // P2 の下位5ビット = 06 → 0006。SELECT せずに照合できる
        sw(selectPolice)
        assertEquals("9000", sw("00 20 00 86 04 31 32 33 34"))
        assertEquals("9000", sw("00 A4 02 0C 02 00 1B"))
        assertEquals(256, body("00 B0 00 00 00").size)
    }

    @Test
    fun shortEfIdDoesNotChangeCurrentEf() {
        sw(selectPolice); sw("00 A4 02 0C 02 00 1A")
        assertEquals("9000", sw("00 20 00 86 04 31 32 33 34"))
        assertEquals("C10101", body("00 B0 00 00 00").toHex())   // カレントEF は 001A のまま
    }

    @Test
    fun verifyTargetMustBePinEf() {
        sw(selectPolice)
        assertEquals("6986", verify("1234"))                       // P2=80 で EF 未選択
        sw("00 A4 02 0C 02 00 1B")
        assertEquals("6981", verify("1234"))                       // カレントEF が 001B
        assertEquals("6981", sw("00 20 00 9B 04 31 32 33 34"))      // SFI=1B は PIN ではない
        assertEquals("6A88", sw("00 20 00 82 04 31 32 33 34"))      // SFI=02 の EF は無い
        assertEquals("6A88", sw("00 20 00 81 04 31 32 33 34"))
        assertEquals("6A86", sw("00 20 01 86 04 31 32 33 34"))      // P1 は 00 のみ
    }

    @Test
    fun protectedFilesNeedVerify() {
        sw(selectPolice)
        assertEquals("9000", sw("00 A4 02 0C 02 00 1A"))
        assertEquals("C10101", body("00 B0 00 00 00").toHex())          // 001A は FREE
        sw("00 A4 02 0C 02 00 1B")
        assertEquals("6982", sw("00 B0 00 00 00 00 00"))
        sw("00 A4 02 0C 02 00 06"); verify("1234")
        // 選び直すと照合状態は消える
        sw(selectKenmen); sw(selectPolice); sw("00 A4 02 0C 02 00 1B")
        assertEquals("6982", sw("00 B0 00 00 00"))
    }

    @Test
    fun readBinaryOffsetsAndSfi() {
        sw(selectPolice); sw("00 A4 02 0C 02 00 06"); verify("1234")
        // 短縮EF-ID（SFI=1B）でカレントEF を変えずに読む
        assertArrayEquals(data.licenseRecord.copyOf(256), body("00 B0 9B 00 00"))
        // オフセット指定（カレントEF は SFI 指定で 001B になっている）
        assertArrayEquals(data.licenseRecord.copyOfRange(5800, 5845), body("00 B0 16 A8 00"))
        assertEquals("6282", sw("00 B0 16 A8 40"))                          // 具体的な Le より短い
        assertEquals("9000", sw("00 B0 16 D5 00"))                          // ちょうど終端（5845 = 0x16D5）
        assertEquals("6B00", sw("00 B0 16 D6 00"))                          // 終端を越える
        sw("00 A4 02 0C 02 00 06")
        assertEquals("6981", sw("00 B0 00 00 00"))                          // PIN は読めない
        assertEquals("6A82", sw("00 A4 02 0C 02 00 1D"))
        assertEquals("6A82", sw("00 B0 9D 00 00"))
    }

    @Test
    fun noDataMeansNoPoliceAp() {
        val empty = VirtualMynaCard(null)
        fun sw(a: String) = empty.process(a.hexToBytes()).let { it.copyOfRange(it.size - 2, it.size).toHex() }
        assertEquals("9000", sw(selectKenmen))
        assertEquals("6A82", sw(selectPolice))
    }

    @Test
    fun resetClearsSelection() {
        sw(selectPolice); sw("00 A4 02 0C 02 00 06"); verify("1234")
        card.reset()
        assertEquals("6986", sw("00 A4 02 0C 02 00 1B"))   // AP 未選択
    }
}
