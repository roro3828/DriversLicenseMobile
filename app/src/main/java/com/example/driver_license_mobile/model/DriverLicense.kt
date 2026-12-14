package com.example.driver_license_mobile.model

import com.example.driver_license_mobile.tlv.LicenseTlv
import com.example.driver_license_mobile.tlv.Tlv
import com.example.driver_license_mobile.tlv.find

/** 免許の種類（タグ EC〜FA）。仕様書 別紙3 カ(ア) */
enum class LicenseCategory(val tag: Int, val label: String) {
    OGATA(0xEC, "大型"),
    FUTSU(0xED, "普通"),
    OGATA_TOKUSHU(0xEE, "大特"),
    OGATA_JIDO_NIRIN(0xEF, "大自二"),
    FUTSU_JIDO_NIRIN(0xF0, "普自二"),
    KOGATA_TOKUSHU(0xF1, "小特"),
    GENTSUKI(0xF2, "原付"),
    KENIN(0xF3, "け引"),
    OGATA_NISHU(0xF4, "大二"),
    FUTSU_NISHU(0xF5, "普二"),
    OGATA_TOKUSHU_NISHU(0xF6, "大特二"),
    KENIN_NISHU(0xF7, "け引二"),
    CHUGATA(0xF8, "中型"),
    CHUGATA_NISHU(0xF9, "中二"),
    JUNCHUGATA(0xFA, "準中型"),
}

/** EF 001B（免許情報記録）を解釈したもの */
class DriverLicense(
    /** C2 運転経歴情報記録年月日 */
    val drivingHistoryDate: EraDate?,
    /** C3 運転者区分（HEX） */
    val driverClass: Int?,
    /** C4 免許証の色区分（優良・新規・その他） */
    val colorClass: String?,
    /** C5 免許情報記録の有効期間の末日 */
    val expiry: EraDate?,
    /** 免許の条件 1〜12 */
    val conditions: List<String>,
    /** 欠字 1〜5（外字。中身はバイナリのまま） */
    val missingCharCount: Int,
    /** 備考 1〜8 */
    val remarks: List<String>,
    /** 予備 1〜8 */
    val reserved: List<String>,
    /** E7 免許情報記録番号（12桁） */
    val licenseNumber: String?,
    /** E8 運転経歴情報記録番号 */
    val drivingHistoryNumber: String?,
    /** E9 免許の年月日（二・小・原） */
    val issuedNishoGen: EraDate?,
    /** EA 免許の年月日（他） */
    val issuedOther: EraDate?,
    /** EB 免許の年月日（二種） */
    val issuedSecondClass: EraDate?,
    /** 保有している免許の種類（値が 00 以外）。符号定義は仕様書で確認できず `01`=保有と推定 */
    val categories: List<LicenseCategory>,
    /** 107 モノクロ写真（JPEG2000） */
    val photoJp2: ByteArray?,
    val fields: List<Tlv>,
) {
    val colorLabel: String?
        get() = when (colorClass) {
            "優良" -> "ゴールド（優良）"
            "新規" -> "グリーン（新規）"
            "その他" -> "ブルー（その他）"
            else -> colorClass
        }

    companion object {
        private val CONDITION_TAGS =
            listOf(0xC6, 0xC7, 0xC8, 0xC9, 0xCC, 0xCD, 0xCE, 0xCF, 0xD0, 0xD1, 0xD2, 0xD3)
        private val MISSING_CHAR_TAGS = listOf(0xCA, 0xCB, 0xD4, 0xD5, 0xD6)
        private val REMARK_TAGS = (0xD7..0xDE).toList()
        private val RESERVED_TAGS = (0xDF..0xE6).toList()
        const val TAG_PHOTO = 0x107

        fun parse(record: ByteArray): DriverLicense {
            val f = LicenseTlv.parse(record)
            fun bytes(tag: Int) = f.find(tag)?.value?.takeIf { it.isNotEmpty() }
            fun jis(tag: Int) = bytes(tag)?.let(JisText::decodeJisX0208)?.takeIf { it.isNotBlank() }
            fun date(tag: Int) = bytes(tag)?.let(EraDate::parse)
            fun ascii(tag: Int) =
                bytes(tag)?.let(JisText::decodeJisX0201)?.takeIf { it.isNotBlank() }

            return DriverLicense(
                drivingHistoryDate = date(0xC2),
                driverClass = bytes(0xC3)?.get(0)?.toInt()?.and(0xFF),
                colorClass = jis(0xC4),
                expiry = date(0xC5),
                conditions = CONDITION_TAGS.mapNotNull(::jis),
                missingCharCount = MISSING_CHAR_TAGS.count { bytes(it) != null },
                remarks = REMARK_TAGS.mapNotNull(::jis),
                reserved = RESERVED_TAGS.mapNotNull(::jis),
                licenseNumber = ascii(0xE7),
                drivingHistoryNumber = ascii(0xE8),
                issuedNishoGen = date(0xE9),
                issuedOther = date(0xEA),
                issuedSecondClass = date(0xEB),
                categories = LicenseCategory.entries.filter { c -> bytes(c.tag)?.any { it != 0.toByte() } == true },
                photoJp2 = bytes(TAG_PHOTO),
                fields = f,
            )
        }
    }
}

/** EF 001C（電子署名）を解釈したもの */
class LicenseSignatureRecord(
    /** 108 RSA-2048 署名 */
    val signature: ByteArray,
    /** 109 シリアル番号（証明書シリアルの16進表記を ASCII にしたもの） */
    val serialNumber: String?,
    /** 10B 発行者名 */
    val issuer: String?,
    /** 10C 主体者名 */
    val subject: String?,
    /** 10D 主体者鍵識別子 */
    val subjectKeyIdentifier: ByteArray?,
) {
    companion object {
        fun parse(record: ByteArray): LicenseSignatureRecord {
            val f = LicenseTlv.parse(record)
            fun ascii(tag: Int) =
                f.find(tag)?.value?.let(JisText::decodeJisX0201)?.takeIf { it.isNotBlank() }
            return LicenseSignatureRecord(
                signature = f.find(0x108)?.value ?: ByteArray(0),
                serialNumber = ascii(0x109),
                issuer = ascii(0x10B),
                subject = ascii(0x10C),
                subjectKeyIdentifier = f.find(0x10D)?.value?.takeIf { it.isNotEmpty() },
            )
        }
    }
}

/** JPEG2000（JP2）のヘッダから画像サイズだけ読む。デコードは [com.example.driver_license_mobile.ui.Jp2Decoder] 側。 */
data class Jp2Info(val width: Int, val height: Int, val components: Int) {
    companion object {
        fun parse(b: ByteArray): Jp2Info? {
            // 'ihdr' box: HEIGHT(4) WIDTH(4) NC(2) ...
            val idx = indexOf(b, byteArrayOf(0x69, 0x68, 0x64, 0x72))
            if (idx < 0 || idx + 14 > b.size) return null
            fun u32(o: Int) =
                ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
                        ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

            val h = u32(idx + 4)
            val w = u32(idx + 8)
            val nc = ((b[idx + 12].toInt() and 0xFF) shl 8) or (b[idx + 13].toInt() and 0xFF)
            return Jp2Info(w, h, nc)
        }

        private fun indexOf(b: ByteArray, pat: ByteArray): Int {
            outer@ for (i in 0..b.size - pat.size) {
                for (j in pat.indices) if (b[i + j] != pat[j]) continue@outer
                return i
            }
            return -1
        }
    }
}
