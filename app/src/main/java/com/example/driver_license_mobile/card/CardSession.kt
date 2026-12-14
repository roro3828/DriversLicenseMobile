package com.example.driver_license_mobile.card

import com.example.driver_license_mobile.apdu.ApduTransport
import com.example.driver_license_mobile.apdu.CommandApdu
import com.example.driver_license_mobile.apdu.ResponseApdu
import com.example.driver_license_mobile.apdu.StatusWord
import com.example.driver_license_mobile.apdu.send
import java.io.ByteArrayOutputStream
import java.io.IOException

/** ISO 7816-4 の基本コマンドをまとめたもの。 */
class CardSession(private val transport: ApduTransport) {

    private fun exchange(cmd: CommandApdu): ResponseApdu = try {
        transport.send(cmd)
    } catch (e: IOException) {
        throw CardException.Io(e)
    }

    /** AID で DF を選択。存在しなければ false。 */
    fun selectAid(aid: ByteArray): Boolean {
        val r = exchange(CommandApdu(0x00, MynaIns.SELECT, 0x04, 0x0C, aid))
        return when (r.sw) {
            StatusWord.OK -> true
            StatusWord.FILE_NOT_FOUND -> false
            else -> throw CardException.Status(r.sw, "アプリケーション選択")
        }
    }

    fun selectEf(fid: Int) {
        val r = exchange(
            CommandApdu(
                0x00,
                MynaIns.SELECT,
                0x02,
                0x0C,
                byteArrayOf((fid shr 8).toByte(), fid.toByte())
            )
        )
        if (!r.isOk) throw CardException.Status(r.sw, "EF %04X の選択".format(fid))
    }

    /**
     * カレント EF を全部読む。拡張 Le（`00 B0 00 00 00 00 00`）が使えれば1コマンドで、
     * 使えなければ 256 バイトずつオフセットを進めて読む。
     */
    fun readBinaryAll(): ByteArray {
        if (transport.supportsExtendedLength) {
            val r = exchange(CommandApdu(0x00, MynaIns.READ_BINARY, 0x00, 0x00, ne = 65536))
            when (r.sw) {
                StatusWord.OK, StatusWord.END_OF_FILE -> return r.data
                StatusWord.WRONG_LENGTH -> {} // 拡張長非対応 → 分割読み出しへ
                else -> throw readError(r.sw)
            }
        }
        val out = ByteArrayOutputStream()
        var offset = 0
        while (offset <= 0x7FFF) {
            var le = 256
            var r = exchange(readCmd(offset, le))
            if (r.sw1 == 0x6C) {
                le = if (r.sw2 == 0) 256 else r.sw2
                r = exchange(readCmd(offset, le))
            }
            when {
                r.sw == StatusWord.OK -> {
                    out.write(r.data)
                    offset += r.data.size
                    if (r.data.size < le || r.data.isEmpty()) break
                }

                r.sw == StatusWord.END_OF_FILE -> {
                    out.write(r.data); break
                }

                r.sw == StatusWord.WRONG_P1P2 && offset > 0 -> break
                else -> throw readError(r.sw)
            }
        }
        return out.toByteArray()
    }

    private fun readCmd(offset: Int, le: Int) =
        CommandApdu(0x00, MynaIns.READ_BINARY, (offset shr 8) and 0x7F, offset and 0xFF, ne = le)

    private fun readError(sw: Int): CardException = when (sw) {
        StatusWord.SECURITY_NOT_SATISFIED -> CardException.Status(sw, "読み出し（暗証番号未照合）")
        else -> CardException.Status(sw, "読み出し")
    }

    /**
     * カレント EF（PIN）の残り試行回数。データなし VERIFY で問い合わせる（試行回数は減らない）。
     * @return 残り回数。照合済みなら [Int.MAX_VALUE]、カードが答えなければ null。
     */
    fun remainingTries(): Int? {
        val r = exchange(CommandApdu(0x00, MynaIns.VERIFY, 0x00, 0x80))
        return when {
            r.sw1 == 0x63 && r.sw2 and 0xF0 == 0xC0 -> r.sw2 and 0x0F
            r.sw == StatusWord.AUTH_BLOCKED -> 0
            r.sw == StatusWord.OK -> Int.MAX_VALUE
            else -> null
        }
    }

    /** カレント EF の PIN で照合する（P2=80）。 */
    fun verify(pin: ByteArray, pinName: String) {
        val r = exchange(CommandApdu(0x00, MynaIns.VERIFY, 0x00, 0x80, pin))
        when {
            r.isOk -> return
            r.sw1 == 0x63 && r.sw2 and 0xF0 == 0xC0 -> {
                val remain = r.sw2 and 0x0F
                if (remain == 0) throw CardException.PinBlocked(pinName)
                throw CardException.WrongPin(remain, pinName)
            }

            r.sw == StatusWord.AUTH_BLOCKED -> throw CardException.PinBlocked(pinName)
            else -> throw CardException.Status(r.sw, "${pinName}の照合")
        }
    }

    /**
     * 残り回数を確認してから照合する。残りが [minRemaining] 以下なら照合せずに中止する
     * （本人であっても入力ミスでロックさせないため）。
     */
    fun verifyGuarded(pinEf: Int, pin: ByteArray, pinName: String, minRemaining: Int = 1) {
        selectEf(pinEf)
        val remain = remainingTries()
        if (remain == Int.MAX_VALUE) return
        if (remain == 0) throw CardException.PinBlocked(pinName)
        if (remain != null && remain <= minRemaining) throw CardException.RetryGuard(
            remain,
            pinName
        )
        verify(pin, pinName)
    }

    /** `80 2A 00 00 Lc <DigestInfo> 00`：カード秘密鍵での署名。非対応なら null。 */
    fun computeSignature(digestInfo: ByteArray): ByteArray? {
        val r =
            exchange(CommandApdu(0x80, MynaIns.COMPUTE_SIGNATURE, 0x00, 0x00, digestInfo, ne = 256))
        return if (r.isOk) r.data else null
    }
}
