package com.example.driver_license_mobile.card

import com.example.driver_license_mobile.apdu.ApduTransport
import java.security.MessageDigest
import java.security.SecureRandom

/** 読み取りに必要な暗証番号。保存はしない。 */
class ReadRequest(
    /** マイナ免許証の暗証番号（4桁）。カードで「PINを設定しない」の場合は使われない */
    val licensePin: String,
    /** 氏名等も読む場合に指定 */
    val kenmenPin: KenmenPin? = null,
) {
    init {
        require(licensePin.length == 4 && licensePin.all { it in '0'..'9' }) { "暗証番号は4桁の数字です" }
    }
}

sealed interface KenmenPin {
    val ef: Int
    val label: String
    val bytes: ByteArray

    /** 券面事項入力補助用暗証番号（4桁、試行3回） */
    class InputHelper(pin: String) : KenmenPin {
        init {
            require(pin.length == 4 && pin.all { it in '0'..'9' }) { "券面事項入力補助用暗証番号は4桁の数字です" }
        }

        override val ef = KenmenEf.PIN_HOJO
        override val label = "券面事項入力補助用暗証番号"
        override val bytes: ByteArray = pin.toByteArray(Charsets.US_ASCII)
    }

    /** 暗証番号B = 生年月日(YYMMDD) + 有効期限の西暦(YYYY) + セキュリティコード(4桁) */
    class PinB(birthYyMmDd: String, expiryYyyy: String, securityCode: String) : KenmenPin {
        init {
            require(birthYyMmDd.length == 6 && birthYyMmDd.all(Char::isDigit)) { "生年月日は YYMMDD の6桁です" }
            require(expiryYyyy.length == 4 && expiryYyyy.all(Char::isDigit)) { "有効期限は西暦4桁です" }
            require(securityCode.length == 4 && securityCode.all(Char::isDigit)) { "セキュリティコードは4桁です" }
        }

        override val ef = KenmenEf.PIN_B
        override val label = "暗証番号B"
        override val bytes: ByteArray =
            (birthYyMmDd + expiryYyyy + securityCode).toByteArray(Charsets.US_ASCII)
    }
}

/**
 * マイナンバーカードから運転免許情報を読む。手順は docs/driver.md「通信の流れ」と同じ。
 *
 * 1. 券面事項入力補助AP を選択（マイナンバーカードであることの確認）
 * 2. 警察のカードAP を選択
 * 3. 001A（PIN設定）を読み、PIN（設定なしならデフォルト PIN）で 0006 を照合
 * 4. 001B（免許情報記録）、001C（電子署名）を読む
 * 5. （任意）券面事項入力補助AP で 0002/0003/0004/0007 を読み、`80 2A` でカード認証
 */
class MynaLicenseReader(
    transport: ApduTransport,
    private val random: SecureRandom = SecureRandom(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val session = CardSession(transport)

    fun read(request: ReadRequest): LicenseCardData {
        if (!session.selectAid(MynaAid.KENMEN_HOJO)) throw CardException.NotMynaCard()
        if (!session.selectAid(MynaAid.POLICE_LICENSE)) throw CardException.NoLicenseApplet()

        session.selectEf(LicenseEf.PIN_SETTING)
        val pinSetting = session.readBinaryAll()
        val pin =
            if (isPinSet(pinSetting)) request.licensePin.toByteArray(Charsets.US_ASCII) else LicenseEf.DEFAULT_PIN
        // 試行10回。残り3回以下なら自動では照合しない
        session.verifyGuarded(LicenseEf.PIN, pin, "マイナ免許証の暗証番号", minRemaining = 3)

        session.selectEf(LicenseEf.LICENSE)
        val license = session.readBinaryAll()
        session.selectEf(LicenseEf.SIGNATURE)
        val signature = session.readBinaryAll()

        val kenmen = request.kenmenPin?.let { readKenmen(it) }
        return LicenseCardData(clock(), pinSetting, license, signature, kenmen)
    }

    private fun readKenmen(pin: KenmenPin): KenmenRawData {
        if (!session.selectAid(MynaAid.KENMEN_HOJO)) throw CardException.NotMynaCard()
        // 試行3回。残り1回なら照合しない
        session.verifyGuarded(pin.ef, pin.bytes, pin.label, minRemaining = 1)

        fun readOptional(ef: Int): ByteArray? = try {
            session.selectEf(ef); session.readBinaryAll()
        } catch (e: CardException.Status) {
            null
        }

        val cardKey = readOptional(KenmenEf.CARD_PUBLIC_KEY)
        val caKey = readOptional(KenmenEf.CA_PUBLIC_KEY)
        session.selectEf(KenmenEf.ATTRIBUTES)
        val attrs = session.readBinaryAll()
        val attrSig = readOptional(KenmenEf.ATTR_SIGNATURE)

        // カードの複製でないことを確かめるためのチャレンジ（乱数32バイトの SHA-256 DigestInfo 形式）
        val challenge = ByteArray(32).also(random::nextBytes)
        val digestInfo = sha256DigestInfo(challenge)
        val response = if (cardKey != null) session.computeSignature(digestInfo) else null

        return KenmenRawData(
            attributes = attrs,
            attributeSignature = attrSig,
            caPublicKey = caKey,
            cardPublicKey = cardKey,
            challengeDigestInfo = if (response != null) digestInfo else null,
            challengeSignature = response,
        )
    }

    companion object {
        /** `C1 01 xx` の b1 が 1 なら PIN を設定している */
        fun isPinSet(pinSetting: ByteArray): Boolean {
            return !(pinSetting.size >= 3 && pinSetting[0] == 0xC1.toByte() && pinSetting[1] == 0x01.toByte()) || pinSetting[2].toInt() and 0x01 == 1 // 不明なら設定ありとして扱う
        }

        private val SHA256_PREFIX = byteArrayOf(
            0x30,
            0x31,
            0x30,
            0x0D,
            0x06,
            0x09,
            0x60,
            0x86.toByte(),
            0x48,
            0x01,
            0x65,
            0x03,
            0x04,
            0x02,
            0x01,
            0x05,
            0x00,
            0x04,
            0x20,
        )

        /** 32バイトのハッシュ値を DigestInfo（SHA-256）で包む */
        fun sha256DigestInfo(hash: ByteArray): ByteArray {
            require(hash.size == 32)
            return SHA256_PREFIX + hash
        }

        fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
    }
}
