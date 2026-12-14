package com.example.driver_license_mobile.verify

import com.example.driver_license_mobile.card.KenmenRawData
import com.example.driver_license_mobile.card.MynaLicenseReader
import com.example.driver_license_mobile.model.KenmenAttributes
import com.example.driver_license_mobile.tlv.BerTlv
import com.example.driver_license_mobile.tlv.Tlv
import com.example.driver_license_mobile.tlv.find
import java.math.BigInteger
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.RSAPublicKeySpec

/**
 * 券面事項入力補助AP のデータ検証結果（docs/driver.md「券面事項入力補助AP」）。
 *
 * ```
 * 上位CA ──(5F37)──▶ 0004 CA公開鍵          ← 上位CAの鍵が無いので未検証
 *                      ├─(DF52)─▶ 0007 カード公開鍵 ──(80 2A 応答)──▶ チャレンジ
 *                      └─(DF33)─▶ 0003 DF31 ‖ DF32
 *                                          └─ DF32 = SHA-256(0002 の DF22〜DF25)
 * ```
 * 各項目は true=成立 / false=不成立 / null=データがなく未検証。
 */
data class KenmenVerification(
    val attributesHashMatches: Boolean?,
    val attributesSignedByCa: Boolean?,
    val cardKeySignedByCa: Boolean?,
    val cardAuthenticated: Boolean?,
) {
    /** カード内で確認できる範囲がすべて成立 */
    val allPassed: Boolean
        get() = listOf(
            attributesHashMatches,
            attributesSignedByCa,
            cardKeySignedByCa,
            cardAuthenticated
        ).all { it == true }
}

object KenmenVerifier {

    fun verify(raw: KenmenRawData): KenmenVerification {
        val attrs = runCatching { KenmenAttributes.parse(raw.attributes) }.getOrNull()
        val caKey = raw.caPublicKey?.let { runCatching { parseCaPublicKey(it) }.getOrNull() }
        val cardKeyTlv = raw.cardPublicKey?.let { runCatching { parseCardKey(it) }.getOrNull() }
        val sigTlvs = raw.attributeSignature?.let {
            runCatching {
                BerTlv.parseOne(it).children()
            }.getOrNull()
        }

        // DF32 = SHA-256(DF22..DF25)
        val hashOk = if (attrs?.hashedRange != null && sigTlvs != null) {
            val df32 = sigTlvs.find(0xDF32)?.value
            df32 != null && MynaLicenseReader.sha256(raw.attributes.sliceArray(attrs.hashedRange))
                .contentEquals(df32)
        } else null

        // DF33 = Sign_CA(SHA-256(DF31 TLV ‖ DF32 TLV))
        val attrSigOk = if (caKey != null && sigTlvs != null) {
            val df31 = sigTlvs.find(0xDF31)
            val df32 = sigTlvs.find(0xDF32)
            val df33 = sigTlvs.find(0xDF33)
            df31 != null && df32 != null && df33 != null && sha256Rsa(caKey, df31.encoded + df32.encoded, df33.value)
        } else null

        // DF52 = Sign_CA(SHA-256(DF51 TLV))
        val cardKeyOk = if (caKey != null && cardKeyTlv != null) {
            sha256Rsa(caKey, cardKeyTlv.df51.encoded, cardKeyTlv.df52.value)
        } else null

        // 80 2A の応答 = Sign_card(DigestInfo(challenge))
        val cardAuthOk =
            if (cardKeyTlv != null && raw.challengeDigestInfo != null && raw.challengeSignature != null) {
                runCatching {
                    Signature.getInstance("NONEwithRSA").run {
                        initVerify(cardKeyTlv.publicKey)
                        update(raw.challengeDigestInfo)
                        verify(raw.challengeSignature)
                    }
                }.getOrDefault(false)
            } else null

        return KenmenVerification(hashOk, attrSigOk, cardKeyOk, cardAuthOk)
    }

    private class CardKey(val df51: Tlv, val df52: Tlv, val publicKey: PublicKey)

    /** EF 0007: FF50 { DF51 { 90 e, 91 n }, DF52 sig } */
    private fun parseCardKey(b: ByteArray): CardKey {
        val root = BerTlv.parseOne(b)
        val c = root.children()
        val df51 = c.find(0xDF51)!!
        val df52 = c.find(0xDF52)!!
        val k = df51.children()
        return CardKey(df51, df52, rsaKey(k.find(0x91)!!.value, k.find(0x90)!!.value))
    }

    /** EF 0004: 7F21 { 5F4E { 識別子16B ×2, 90 e, 91 n }, 5F37 sig } */
    internal fun parseCaPublicKey(b: ByteArray): PublicKey {
        val body = BerTlv.parseOne(b).children().find(0x5F4E)!!
        val v = body.value
        val items = runCatching { BerTlv.parseAll(v, 32) }.getOrNull()
            ?.takeIf { it.find(0x90) != null && it.find(0x91) != null }
            ?: run {
                // 識別子の長さが想定と違う場合に備えて "90 03" を探す
                val i =
                    (0 until v.size - 1).first { v[it] == 0x90.toByte() && v[it + 1] == 0x03.toByte() }
                BerTlv.parseAll(v, i)
            }
        return rsaKey(items.find(0x91)!!.value, items.find(0x90)!!.value)
    }

    private fun rsaKey(n: ByteArray, e: ByteArray): PublicKey =
        KeyFactory.getInstance("RSA")
            .generatePublic(RSAPublicKeySpec(BigInteger(1, n), BigInteger(1, e)))

    private fun sha256Rsa(key: PublicKey, data: ByteArray, sig: ByteArray): Boolean = runCatching {
        Signature.getInstance("SHA256withRSA").run { initVerify(key); update(data); verify(sig) }
    }.getOrDefault(false)
}
