package com.example.driver_license_mobile.tlv

import java.io.ByteArrayOutputStream

/**
 * 免許情報記録個人番号カード（仕様書 別紙3 2(2)ウ）の TLV。
 *
 * - タグは "C1"〜"10D"。0x100 以上は 2 バイト（`01 xx`）で表す。標準 BER の多バイトタグではない。
 * - 長さは 1 バイト（0〜127）または `82 hh ll`（128〜65535）。`81` は使わないとされるが読むときは受け付ける。
 * - EF の末尾は `00` で埋められている。
 */
object LicenseTlv {
    fun parse(b: ByteArray): List<Tlv> {
        val out = mutableListOf<Tlv>()
        var p = 0
        while (p < b.size) {
            val start = p
            val first = b[p].toInt() and 0xFF
            // "FF"（RFU5）は正当なタグなので、パディングは 00 のみ
            if (first == 0x00) break
            p++
            val tag = if (first == 0x01) {
                if (p >= b.size) throw TlvFormatException("truncated tag")
                0x100 or (b[p++].toInt() and 0xFF)
            } else first
            val length = BerTlv.readLength {
                if (p >= b.size) throw TlvFormatException("truncated length")
                b[p++].toInt() and 0xFF
            }
            if (p + length > b.size) throw TlvFormatException(
                "value overruns buffer (tag %X)".format(
                    tag
                )
            )
            out += Tlv(tag, b, start, p, p + length)
            p += length
        }
        return out
    }

    /** HCE で独自データを載せる場合やテスト用。[padTo] を指定すると `00` で埋める。 */
    fun encode(entries: List<Pair<Int, ByteArray>>, padTo: Int? = null): ByteArray {
        val out = ByteArrayOutputStream()
        for ((tag, value) in entries) {
            if (tag >= 0x100) {
                out.write(0x01); out.write(tag and 0xFF)
            } else out.write(tag)
            val len = value.size
            if (len < 0x80) out.write(len) else {
                out.write(0x82); out.write(len shr 8); out.write(len and 0xFF)
            }
            out.write(value)
        }
        val bytes = out.toByteArray()
        if (padTo == null) return bytes
        require(bytes.size <= padTo) { "encoded data exceeds $padTo bytes" }
        return bytes.copyOf(padTo)
    }
}
