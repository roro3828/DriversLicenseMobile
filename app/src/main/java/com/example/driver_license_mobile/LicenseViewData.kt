package com.example.driver_license_mobile

import com.example.driver_license_mobile.card.LicenseCardData
import com.example.driver_license_mobile.model.DriverLicense
import com.example.driver_license_mobile.model.Jp2Info
import com.example.driver_license_mobile.model.KenmenAttributes
import com.example.driver_license_mobile.verify.KenmenVerification
import com.example.driver_license_mobile.verify.KenmenVerifier
import com.example.driver_license_mobile.verify.LicenseSignatureVerifier
import com.example.driver_license_mobile.verify.LicenseVerification
import com.example.driver_license_mobile.verify.TrustStore

/** 生データから表示用の解釈と検証結果をまとめて作る（保存後に読み直したときも毎回検証し直す） */
class LicenseViewData(
    val raw: LicenseCardData,
    val license: DriverLicense?,
    val parseError: String?,
    val verification: LicenseVerification,
    val photoInfo: Jp2Info?,
    val attributes: KenmenAttributes?,
    val kenmenVerification: KenmenVerification?,
) {
    companion object {
        fun from(raw: LicenseCardData, trust: TrustStore): LicenseViewData {
            val parsed = runCatching { DriverLicense.parse(raw.licenseRecord) }
            val license = parsed.getOrNull()
            return LicenseViewData(
                raw = raw,
                license = license,
                parseError = parsed.exceptionOrNull()?.message,
                verification = LicenseSignatureVerifier(trust).verify(
                    raw.licenseRecord,
                    raw.signatureRecord
                ),
                photoInfo = license?.photoJp2?.let(Jp2Info::parse),
                attributes = raw.kenmen?.let { runCatching { KenmenAttributes.parse(it.attributes) }.getOrNull() },
                kenmenVerification = raw.kenmen?.let(KenmenVerifier::verify),
            )
        }
    }
}
