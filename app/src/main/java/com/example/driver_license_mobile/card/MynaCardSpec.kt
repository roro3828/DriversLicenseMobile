package com.example.driver_license_mobile.card

import com.example.driver_license_mobile.apdu.hexToBytes

/** マイナンバーカード上のアプリケーションとファイル ID。docs/driver.md・docs/myna.md 参照。 */
object MynaAid {
    /** 警察のカードAP（インスタンスAID）。仕様書 別紙3 2(2)イ */
    val POLICE_LICENSE: ByteArray = "A0 00 00 02 31 06 00 00 00 00 00 00 00 00 00 00".hexToBytes()

    /** 券面事項入力補助AP */
    val KENMEN_HOJO: ByteArray = "D3 92 10 00 31 00 01 01 04 08".hexToBytes()
}

/** 警察のカードAP 配下の EF */
object LicenseEf {
    const val PIN = 0x0006          // IEF01 暗証番号（4桁、試行10回）
    const val PIN_SETTING = 0x001A  // WEF01 暗証番号設定（FREE）
    const val LICENSE = 0x001B      // WEF02 免許情報記録（5845バイト、PIN）
    const val SIGNATURE = 0x001C    // WEF03 電子署名（584バイト、PIN）

    const val LICENSE_SIZE = 5845
    const val SIGNATURE_SIZE = 584

    /** 暗証番号を設定しない場合のデフォルト PIN `****` */
    val DEFAULT_PIN: ByteArray = "****".toByteArray(Charsets.US_ASCII)
}

/** 券面事項入力補助AP 配下の EF */
object KenmenEf {
    const val ATTRIBUTES = 0x0002       // 4属性（氏名・住所・生年月日・性別）
    const val ATTR_SIGNATURE = 0x0003   // ハッシュと署名
    const val CA_PUBLIC_KEY = 0x0004    // CA公開鍵（CV証明書風）
    const val CARD_PUBLIC_KEY = 0x0007  // カード公開鍵
    const val PIN_HOJO = 0x0011         // 券面事項入力補助用暗証番号（4桁）
    const val PIN_B = 0x0015            // 暗証番号B（生年月日6桁＋有効期限西暦4桁＋セキュリティコード4桁）
}

object MynaIns {
    const val SELECT = 0xA4
    const val READ_BINARY = 0xB0
    const val VERIFY = 0x20

    /** カード秘密鍵による署名（券面事項入力補助AP）。CLA=80 */
    const val COMPUTE_SIGNATURE = 0x2A
}
