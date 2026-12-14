package com.example.driver_license_mobile.model

import java.time.LocalDate

/** 文字コードまわり */
object JisText {
    private val ISO2022JP = charset("ISO-2022-JP")

    /**
     * JIS X 0208 の2バイトコードを並べただけのバイト列（エスケープシーケンスなし）を文字列にする。
     * `ESC $ B` を前につけて ISO-2022-JP として読む。
     */
    fun decodeJisX0208(b: ByteArray): String {
        if (b.isEmpty()) return ""
        val wrapped = byteArrayOf(0x1B, 0x24, 0x42) + b + byteArrayOf(0x1B, 0x28, 0x42)
        return String(wrapped, ISO2022JP).trimEnd('　', ' ')
    }

    fun encodeJisX0208(s: String): ByteArray {
        val enc = s.toByteArray(ISO2022JP)
        // 先頭の ESC $ B と末尾の ESC ( B を取り除く
        var start = 0
        var end = enc.size
        if (enc.size >= 3 && enc[0] == 0x1B.toByte() && enc[1] == 0x24.toByte()) start = 3
        if (end - start >= 3 && enc[end - 3] == 0x1B.toByte() && enc[end - 2] == 0x28.toByte()) end -= 3
        return enc.copyOfRange(start, end)
    }

    /** JIS X 0201（ここでは ASCII の数字のみ想定） */
    fun decodeJisX0201(b: ByteArray): String = String(b, Charsets.ISO_8859_1).trim()
}

/** 「元号コード1桁 + YYMMDD」形式の日付（例: `5110120` = 令和11年1月20日） */
data class EraDate(val era: Int, val year: Int, val month: Int, val day: Int) {
    val eraName: String
        get() = when (era) {
            1 -> "明治"; 2 -> "大正"; 3 -> "昭和"; 4 -> "平成"; 5 -> "令和"; else -> "元号$era"
        }

    private val offset: Int?
        get() = when (era) {
            1 -> 1867; 2 -> 1911; 3 -> 1925; 4 -> 1988; 5 -> 2018; else -> null
        }

    fun toLocalDate(): LocalDate? = offset?.let {
        runCatching { LocalDate.of(it + year, month, day) }.getOrNull()
    }

    override fun toString(): String {
        val wareki = "%s%d年%d月%d日".format(eraName, year, month, day)
        return toLocalDate()?.let { "$wareki（$it）" } ?: wareki
    }

    companion object {
        fun parse(b: ByteArray): EraDate? {
            val s = JisText.decodeJisX0201(b)
            if (s.length != 7 || !s.all(Char::isDigit)) return null
            return EraDate(
                s.substring(0, 1).toInt(),
                s.substring(1, 3).toInt(),
                s.substring(3, 5).toInt(),
                s.substring(5, 7).toInt()
            )
        }
    }
}
