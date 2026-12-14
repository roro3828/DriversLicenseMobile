package com.example.driver_license_mobile.verify

import com.example.driver_license_mobile.apdu.toHex
import com.example.driver_license_mobile.card.LicenseEf
import com.example.driver_license_mobile.model.LicenseSignatureRecord
import com.example.driver_license_mobile.verify.RsaSignatureInspector.DataVariant
import com.example.driver_license_mobile.verify.RsaSignatureInspector.Result
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Date

/** 免許情報（001B）の電子署名の検証結果 */
data class LicenseVerification(
    val status: Status,
    /** 署名した都道府県公安委員会の証明書 */
    val signer: X509Certificate? = null,
    /** 信頼の起点（NPA ICDL Root CA） */
    val root: X509Certificate? = null,
    /** 現在時刻で有効期限切れの証明書がチェーンにある */
    val expiredInChain: Boolean = false,
    /** 一致した署名形式（例: "PKCS#1 v1.5 + DigestInfo(SHA-256) / 001B 全体"） */
    val scheme: String? = null,
    /** 切り分け用の診断情報（複数行） */
    val detail: String = "",
) {
    enum class Status(val label: String) {
        VALID("署名は有効（警察庁ルートCAまで検証済み）"),
        SIGNATURE_INVALID("署名者の鍵で署名を開けたが、免許情報のハッシュと一致しません"),
        KEY_MISMATCH("同梱の証明書の公開鍵では署名を開けません"),
        SIGNER_UNKNOWN("署名者の証明書が同梱の証明書にありません"),
        CHAIN_INVALID("署名者の証明書をルートCAまで辿れません"),
        MALFORMED("署名データの形式が不正です"),
    }
}

/**
 * 仕様書 別紙3 4：001B の全データ（5845バイト）の SHA-256 に対する RSA-2048 署名を、
 * 001C の主体者鍵識別子（10D）・シリアル番号（109）に対応する都道府県公安委員会の証明書で検証し、
 * その証明書を NPA ICDL Root CA（自己署名）まで辿る。
 *
 * 実カードで確認した署名形式は **PKCS#1 v1.5（ブロックタイプ1）で、中身は DigestInfo で包まない
 * 生の SHA-256 ハッシュ（32バイト）**。そのため JCA の `SHA256withRSA` では検証できない。
 * 署名は生の RSA で開いて照合し、合格とするのは「SHA-256 / 001B 全体」のみ
 * （DigestInfo 付きは仕様書の読み方として残す）。それ以外の形で一致した場合や不一致の場合は、
 * どこで食い違ったかを [LicenseVerification.detail] に残す。
 */
class LicenseSignatureVerifier(private val trust: TrustStore) {

    fun verify(
        licenseRecord: ByteArray,
        signatureRecord: ByteArray,
        now: Date = Date()
    ): LicenseVerification {
        val diag = mutableListOf<String>()
        diag += "001B: ${licenseRecord.size}バイト（仕様 ${LicenseEf.LICENSE_SIZE}）、SHA-256 ${
            sha256(
                licenseRecord
            ).copyOf(8).toHex()
        }…"
        diag += "001C: ${signatureRecord.size}バイト"

        val sig = runCatching { LicenseSignatureRecord.parse(signatureRecord) }.getOrElse {
            diag += "001C の解析に失敗: ${it.message}"
            return LicenseVerification(
                LicenseVerification.Status.MALFORMED,
                detail = diag.joinToString("\n")
            )
        }
        diag += "署名(108): ${sig.signature.size}バイト、シリアル(109): ${sig.serialNumber}、" +
                "鍵識別子(10D): ${sig.subjectKeyIdentifier?.toHex() ?: "なし"}"
        diag += "主体者(10C): ${sig.subject}"
        if (sig.signature.isEmpty()) {
            return LicenseVerification(
                LicenseVerification.Status.MALFORMED,
                detail = (diag + "タグ108がありません").joinToString("\n")
            )
        }

        val variants = dataVariants(licenseRecord)
        val candidates = buildList {
            sig.subjectKeyIdentifier?.let { addAll(trust.findBySubjectKeyId(it)) }
            sig.serialNumber?.let { addAll(trust.findBySerialHex(it)) }
        }.distinctBy { it.encoded.toHex() }
        if (candidates.isEmpty()) diag += "鍵識別子・シリアルに一致する証明書なし"

        var signer: X509Certificate? = null
        var scheme: String? = null
        var anyHashMismatch = false
        var unexpectedScheme = false
        for (c in candidates) {
            val r = inspect(c, sig.signature, variants)
            diag += "${cn(c)}（serial ${c.serialNumber.toString(16).uppercase()}）: ${describe(r)}"
            if (r is Result.HashMismatch) anyHashMismatch = true
            if (r is Result.Match) {
                if (isAccepted(r)) {
                    signer = c; scheme = r.scheme; break
                } else unexpectedScheme = true
            }
        }

        // 鍵識別子の対応が想定と違う場合に備え、同梱の全証明書で試す
        if (signer == null && !anyHashMismatch && !unexpectedScheme) {
            for (c in trust.certificates) {
                if (c in candidates) continue
                val r = inspect(c, sig.signature, variants)
                if (r is Result.BadPadding) continue
                diag += "（全証明書から）${cn(c)}: ${describe(r)}"
                if (r is Result.HashMismatch) anyHashMismatch = true
                if (r is Result.Match) {
                    if (isAccepted(r)) {
                        signer = c; scheme = r.scheme; break
                    } else unexpectedScheme = true
                }
            }
        }

        if (signer == null) {
            val status = when {
                anyHashMismatch || unexpectedScheme -> LicenseVerification.Status.SIGNATURE_INVALID
                candidates.isEmpty() -> LicenseVerification.Status.SIGNER_UNKNOWN
                else -> LicenseVerification.Status.KEY_MISMATCH
            }
            return LicenseVerification(
                status,
                signer = candidates.firstOrNull(),
                detail = diag.joinToString("\n")
            )
        }

        val chain = buildChain(signer)
            ?: return LicenseVerification(
                LicenseVerification.Status.CHAIN_INVALID,
                signer = signer,
                scheme = scheme,
                detail = diag.joinToString("\n"),
            )

        val expired = chain.any { runCatching { it.checkValidity(now) }.isFailure }
        return LicenseVerification(
            LicenseVerification.Status.VALID,
            signer = signer,
            root = chain.last(),
            expiredInChain = expired,
            scheme = scheme,
            detail = diag.joinToString("\n"),
        )
    }

    /** 署名対象データの候補。仕様どおりの「001B 全体」を最優先する */
    private fun dataVariants(record: ByteArray): List<DataVariant> = buildList {
        add(DataVariant(VARIANT_FULL, record))
        if (record.size < LicenseEf.LICENSE_SIZE) {
            add(
                DataVariant(
                    "${LicenseEf.LICENSE_SIZE}バイトまで00埋め",
                    record.copyOf(LicenseEf.LICENSE_SIZE)
                )
            )
        }
        val trimmed = record.copyOf(record.indexOfLast { it != 0.toByte() } + 1)
        if (trimmed.size != record.size) add(
            DataVariant(
                "末尾の00を除く（${trimmed.size}バイト）",
                trimmed
            )
        )
    }

    /** 実カードで確認した形式（生の SHA-256）と仕様書の形式（DigestInfo 付き SHA-256）だけを合格とする */
    internal fun isAccepted(m: Result.Match) = m.algorithm == "SHA-256" && m.variant == VARIANT_FULL

    private fun inspect(
        c: X509Certificate,
        signature: ByteArray,
        variants: List<DataVariant>
    ): Result {
        val key = c.publicKey as? RSAPublicKey ?: return Result.BadPadding("RSA 鍵ではない")
        return RsaSignatureInspector.inspect(key, signature, variants)
    }

    private fun describe(r: Result): String = when (r) {
        is Result.Match -> if (isAccepted(r)) "一致（${r.scheme}）" else "想定外の形式で一致（${r.scheme}）。不合格とする"
        is Result.HashMismatch -> "パディング正常・ハッシュ不一致（${r.format}、署名内 ${
            r.signedHash.copyOf(
                minOf(8, r.signedHash.size)
            ).toHex()
        }…）"

        is Result.BadPadding -> "署名を開けない（復号先頭 ${r.head}）"
    }

    private fun cn(c: X509Certificate) =
        c.subjectX500Principal.name.split(",").firstOrNull { it.trim().startsWith("CN=") }
            ?.substringAfter("CN=")
            ?: c.subjectX500Principal.name

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

    private companion object {
        const val VARIANT_FULL = "001B 全体"
    }

    /** [leaf] から自己署名ルートまでのチェーン。辿れなければ null。 */
    internal fun buildChain(leaf: X509Certificate, maxDepth: Int = 5): List<X509Certificate>? {
        val chain = mutableListOf(leaf)
        var current = leaf
        repeat(maxDepth) {
            if (isSelfSigned(current)) return chain
            val issuer =
                trust.findIssuers(current).firstOrNull { verifiedBy(current, it) } ?: return null
            chain += issuer
            current = issuer
        }
        return null
    }

    private fun isSelfSigned(c: X509Certificate) =
        c.subjectX500Principal == c.issuerX500Principal && verifiedBy(c, c)

    private fun verifiedBy(cert: X509Certificate, issuer: X509Certificate): Boolean =
        runCatching { cert.verify(issuer.publicKey); true }.getOrDefault(false)
}
