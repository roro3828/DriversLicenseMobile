package com.example.driver_license_mobile

import com.example.driver_license_mobile.card.KenmenRawData
import com.example.driver_license_mobile.card.MynaLicenseReader
import com.example.driver_license_mobile.model.KenmenAttributes
import com.example.driver_license_mobile.verify.KenmenVerifier
import com.example.driver_license_mobile.verify.LicenseSignatureVerifier
import com.example.driver_license_mobile.verify.LicenseVerification
import com.example.driver_license_mobile.verify.TrustStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey

class VerifyTest {
    private val trust: TrustStore by lazy {
        val dir = File("src/main/assets/certs/police")
        TrustStore.fromPem(dir.listFiles { f -> f.name.endsWith(".pem") }!!.sortedBy { it.name }.map { it.inputStream() })
    }

    @Test
    fun bundledCertsChainToNpaRoot() {
        assertTrue(trust.certificates.size >= 170)
        val aichi = trust.findBySubjectKeyId(TestData.AICHI_SKI).single()
        assertTrue(aichi.subjectX500Principal.name.startsWith("CN=Aichi PPSC"))
        assertEquals(aichi, trust.findBySerialHex("3330303030313037").single())

        val chain = LicenseSignatureVerifier(trust).buildChain(aichi)
        assertNotNull(chain)
        assertTrue(chain!!.last().subjectX500Principal.name.contains("NPA ICDL Root CA"))
    }

    @Test
    fun everyPpscCertChains() {
        val v = LicenseSignatureVerifier(trust)
        val unchained = trust.certificates.filter { v.buildChain(it) == null }
        assertTrue("unchained: ${unchained.map { it.subjectX500Principal }}", unchained.isEmpty())
    }

    @Test
    fun forgedSignatureIsRejected() {
        // 0x5F の並びはどの鍵でも PKCS#1 にならない
        val r = LicenseSignatureVerifier(trust).verify(TestData.licenseRecord(), TestData.signatureRecord())
        assertEquals(LicenseVerification.Status.KEY_MISMATCH, r.status)
        assertTrue(r.detail, r.detail.contains("Aichi PPSC"))
    }

    @Test
    fun unknownSigner() {
        val r = LicenseSignatureVerifier(trust).verify(TestData.licenseRecord(), TestData.signatureRecord(ski = ByteArray(20)))
        // SKI 不一致でもシリアル番号で候補が見つかる
        assertEquals(LicenseVerification.Status.KEY_MISMATCH, r.status)
        assertEquals("Aichi PPSC", r.signer!!.subjectX500Principal.name.substringAfter("CN=").substringBefore(","))
    }

    /** docs/driver.md の券面事項入力補助AP の構造を自前の鍵で作り、検証ロジックを確かめる */
    @Test
    fun kenmenChain() {
        val gen = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val ca = gen.generateKeyPair()
        val card = gen.generateKeyPair()
        fun sign(kp: java.security.KeyPair, data: ByteArray) =
            Signature.getInstance("SHA256withRSA").run { initSign(kp.private); update(data); sign() }
        fun unsigned(b: BigInteger) = b.toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }

        val caPub = ca.public as RSAPublicKey
        val ef0004 = TestData.ber(
            0x7F21,
            TestData.ber(
                0x5F4E,
                "5000033".toByteArray() + byteArrayOf(8, 5) + "001".toByteArray() + ByteArray(4) +
                    "2310031".toByteArray() + byteArrayOf(8, 5) + "000".toByteArray() + ByteArray(4) +
                    TestData.ber(0x90, unsigned(caPub.publicExponent)) + TestData.ber(0x91, unsigned(caPub.modulus)),
            ) + TestData.ber(0x5F37, ByteArray(256)),
        ) + ByteArray(40) { -1 }

        val cardPub = card.public as RSAPublicKey
        val df51 = TestData.ber(0xDF51, TestData.ber(0x90, unsigned(cardPub.publicExponent)) + TestData.ber(0x91, unsigned(cardPub.modulus)))
        val ef0007 = TestData.ber(0xFF50, df51 + TestData.ber(0xDF52, sign(ca, df51))) + ByteArray(40) { -1 }

        val items = TestData.ber(0xDF22, "テスト 太郎".toByteArray()) + TestData.ber(0xDF23, "東京都千代田区".toByteArray()) +
            TestData.ber(0xDF24, "19900101".toByteArray()) + TestData.ber(0xDF25, "1".toByteArray())
        val ef0002 = TestData.ber(0xFF20, TestData.ber(0xDF21, ByteArray(8)) + items) + ByteArray(100) { -1 }

        val df31 = TestData.ber(0xDF31, ByteArray(32) { 7 })
        val df32 = TestData.ber(0xDF32, MynaLicenseReader.sha256(items))
        val ef0003 = TestData.ber(0xFF30, df31 + df32 + TestData.ber(0xDF33, sign(ca, df31 + df32))) + ByteArray(40) { -1 }

        val digestInfo = MynaLicenseReader.sha256DigestInfo(ByteArray(32) { 3 })
        val response = Signature.getInstance("NONEwithRSA").run { initSign(card.private); update(digestInfo); sign() }

        val raw = KenmenRawData(ef0002, ef0003, ef0004, ef0007, digestInfo, response)
        val v = KenmenVerifier.verify(raw)
        assertTrue(v.toString(), v.allPassed)

        val a = KenmenAttributes.parse(ef0002)
        assertEquals("テスト 太郎", a.name)
        assertEquals("男", a.sexLabel)
        assertEquals("1990年1月1日", a.birthDateLabel)

        // 氏名を1バイト変えるとハッシュが合わない
        val tampered = ef0002.copyOf().also { it[30] = (it[30] + 1).toByte() }
        assertFalse(KenmenVerifier.verify(KenmenRawData(tampered, ef0003, ef0004, ef0007, digestInfo, response)).attributesHashMatches!!)
    }
}
