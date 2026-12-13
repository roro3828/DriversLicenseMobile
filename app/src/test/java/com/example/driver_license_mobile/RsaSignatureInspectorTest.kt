package com.example.driver_license_mobile

import com.example.driver_license_mobile.card.MynaLicenseReader
import com.example.driver_license_mobile.verify.RsaSignatureInspector
import com.example.driver_license_mobile.verify.RsaSignatureInspector.DataVariant
import com.example.driver_license_mobile.verify.RsaSignatureInspector.Result
import com.example.driver_license_mobile.verify.LicenseSignatureVerifier
import com.example.driver_license_mobile.verify.TrustStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPublicKey

class RsaSignatureInspectorTest {
    private val kp: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
    private val pub = kp.public as RSAPublicKey
    private val record = TestData.licenseRecord()
    private val trimmed = record.copyOf(record.indexOfLast { it != 0.toByte() } + 1)
    private val variants = listOf(DataVariant("全体", record), DataVariant("末尾除く", trimmed))

    private fun signStd(data: ByteArray) =
        Signature.getInstance("SHA256withRSA").run { initSign(kp.private); update(data); sign() }

    private fun signRaw(payload: ByteArray) =
        Signature.getInstance("NONEwithRSA").run { initSign(kp.private); update(payload); sign() }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)

    @Test
    fun standardSha256WithRsa() {
        val r = RsaSignatureInspector.inspect(pub, signStd(record), variants)
        assertEquals("PKCS#1 v1.5 + DigestInfo(SHA-256) / 全体", (r as Result.Match).scheme)
    }

    @Test
    fun rawHashWithoutDigestInfo() {
        val r = RsaSignatureInspector.inspect(pub, signRaw(sha256(record)), variants)
        assertEquals("PKCS#1 v1.5 + 生のSHA-256（DigestInfo なし） / 全体", (r as Result.Match).scheme)
    }

    @Test
    fun signedOverTrimmedData() {
        val r = RsaSignatureInspector.inspect(pub, signStd(trimmed), variants)
        assertEquals("PKCS#1 v1.5 + DigestInfo(SHA-256) / 末尾除く", (r as Result.Match).scheme)
    }

    @Test
    fun otherDigest() {
        val sig = Signature.getInstance("SHA1withRSA").run { initSign(kp.private); update(record); sign() }
        val r = RsaSignatureInspector.inspect(pub, sig, variants)
        assertEquals("PKCS#1 v1.5 + DigestInfo(SHA-1) / 全体", (r as Result.Match).scheme)
    }

    @Test
    fun rightKeyWrongData() {
        val r = RsaSignatureInspector.inspect(pub, signStd(record.copyOf().also { it[10] = 0x7F }), variants)
        assertTrue(r.toString(), r is Result.HashMismatch && r.format == "PKCS#1 v1.5 + DigestInfo(SHA-256)")
    }

    @Test
    fun wrongKey() {
        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val sig = Signature.getInstance("SHA256withRSA").run { initSign(other.private); update(record); sign() }
        assertTrue(RsaSignatureInspector.inspect(pub, sig, variants) is Result.BadPadding)
    }

    @Test
    fun onlySha256OverWholeRecordIsAccepted() {
        val v = LicenseSignatureVerifier(TrustStore(emptyList()))
        // 実カードで確認した形式
        assertTrue(v.isAccepted(Result.Match(digestInfo = false, algorithm = "SHA-256", variant = "001B 全体")))
        // 仕様書どおりの形式
        assertTrue(v.isAccepted(Result.Match(digestInfo = true, algorithm = "SHA-256", variant = "001B 全体")))
        assertFalse(v.isAccepted(Result.Match(digestInfo = true, algorithm = "SHA-1", variant = "001B 全体")))
        assertFalse(v.isAccepted(Result.Match(digestInfo = false, algorithm = "SHA-256", variant = "末尾の00を除く（2203バイト）")))
    }

    @Test
    fun digestInfoHelperMatchesJca() {
        // MynaLicenseReader.sha256DigestInfo は JCA の SHA256withRSA と同じ DigestInfo を作る
        val r = RsaSignatureInspector.inspect(pub, signRaw(MynaLicenseReader.sha256DigestInfo(sha256(record))), variants)
        assertEquals("PKCS#1 v1.5 + DigestInfo(SHA-256) / 全体", (r as Result.Match).scheme)
    }
}
