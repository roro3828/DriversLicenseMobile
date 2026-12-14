package com.example.driver_license_mobile.card

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * カードから読んだ EF の生データ。
 *
 * 表示用に解釈したデータではなく **EF のバイト列そのもの** を保存する。理由:
 * - 電子署名（001C）は 001B の全バイトに対するものなので、1 バイトでも変えると検証できなくなる
 * - 将来 HCE でカードを模擬するとき、そのまま READ BINARY の応答として返せる
 */
class LicenseCardData(
    val readAtEpochMillis: Long,
    /** EF 001A */
    val pinSetting: ByteArray,
    /** EF 001B（5845バイト） */
    val licenseRecord: ByteArray,
    /** EF 001C（584バイト） */
    val signatureRecord: ByteArray,
    val kenmen: KenmenRawData? = null,
)

/** 券面事項入力補助AP から読んだ生データ */
class KenmenRawData(
    /** EF 0002 */
    val attributes: ByteArray,
    /** EF 0003 */
    val attributeSignature: ByteArray?,
    /** EF 0004 */
    val caPublicKey: ByteArray?,
    /** EF 0007 */
    val cardPublicKey: ByteArray?,
    /** `80 2A` に送った DigestInfo と、その応答（カードによる署名） */
    val challengeDigestInfo: ByteArray?,
    val challengeSignature: ByteArray?,
)

/** 保存用の単純なバイナリ形式。暗号化は [com.example.driver_license_mobile.storage.SecureLicenseStore] が行う。 */
object LicenseCardDataCodec {
    private const val MAGIC = 0x4D4C4344 // "MLCD"
    private const val VERSION = 1

    fun encode(d: LicenseCardData): ByteArray {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { o ->
            o.writeInt(MAGIC); o.writeInt(VERSION)
            o.writeLong(d.readAtEpochMillis)
            o.writeBytes(d.pinSetting); o.writeBytes(d.licenseRecord); o.writeBytes(d.signatureRecord)
            val k = d.kenmen
            o.writeBoolean(k != null)
            if (k != null) {
                o.writeBytes(k.attributes); o.writeBytes(k.attributeSignature); o.writeBytes(k.caPublicKey)
                o.writeBytes(k.cardPublicKey); o.writeBytes(k.challengeDigestInfo); o.writeBytes(k.challengeSignature)
            }
        }
        return bos.toByteArray()
    }

    fun decode(b: ByteArray): LicenseCardData {
        DataInputStream(ByteArrayInputStream(b)).use { i ->
            require(i.readInt() == MAGIC) { "bad magic" }
            val ver = i.readInt()
            require(ver == VERSION) { "unsupported version $ver" }
            val readAt = i.readLong()
            val pin = i.readBytesOrNull()!!
            val lic = i.readBytesOrNull()!!
            val sig = i.readBytesOrNull()!!
            val kenmen = if (i.readBoolean()) KenmenRawData(
                attributes = i.readBytesOrNull()!!,
                attributeSignature = i.readBytesOrNull(),
                caPublicKey = i.readBytesOrNull(),
                cardPublicKey = i.readBytesOrNull(),
                challengeDigestInfo = i.readBytesOrNull(),
                challengeSignature = i.readBytesOrNull(),
            ) else null
            return LicenseCardData(readAt, pin, lic, sig, kenmen)
        }
    }

    private fun DataOutputStream.writeBytes(b: ByteArray?) {
        if (b == null) {
            writeInt(-1); return
        }
        writeInt(b.size); write(b)
    }

    private fun DataInputStream.readBytesOrNull(): ByteArray? {
        val n = readInt()
        if (n < 0) return null
        return ByteArray(n).also { readFully(it) }
    }
}
