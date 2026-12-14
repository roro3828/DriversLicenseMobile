package com.example.driver_license_mobile.model

import com.example.driver_license_mobile.tlv.BerTlv
import com.example.driver_license_mobile.tlv.Tlv
import com.example.driver_license_mobile.tlv.find

/** 券面事項入力補助AP EF 0002 の4属性 */
class KenmenAttributes(
    val name: String?,
    val address: String?,
    /** "YYYYMMDD" */
    val birthDate: String?,
    /** "1"=男 "2"=女 "3"=適用不能 */
    val sexCode: String?,
    /** DF22〜DF25 の TLV（DF32 ハッシュの対象範囲） */
    internal val hashedRange: IntRange?,
) {
    val sexLabel: String?
        get() = when (sexCode) {
            "1" -> "男"; "2" -> "女"; "3" -> "適用不能"; else -> sexCode
        }

    val birthDateLabel: String?
        get() = birthDate?.let {
            if (it.length == 8) "${it.substring(0, 4)}年${
                it.substring(4, 6).toInt()
            }月${it.substring(6, 8).toInt()}日" else it
        }

    companion object {
        fun parse(ef0002: ByteArray): KenmenAttributes {
            val root = BerTlv.parseOne(ef0002)
            require(root.tag == 0xFF20) { "EF 0002 の形式が想定と違います" }
            val c = root.children()
            fun utf8(t: Tlv?) = t?.value?.toString(Charsets.UTF_8)
            val items = listOf(0xDF22, 0xDF23, 0xDF24, 0xDF25).mapNotNull { c.find(it) }
            val range = if (items.isNotEmpty()) items.first().start until items.last().end else null
            return KenmenAttributes(
                name = utf8(c.find(0xDF22)),
                address = utf8(c.find(0xDF23)),
                birthDate = utf8(c.find(0xDF24)),
                sexCode = utf8(c.find(0xDF25)),
                hashedRange = range,
            )
        }
    }
}
