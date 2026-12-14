package com.example.driver_license_mobile.apdu

import java.io.ByteArrayOutputStream

/**
 * ISO/IEC 7816-4 command APDU.
 *
 * リーダ側（カードへ送る）と、将来の HCE 側（端末が受け取る）の両方で使えるよう、
 * エンコードとパースの両方を持つ。
 *
 * @param ne 期待する応答データ長。null は Le なし。256 / 65536 はそれぞれ短縮/拡張の「最大」。
 */
class CommandApdu(
    val cla: Int,
    val ins: Int,
    val p1: Int,
    val p2: Int,
    val data: ByteArray = ByteArray(0),
    val ne: Int? = null,
) {
    init {
        require(data.size <= 65535) { "Lc too large" }
        require(ne == null || ne in 1..65536) { "invalid Ne" }
    }

    val isExtended: Boolean
        get() = data.size > 255 || (ne != null && ne > 256)

    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(cla); out.write(ins); out.write(p1); out.write(p2)
        if (!isExtended) {
            if (data.isNotEmpty()) {
                out.write(data.size)
                out.write(data)
            }
            if (ne != null) out.write(if (ne == 256) 0 else ne)
        } else {
            out.write(0)
            if (data.isNotEmpty()) {
                out.write(data.size shr 8); out.write(data.size and 0xFF)
                out.write(data)
            }
            if (ne != null) {
                val le = if (ne == 65536) 0 else ne
                out.write(le shr 8); out.write(le and 0xFF)
            }
        }
        return out.toByteArray()
    }

    override fun toString(): String = encode().toHex(" ")

    companion object {
        /** HCE 等で受け取ったバイト列をパースする。不正な形式は [IllegalArgumentException]。 */
        fun parse(b: ByteArray): CommandApdu {
            require(b.size >= 4) { "APDU too short" }
            val cla = b.u(0)
            val ins = b.u(1)
            val p1 = b.u(2)
            val p2 = b.u(3)
            if (b.size == 4) return CommandApdu(cla, ins, p1, p2)
            if (b.size == 5) return CommandApdu(
                cla,
                ins,
                p1,
                p2,
                ne = b.u(4).let { if (it == 0) 256 else it })
            if (b.u(4) != 0) {
                val lc = b.u(4)
                val data = b.copyOfRange(5, 5 + lc.coerceAtMost(b.size - 5))
                require(data.size == lc) { "Lc mismatch" }
                return when (b.size) {
                    5 + lc -> CommandApdu(cla, ins, p1, p2, data)
                    6 + lc -> CommandApdu(
                        cla,
                        ins,
                        p1,
                        p2,
                        data,
                        b.u(5 + lc).let { if (it == 0) 256 else it })

                    else -> throw IllegalArgumentException("bad short APDU length")
                }
            }
            // extended
            require(b.size >= 7) { "bad extended APDU" }
            val n = (b.u(5) shl 8) or b.u(6)
            if (b.size == 7) return CommandApdu(cla, ins, p1, p2, ne = if (n == 0) 65536 else n)
            require(n > 0 && b.size >= 7 + n) { "Lc mismatch" }
            val data = b.copyOfRange(7, 7 + n)
            return when (b.size) {
                7 + n -> CommandApdu(cla, ins, p1, p2, data)
                9 + n -> {
                    val le = (b.u(7 + n) shl 8) or b.u(8 + n)
                    CommandApdu(cla, ins, p1, p2, data, if (le == 0) 65536 else le)
                }

                else -> throw IllegalArgumentException("bad extended APDU length")
            }
        }
    }
}

class ResponseApdu(val data: ByteArray, val sw: Int) {
    val sw1: Int get() = sw shr 8
    val sw2: Int get() = sw and 0xFF
    val isOk: Boolean get() = sw == StatusWord.OK

    fun toBytes(): ByteArray = data + byteArrayOf((sw shr 8).toByte(), sw.toByte())

    override fun toString(): String = "${data.size}B SW=%04X".format(sw)

    companion object {
        fun parse(b: ByteArray): ResponseApdu {
            require(b.size >= 2) { "response too short" }
            return ResponseApdu(
                b.copyOfRange(0, b.size - 2),
                (b.u(b.size - 2) shl 8) or b.u(b.size - 1)
            )
        }

        fun status(sw: Int) = ResponseApdu(ByteArray(0), sw)
    }
}

object StatusWord {
    const val OK = 0x9000
    const val END_OF_FILE = 0x6282
    const val WRONG_LENGTH = 0x6700
    const val INCOMPATIBLE_FILE = 0x6981
    const val SECURITY_NOT_SATISFIED = 0x6982
    const val AUTH_BLOCKED = 0x6983
    const val NO_CURRENT_EF = 0x6986
    const val FUNCTION_NOT_SUPPORTED = 0x6A81
    const val FILE_NOT_FOUND = 0x6A82
    const val INCORRECT_P1P2 = 0x6A86
    const val REFERENCE_NOT_FOUND = 0x6A88
    const val WRONG_P1P2 = 0x6B00
    const val INS_NOT_SUPPORTED = 0x6D00
    const val CLA_NOT_SUPPORTED = 0x6E00

    /** 63Cx: 残り試行回数 x */
    fun retries(remaining: Int) = 0x63C0 or (remaining and 0x0F)
}

internal fun ByteArray.u(i: Int): Int = this[i].toInt() and 0xFF

fun ByteArray.toHex(sep: String = ""): String = joinToString(sep) { "%02X".format(it) }

fun String.hexToBytes(): ByteArray {
    val s = filter { !it.isWhitespace() }
    require(s.length % 2 == 0) { "odd hex length" }
    return ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
