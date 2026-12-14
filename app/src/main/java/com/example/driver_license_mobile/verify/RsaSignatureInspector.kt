package com.example.driver_license_mobile.verify

import com.example.driver_license_mobile.apdu.toHex
import com.example.driver_license_mobile.tlv.BerTlv
import java.math.BigInteger
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey

/**
 * RSA 署名を公開鍵で「開いて」中身を調べる。
 *
 * `Signature.verify` は成否しか返さないので、失敗したときに
 * - 鍵が違う（PKCS#1 パディングにならない）のか
 * - 鍵は合っているが、署名対象データやハッシュ形式が想定と違うのか
 * を区別できない。ここでは生の RSA 演算（s^e mod n）で復号し、どちらなのかを判定する。
 */
object RsaSignatureInspector {

    sealed interface Result {
        /**
         * 署名が一致した。
         * @param digestInfo ハッシュが DigestInfo で包まれていたか
         * @param algorithm ハッシュ算法（"SHA-256" など）
         * @param variant 一致した署名対象データ（[DataVariant.name]）
         */
        data class Match(val digestInfo: Boolean, val algorithm: String, val variant: String) :
            Result {
            val scheme: String
                get() = (if (digestInfo) "PKCS#1 v1.5 + DigestInfo($algorithm)" else "PKCS#1 v1.5 + 生の$algorithm（DigestInfo なし）") +
                        " / $variant"
        }

        /** パディングは正しい（鍵は合っている）が、ハッシュが一致しない */
        data class HashMismatch(val format: String, val signedHash: ByteArray) : Result

        /** PKCS#1 v1.5 の署名ブロックにならない（鍵が違う） */
        data class BadPadding(val head: String) : Result
    }

    /** 署名対象の候補。名前は表示用 */
    class DataVariant(val name: String, val bytes: ByteArray)

    private val DIGEST_OIDS = mapOf(
        "2B0E03021A" to "SHA-1",
        "608648016503040204" to "SHA-224",
        "608648016503040201" to "SHA-256",
        "608648016503040202" to "SHA-384",
        "608648016503040203" to "SHA-512",
    )

    private val RAW_HASH_BY_LENGTH =
        mapOf(20 to "SHA-1", 28 to "SHA-224", 32 to "SHA-256", 48 to "SHA-384", 64 to "SHA-512")

    fun inspect(key: RSAPublicKey, signature: ByteArray, variants: List<DataVariant>): Result {
        val em = open(key, signature) ?: return Result.BadPadding("署名値が法 n 以上")
        val payload = pkcs1Type1Payload(em) ?: return Result.BadPadding(em.copyOf(8).toHex(" "))

        // DigestInfo ::= SEQUENCE { SEQUENCE { OID, NULL }, OCTET STRING }
        val digestInfo = runCatching {
            val seq = BerTlv.parseOne(payload)
            require(seq.tag == 0x30 && seq.end == payload.size)
            val (alg, hash) = seq.children()
            require(hash.tag == 0x04)
            val oid = alg.children().first { it.tag == 0x06 }.value.toHex()
            (DIGEST_OIDS[oid] ?: "OID $oid") to hash.value
        }.getOrNull()

        val algorithm: String
        val signedHash: ByteArray
        if (digestInfo != null) {
            algorithm = digestInfo.first; signedHash = digestInfo.second
        } else {
            algorithm = RAW_HASH_BY_LENGTH[payload.size]
                ?: return Result.HashMismatch(
                    "PKCS#1 v1.5、中身は未知の形式（${payload.size}バイト）",
                    payload
                )
            signedHash = payload
        }
        val format =
            if (digestInfo != null) "PKCS#1 v1.5 + DigestInfo($algorithm)" else "PKCS#1 v1.5 + 生の$algorithm（DigestInfo なし）"

        val md = runCatching { MessageDigest.getInstance(algorithm) }.getOrNull()
            ?: return Result.HashMismatch("$format（未対応のハッシュ）", signedHash)
        for (v in variants) {
            if (md.digest(v.bytes)
                    .contentEquals(signedHash)
            ) return Result.Match(digestInfo != null, algorithm, v.name)
        }
        return Result.HashMismatch(format, signedHash)
    }

    /** s^e mod n を k バイト（法の長さ）に左詰めで返す */
    internal fun open(key: RSAPublicKey, signature: ByteArray): ByteArray? {
        val n = key.modulus
        val s = BigInteger(1, signature)
        if (s >= n) return null
        val k = (n.bitLength() + 7) / 8
        val m = s.modPow(key.publicExponent, n).toByteArray()
        val out = ByteArray(k)
        val src = if (m.size > k) m.copyOfRange(m.size - k, m.size) else m
        src.copyInto(out, k - src.size)
        return out
    }

    /** `00 01 FF…FF 00 payload`（FF は8バイト以上）なら payload */
    internal fun pkcs1Type1Payload(em: ByteArray): ByteArray? {
        if (em.size < 11 || em[0] != 0.toByte() || em[1] != 1.toByte()) return null
        var i = 2
        while (i < em.size && em[i] == 0xFF.toByte()) i++
        if (i - 2 < 8 || i >= em.size || em[i] != 0.toByte()) return null
        return em.copyOfRange(i + 1, em.size)
    }
}
