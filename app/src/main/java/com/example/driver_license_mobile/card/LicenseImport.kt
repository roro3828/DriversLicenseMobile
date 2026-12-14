package com.example.driver_license_mobile.card

/**
 * エクスポートしたバイナリ（EF 001B / 001C の生データ）を取り込む。
 *
 * - 免許情報は 5845 バイト以下、電子署名は 584 バイト以下だけ受け付ける
 * - 足りない分は末尾を 0 で埋めて EF と同じ大きさにする。こうしておくと HCE はそのまま READ BINARY で返せる
 * - 署名は 001B 全体に対するものなので、片方だけ取り込んでももう片方は保持する（検証は合わなくなる）
 *
 * 取り込んだデータが正しい TLV とは限らない。解釈は呼び出し側（[com.example.driver_license_mobile.LicenseViewData]）で
 * 試み、失敗しても保存はする。
 */
object LicenseImport {
    /** 暗証番号設定。HCE は保存値によらず常に `C1 01 01` を返すが、保存データにも同じ値を入れておく */
    val DEFAULT_PIN_SETTING: ByteArray get() = byteArrayOf(0xC1.toByte(), 0x01, 0x01)

    /** [bytes] が [size] 以下なら、末尾を 0 で埋めて長さ [size] にして返す。超えるときは例外 */
    fun fit(bytes: ByteArray, size: Int): ByteArray {
        require(bytes.size <= size) { "${bytes.size} バイトは上限 $size バイトを超えています" }
        return bytes.copyOf(size) // 不足分は 0 で埋まる
    }

    /** 免許情報だけ差し替える。署名・券面データは [current] があれば引き継ぐ */
    fun withLicense(current: LicenseCardData?, license: ByteArray, now: Long): LicenseCardData =
        LicenseCardData(
            readAtEpochMillis = now,
            pinSetting = current?.pinSetting ?: DEFAULT_PIN_SETTING,
            licenseRecord = fit(license, LicenseEf.LICENSE_SIZE),
            signatureRecord = current?.signatureRecord ?: ByteArray(LicenseEf.SIGNATURE_SIZE),
            kenmen = current?.kenmen,
        )

    /** 電子署名だけ差し替える。免許情報・券面データは [current] があれば引き継ぐ */
    fun withSignature(current: LicenseCardData?, signature: ByteArray, now: Long): LicenseCardData =
        LicenseCardData(
            readAtEpochMillis = now,
            pinSetting = current?.pinSetting ?: DEFAULT_PIN_SETTING,
            licenseRecord = current?.licenseRecord ?: ByteArray(LicenseEf.LICENSE_SIZE),
            signatureRecord = fit(signature, LicenseEf.SIGNATURE_SIZE),
            kenmen = current?.kenmen,
        )
}
