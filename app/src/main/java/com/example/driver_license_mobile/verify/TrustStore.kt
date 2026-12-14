package com.example.driver_license_mobile.verify

import com.example.driver_license_mobile.apdu.toHex
import com.example.driver_license_mobile.tlv.BerTlv
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64

/**
 * 署名検証に使う証明書の集合。
 *
 * アプリには https://github.com/roro3828/JapanCACerts の police ディレクトリの PEM を
 * assets/certs/police に同梱している（NPA ICDL Root CA と各都道府県公安委員会の証明書）。
 */
class TrustStore(val certificates: List<X509Certificate>) {

    fun findBySubjectKeyId(ski: ByteArray): List<X509Certificate> =
        certificates.filter { subjectKeyId(it)?.contentEquals(ski) == true }

    /** 001C のシリアル番号（例 "3330303030313037"）は証明書シリアルの16進表記 */
    fun findBySerialHex(serialHex: String): List<X509Certificate> =
        certificates.filter {
            it.serialNumber.toByteArray().dropLeadingZero().toHex()
                .equals(serialHex, ignoreCase = true)
        }

    /** [cert] の発行者候補（主体者名一致、AKI があれば SKI も一致） */
    fun findIssuers(cert: X509Certificate): List<X509Certificate> {
        val aki = authorityKeyId(cert)
        return certificates.filter { c ->
            c.subjectX500Principal == cert.issuerX500Principal &&
                    (aki == null || subjectKeyId(c)?.contentEquals(aki) != false)
        }
    }

    companion object {
        fun fromPem(streams: List<InputStream>): TrustStore {
            val cf = CertificateFactory.getInstance("X.509")
            val certs = streams.flatMap { s ->
                s.use { readPemBlocks(it.readBytes().toString(Charsets.US_ASCII)) }
                    .map { cf.generateCertificate(ByteArrayInputStream(it)) as X509Certificate }
            }
            return TrustStore(certs.distinctBy { it.encoded.toHex() })
        }

        internal fun readPemBlocks(text: String): List<ByteArray> {
            val re = Regex(
                "-----BEGIN CERTIFICATE-----(.*?)-----END CERTIFICATE-----",
                RegexOption.DOT_MATCHES_ALL
            )
            return re.findAll(text).map { Base64.getMimeDecoder().decode(it.groupValues[1].trim()) }
                .toList()
        }

        /** X509v3 Subject Key Identifier (2.5.29.14) */
        fun subjectKeyId(cert: X509Certificate): ByteArray? {
            val ext = cert.getExtensionValue("2.5.29.14") ?: return null
            // OCTET STRING { OCTET STRING keyIdentifier }
            val outer = BerTlv.parseOne(ext)
            return BerTlv.parseOne(outer.value).value
        }

        /** X509v3 Authority Key Identifier (2.5.29.35) の keyIdentifier [0] */
        fun authorityKeyId(cert: X509Certificate): ByteArray? {
            val ext = cert.getExtensionValue("2.5.29.35") ?: return null
            val outer = BerTlv.parseOne(ext)
            val seq = BerTlv.parseOne(outer.value)
            return seq.children().firstOrNull { it.tag == 0x80 }?.value
        }

        private fun ByteArray.dropLeadingZero(): ByteArray =
            if (size > 1 && this[0] == 0.toByte()) copyOfRange(1, size) else this
    }
}
