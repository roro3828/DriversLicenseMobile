package com.example.driver_license_mobile.hce

import com.example.driver_license_mobile.apdu.CommandApdu
import com.example.driver_license_mobile.apdu.ResponseApdu
import com.example.driver_license_mobile.apdu.StatusWord
import com.example.driver_license_mobile.card.LicenseCardData
import com.example.driver_license_mobile.card.LicenseEf
import com.example.driver_license_mobile.card.MynaAid
import com.example.driver_license_mobile.card.MynaIns

/**
 * 警察のカードAP（インスタンスAID `A0 00 00 02 31 06 00 … 00`）。仕様書 別紙3 と docs/driver.md に合わせる。
 *
 * | EF | 内容 | 読み出し |
 * |---|---|---|
 * | 0006 | 暗証番号（IEF） | 不可（VERIFY の対象） |
 * | 001A | 暗証番号設定 | FREE。常に `C1 01 01`（PINを設定する）を返す |
 * | 001B | 免許情報記録（保存した生データ） | VERIFY 後 |
 * | 001C | 電子署名（保存した生データ） | VERIFY 後 |
 *
 * 対応コマンド:
 * - SELECT FILE：EF-ID 指定（P1=02 または 00、P2=0C/00/04）
 * - VERIFY：P2 の下位5ビットが 0 ならカレントEF、それ以外なら下位5ビットを短縮EF-ID として照合対象を決める
 *   （例：P2=80 は 0006 を SELECT してから、P2=86 は SELECT なしで 0006）。対象は 0006 だけ。
 *   **4桁の数字なら何でも成功**。それ以外は失敗で `63 CA`。試行回数は数えず、ロックもしない
 *   （残り回数は常に仕様上の上限10回として返す）。データなしなら照合済みで `90 00`、未照合で `63 CA`
 * - READ BINARY：オフセット指定（P1 の b8=0）と短縮EF-ID指定（P1 の b8=1、SFI は EF-ID の下位5ビット）。
 *   Le は短縮（〜256）・拡張（〜65536）どちらも可
 *
 * 001A を常に「PINを設定する」にしているのは、b1=0 だとリーダがデフォルトPIN `****`（数字でない）を
 * 送ってくるため。照合状態は AP を選び直すと／接続が切れるとリセットされる。
 */
class LicenseApplet(data: LicenseCardData) : Applet {
    override val aid: ByteArray = MynaAid.POLICE_LICENSE

    private class Ef(val content: ByteArray, val needsPin: Boolean)

    private val files: Map<Int, Ef> = mapOf(
        LicenseEf.PIN_SETTING to Ef(PIN_SETTING_SET, needsPin = false),
        LicenseEf.LICENSE to Ef(data.licenseRecord, needsPin = true),
        LicenseEf.SIGNATURE to Ef(data.signatureRecord, needsPin = true),
    )

    private var currentEf: Int? = null
    private var verified = false

    override fun onSelect(): ResponseApdu {
        resetState()
        return ResponseApdu.status(StatusWord.OK)
    }

    override fun onDeselect() = resetState()

    private fun resetState() {
        currentEf = null
        verified = false
    }

    override fun process(command: CommandApdu): ResponseApdu {
        if (command.cla != 0x00) return ResponseApdu.status(StatusWord.CLA_NOT_SUPPORTED)
        return when (command.ins) {
            MynaIns.SELECT -> selectFile(command)
            MynaIns.VERIFY -> verify(command)
            MynaIns.READ_BINARY -> readBinary(command)
            else -> ResponseApdu.status(StatusWord.INS_NOT_SUPPORTED)
        }
    }

    private fun selectFile(c: CommandApdu): ResponseApdu {
        if (c.p1 != 0x00 && c.p1 != 0x02) return ResponseApdu.status(StatusWord.INCORRECT_P1P2)
        if (c.data.size != 2) return ResponseApdu.status(StatusWord.WRONG_LENGTH)
        val fid = ((c.data[0].toInt() and 0xFF) shl 8) or (c.data[1].toInt() and 0xFF)
        if (fid != LicenseEf.PIN && fid !in files) return ResponseApdu.status(StatusWord.FILE_NOT_FOUND)
        currentEf = fid
        return ResponseApdu.status(StatusWord.OK)
    }

    private fun verify(c: CommandApdu): ResponseApdu {
        if (c.p1 != 0x00) return ResponseApdu.status(StatusWord.INCORRECT_P1P2)
        val sfi = c.p2 and 0x1F
        val target = if (sfi == 0) {
            currentEf ?: return ResponseApdu.status(StatusWord.NO_CURRENT_EF)
        } else {
            // カレントEF は変えない
            (files.keys + LicenseEf.PIN).firstOrNull { it and 0x1F == sfi }
                ?: return ResponseApdu.status(StatusWord.REFERENCE_NOT_FOUND)
        }
        if (target != LicenseEf.PIN) return ResponseApdu.status(StatusWord.INCOMPATIBLE_FILE)
        if (c.data.isEmpty()) {
            return ResponseApdu.status(if (verified) StatusWord.OK else StatusWord.retries(MAX_TRIES))
        }
        verified = isFourDigits(c.data)
        return ResponseApdu.status(if (verified) StatusWord.OK else StatusWord.retries(MAX_TRIES))
    }

    private fun readBinary(c: CommandApdu): ResponseApdu {
        val fid: Int
        val offset: Int
        if (c.p1 and 0x80 != 0) {
            // 短縮EF-ID 指定。P1 の b8-b6 は 100、b5-b1 が SFI
            if (c.p1 and 0x60 != 0) return ResponseApdu.status(StatusWord.INCORRECT_P1P2)
            val sfi = c.p1 and 0x1F
            fid = files.keys.firstOrNull { it and 0x1F == sfi } ?: return ResponseApdu.status(
                StatusWord.FILE_NOT_FOUND
            )
            currentEf = fid
            offset = c.p2
        } else {
            fid = currentEf ?: return ResponseApdu.status(StatusWord.NO_CURRENT_EF)
            offset = (c.p1 shl 8) or c.p2
        }
        val ef =
            files[fid] ?: return ResponseApdu.status(StatusWord.INCOMPATIBLE_FILE) // 0006 は読めない
        if (ef.needsPin && !verified) return ResponseApdu.status(StatusWord.SECURITY_NOT_SATISFIED)
        if (offset > ef.content.size) return ResponseApdu.status(StatusWord.WRONG_P1P2)

        val ne = c.ne ?: 256
        val out = ef.content.copyOfRange(offset, minOf(ef.content.size, offset + ne))
        // Le が「最大」（00 / 00 00）なら EF の終わりまでで 90 00。具体的な長さより短ければ 62 82
        val isMaxLe = ne == 256 || ne == 65536
        val sw = if (out.size < ne && !isMaxLe) StatusWord.END_OF_FILE else StatusWord.OK
        return ResponseApdu(out, sw)
    }

    companion object {
        /** 仕様書 別紙3：試行許容回数は10回。HCE では数えず、残り回数として常にこの値を返す */
        const val MAX_TRIES = 10

        /** `C1 01 01`：暗証番号（PIN）を設定する */
        private val PIN_SETTING_SET = byteArrayOf(0xC1.toByte(), 0x01, 0x01)

        fun isFourDigits(b: ByteArray): Boolean =
            b.size == 4 && b.all { it in '0'.code.toByte()..'9'.code.toByte() }
    }
}
