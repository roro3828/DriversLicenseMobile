package com.example.driver_license_mobile

import com.example.driver_license_mobile.apdu.hexToBytes
import com.example.driver_license_mobile.card.LicenseCardData
import com.example.driver_license_mobile.card.LicenseEf
import com.example.driver_license_mobile.tlv.BerTlv
import com.example.driver_license_mobile.tlv.LicenseTlv
import java.io.ByteArrayOutputStream

/** docs/driver.md の解析結果に合わせたテスト用データ（免許番号・写真はダミー） */
object TestData {
    val fakePhoto: ByteArray = run {
        // 'jP  ' signature box + ftyp + jp2h/ihdr(480x384, 1 comp) の最小ヘッダ + ダミー
        val ihdr = "00000016 69686472 000001E0 00000180 0001 07 07 00 00".hexToBytes()
        val jp2h = "0000001E 6A703268".hexToBytes() + ihdr
        ("0000000C 6A502020 0D0A870A".hexToBytes() + jp2h).copyOf(2000).also {
            it[1998] = 0xFF.toByte(); it[1999] = 0xD9.toByte()
        }
    }

    fun licenseRecord(): ByteArray {
        val entries = mutableListOf<Pair<Int, ByteArray>>()
        for (tag in 0xC2..0x106) {
            val v = when (tag) {
                0xC4 -> "24 3D 24 4E 42 3E".hexToBytes()          // その他
                0xC5 -> "5110120".toByteArray()                  // 令和11年1月20日
                0xC6 -> "34 63 36 40 45 79".hexToBytes()          // 眼鏡等
                0xE7 -> "123456789012".toByteArray()
                0xEA -> "5050915".toByteArray()
                in 0xEC..0xFA -> byteArrayOf(if (tag == 0xED) 1 else 0)
                else -> ByteArray(0)
            }
            entries += tag to v
        }
        entries += 0x107 to fakePhoto
        return LicenseTlv.encode(entries, padTo = LicenseEf.LICENSE_SIZE)
    }

    fun signatureRecord(signature: ByteArray = ByteArray(256) { 0x5F }, ski: ByteArray = AICHI_SKI): ByteArray =
        LicenseTlv.encode(
            listOf(
                0x108 to signature,
                0x109 to "3330303030313037".toByteArray(),
                0x10A to ByteArray(0),
                0x10B to "OU=NPA ICDL Root CA,OU=National Police Agency,O=Japanese Government,C=JP".toByteArray(),
                0x10C to "CN=Aichi PPSC,OU=Prefectural Public Safety Commissions for ICDL,OU=National Police Agency,O=Japanese Government,C=JP".toByteArray(),
                0x10D to ski,
            ),
            padTo = 584,
        )

    val AICHI_SKI = "B0 90 B4 80 78 6C 15 07 2C A2 1A D8 1D 58 1B 52 B0 2B AA 9A".hexToBytes()

    fun cardData() = LicenseCardData(
        readAtEpochMillis = 0,
        pinSetting = "C1 01 01".hexToBytes(),
        licenseRecord = licenseRecord(),
        signatureRecord = signatureRecord(),
    )

    /** 標準 BER の TLV を作る（多バイトタグはそのまま big-endian で書く） */
    fun ber(tag: Int, value: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val tagBytes = generateSequence(tag) { it ushr 8 }.takeWhile { it != 0 }.map { (it and 0xFF).toByte() }.toList().reversed()
        tagBytes.forEach { out.write(it.toInt()) }
        out.write(BerTlv.encodeLength(value.size))
        out.write(value)
        return out.toByteArray()
    }
}
