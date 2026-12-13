package com.example.driver_license_mobile.hce

import com.example.driver_license_mobile.apdu.CommandApdu
import com.example.driver_license_mobile.apdu.ResponseApdu
import com.example.driver_license_mobile.apdu.StatusWord
import com.example.driver_license_mobile.card.KenmenEf
import com.example.driver_license_mobile.card.LicenseCardData
import com.example.driver_license_mobile.card.LicenseEf
import com.example.driver_license_mobile.card.MynaAid
import com.example.driver_license_mobile.card.MynaIns
import java.security.MessageDigest

/**
 * APDU を受け取って応答を返す「カード側」の処理。
 * Android の `HostApduService.processCommandApdu` / `onDeactivated` にそのまま対応する。
 */
interface ApduProcessor {
    fun process(command: ByteArray): ByteArray
    /** リーダとの接続が切れた／別 AID が選ばれたとき */
    fun reset()
}

/**
 * 保存済みの EF データでマイナ免許証（警察のカードAP）と券面事項入力補助AP を模擬する。
 *
 * 将来の HCE 実装では `HostApduService` からこのクラスを呼ぶだけでよい。
 * 現状はリーダ実装のテスト（[LoopbackTransport]）に使っている。
 *
 * 制約:
 * - カード秘密鍵は取り出せないので `80 2A`（カード認証）は再現できない（6D00 を返す）
 * - PIN は端末側で設定した値を使う（カードの PIN は保存しない）
 *
 * @param pin HCE 利用時に要求する4桁の PIN。null ならデフォルト PIN `****`
 */
class VirtualMynaCard(
    data: LicenseCardData,
    pin: String?,
    private val maxTries: Int = 10,
) : ApduProcessor {

    private class Ef(val content: ByteArray, val protectedBy: Int?)

    private class App(val aid: ByteArray, val files: Map<Int, Ef>, val pins: Map<Int, ByteArray>)

    private val pinBytes = pin?.toByteArray(Charsets.US_ASCII) ?: LicenseEf.DEFAULT_PIN

    private val apps: List<App> = buildList {
        val pinSetting = byteArrayOf(0xC1.toByte(), 0x01, if (pin != null) 0x01 else 0x00)
        add(
            App(
                MynaAid.POLICE_LICENSE,
                mapOf(
                    LicenseEf.PIN_SETTING to Ef(pinSetting, null),
                    LicenseEf.LICENSE to Ef(data.licenseRecord, LicenseEf.PIN),
                    LicenseEf.SIGNATURE to Ef(data.signatureRecord, LicenseEf.PIN),
                ),
                mapOf(LicenseEf.PIN to pinBytes),
            )
        )
        val k = data.kenmen
        add(
            App(
                MynaAid.KENMEN_HOJO,
                buildMap {
                    if (k != null) {
                        put(KenmenEf.ATTRIBUTES, Ef(k.attributes, KenmenEf.PIN_HOJO))
                        k.attributeSignature?.let { put(KenmenEf.ATTR_SIGNATURE, Ef(it, null)) }
                        k.caPublicKey?.let { put(KenmenEf.CA_PUBLIC_KEY, Ef(it, null)) }
                        k.cardPublicKey?.let { put(KenmenEf.CARD_PUBLIC_KEY, Ef(it, null)) }
                    }
                },
                mapOf(KenmenEf.PIN_HOJO to pinBytes),
            )
        )
    }

    private val tries = mutableMapOf<Pair<Int, Int>, Int>() // (app index, pin EF) -> remaining
    private var app: Int = -1
    private var ef: Int? = null
    private val verified = mutableSetOf<Int>()

    override fun reset() {
        app = -1; ef = null; verified.clear()
    }

    override fun process(command: ByteArray): ByteArray = handle(command).toBytes()

    private fun handle(raw: ByteArray): ResponseApdu {
        val c = try {
            CommandApdu.parse(raw)
        } catch (e: IllegalArgumentException) {
            return ResponseApdu.status(StatusWord.WRONG_LENGTH)
        }
        if (c.cla != 0x00) {
            return ResponseApdu.status(if (c.cla == 0x80) StatusWord.INS_NOT_SUPPORTED else StatusWord.CLA_NOT_SUPPORTED)
        }
        return when (c.ins) {
            MynaIns.SELECT -> select(c)
            MynaIns.VERIFY -> verify(c)
            MynaIns.READ_BINARY -> readBinary(c)
            else -> ResponseApdu.status(StatusWord.INS_NOT_SUPPORTED)
        }
    }

    private fun select(c: CommandApdu): ResponseApdu = when (c.p1) {
        0x04 -> {
            val i = apps.indexOfFirst { it.aid.contentEquals(c.data) }
            if (i < 0) ResponseApdu.status(StatusWord.FILE_NOT_FOUND)
            else { app = i; ef = null; verified.clear(); ResponseApdu.status(StatusWord.OK) }
        }
        0x02 -> {
            val a = apps.getOrNull(app)
            if (a == null || c.data.size != 2) ResponseApdu.status(StatusWord.FILE_NOT_FOUND)
            else {
                val fid = ((c.data[0].toInt() and 0xFF) shl 8) or (c.data[1].toInt() and 0xFF)
                if (fid in a.files || fid in a.pins) { ef = fid; ResponseApdu.status(StatusWord.OK) }
                else ResponseApdu.status(StatusWord.FILE_NOT_FOUND)
            }
        }
        else -> ResponseApdu.status(StatusWord.INCORRECT_P1P2)
    }

    private fun verify(c: CommandApdu): ResponseApdu {
        if (c.p1 != 0x00 || c.p2 != 0x80) return ResponseApdu.status(StatusWord.INCORRECT_P1P2)
        val a = apps.getOrNull(app) ?: return ResponseApdu.status(StatusWord.NO_CURRENT_EF)
        val pinEf = ef?.takeIf { it in a.pins } ?: return ResponseApdu.status(StatusWord.NO_CURRENT_EF)
        val key = app to pinEf
        val remaining = tries.getOrPut(key) { maxTries }
        if (remaining == 0) return ResponseApdu.status(StatusWord.AUTH_BLOCKED)
        if (c.data.isEmpty()) {
            return ResponseApdu.status(if (pinEf in verified) StatusWord.OK else StatusWord.retries(remaining))
        }
        return if (MessageDigest.isEqual(c.data, a.pins.getValue(pinEf))) {
            tries[key] = maxTries
            verified += pinEf
            ResponseApdu.status(StatusWord.OK)
        } else {
            tries[key] = remaining - 1
            ResponseApdu.status(StatusWord.retries(remaining - 1))
        }
    }

    private fun readBinary(c: CommandApdu): ResponseApdu {
        if (c.p1 and 0x80 != 0) return ResponseApdu.status(StatusWord.FUNCTION_NOT_SUPPORTED) // SFI 指定は未対応
        val a = apps.getOrNull(app) ?: return ResponseApdu.status(StatusWord.NO_CURRENT_EF)
        val file = ef?.let { a.files[it] } ?: return ResponseApdu.status(StatusWord.NO_CURRENT_EF)
        if (file.protectedBy != null && file.protectedBy !in verified) {
            return ResponseApdu.status(StatusWord.SECURITY_NOT_SATISFIED)
        }
        val offset = (c.p1 shl 8) or c.p2
        if (offset > file.content.size) return ResponseApdu.status(StatusWord.WRONG_P1P2)
        val ne = c.ne ?: 256
        val end = minOf(file.content.size, offset + ne)
        val out = file.content.copyOfRange(offset, end)
        val isMaxLe = ne == 256 || ne == 65536
        val sw = if (out.size < ne && !isMaxLe) StatusWord.END_OF_FILE else StatusWord.OK
        return ResponseApdu(out, sw)
    }
}
