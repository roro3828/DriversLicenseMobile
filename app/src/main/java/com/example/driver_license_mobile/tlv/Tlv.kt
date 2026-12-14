package com.example.driver_license_mobile.tlv

/**
 * パース済み TLV。元バイト列上の位置（[start]〜[end]）を保持しているので、
 * 「タグ・長さ込みの TLV 全体」に対する署名・ハッシュ検証にそのまま使える。
 */
class Tlv(
    val tag: Int,
    private val source: ByteArray,
    /** TLV 先頭（タグの位置） */
    val start: Int,
    /** 値の先頭 */
    val valueStart: Int,
    /** TLV の終端（排他的） */
    val end: Int,
) {
    val length: Int get() = end - valueStart
    val value: ByteArray get() = source.copyOfRange(valueStart, end)

    /** タグ・長さを含む TLV 全体 */
    val encoded: ByteArray get() = source.copyOfRange(start, end)

    /** 構造化 TLV として子要素を読む（標準 BER）。 */
    fun children(): List<Tlv> = BerTlv.parseAll(source, valueStart, end)

    override fun toString(): String = "Tlv(tag=%X, len=%d)".format(tag, length)
}

fun List<Tlv>.find(tag: Int): Tlv? = firstOrNull { it.tag == tag }

class TlvFormatException(message: String) : Exception(message)

/** ISO/IEC 8825 の BER-TLV（多バイトタグ・81/82/83 長さ対応）。 */
object BerTlv {
    fun parseOne(b: ByteArray, offset: Int = 0, limit: Int = b.size): Tlv {
        var p = offset
        fun next(): Int {
            if (p >= limit) throw TlvFormatException("truncated TLV at $offset")
            return b[p++].toInt() and 0xFF
        }

        val first = next()
        var tag = first
        if (first and 0x1F == 0x1F) {
            var n: Int
            var count = 0
            do {
                n = next()
                tag = (tag shl 8) or n
                if (++count > 3) throw TlvFormatException("tag too long")
            } while (n and 0x80 != 0)
        }
        val length = readLength(::next)
        val valueStart = p
        if (valueStart + length > limit) throw TlvFormatException(
            "value overruns buffer (tag %X)".format(
                tag
            )
        )
        return Tlv(tag, b, offset, valueStart, valueStart + length)
    }

    /**
     * [offset]〜[limit] の TLV を順に読む。
     * `00` または `FF FF` が現れたらパディングとみなして終了する。
     */
    fun parseAll(b: ByteArray, offset: Int = 0, limit: Int = b.size): List<Tlv> {
        val out = mutableListOf<Tlv>()
        var p = offset
        while (p < limit) {
            val c = b[p].toInt() and 0xFF
            if (c == 0x00) break
            if (c == 0xFF && (p + 1 >= limit || (b[p + 1].toInt() and 0xFF) == 0xFF)) break
            val t = parseOne(b, p, limit)
            out += t
            p = t.end
        }
        return out
    }

    internal fun readLength(next: () -> Int): Int {
        val l = next()
        return when {
            l < 0x80 -> l
            l == 0x81 -> next()
            l == 0x82 -> (next() shl 8) or next()
            l == 0x83 -> (next() shl 16) or (next() shl 8) or next()
            else -> throw TlvFormatException("unsupported length byte %02X".format(l))
        }
    }

    internal fun encodeLength(len: Int): ByteArray = when {
        len < 0x80 -> byteArrayOf(len.toByte())
        len <= 0xFF -> byteArrayOf(0x81.toByte(), len.toByte())
        len <= 0xFFFF -> byteArrayOf(0x82.toByte(), (len shr 8).toByte(), len.toByte())
        else -> throw IllegalArgumentException("length too large")
    }
}
