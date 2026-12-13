package com.example.driver_license_mobile.hce

import com.example.driver_license_mobile.apdu.CommandApdu
import com.example.driver_license_mobile.apdu.ResponseApdu
import com.example.driver_license_mobile.apdu.StatusWord

/**
 * APDU を受け取って応答を返す「カード側」の処理。
 * Android の `HostApduService.processCommandApdu` / `onDeactivated` にそのまま対応する。
 */
interface ApduProcessor {
    fun process(command: ByteArray): ByteArray

    /** リーダとの接続が切れたとき */
    fun reset()
}

/** 1つの AID に対応するカード上のアプリケーション */
interface Applet {
    val aid: ByteArray

    /** SELECT（AID 指定）で選ばれたとき */
    fun onSelect(): ResponseApdu

    /** 選択中に届いた、AID 指定の SELECT 以外のコマンド */
    fun process(command: CommandApdu): ResponseApdu

    /** 別の AID が選ばれたとき・接続が切れたとき */
    fun onDeselect() {}
}

/**
 * AID 指定の SELECT（`00 A4 04 xx`）で [Applet] を切り替え、それ以外のコマンドは選択中の [Applet] に渡す。
 *
 * HCE では、登録した AID のどれかが SELECT されるとこのサービスに処理が移る。
 * それ以降、同じサービスに登録した別の AID の SELECT もここに届くので、カード内での AP の切り替えを再現する。
 */
class AppletRouter(private val applets: List<Applet>) : ApduProcessor {
    private var current: Applet? = null

    override fun process(command: ByteArray): ByteArray = handle(command).toBytes()

    override fun reset() {
        current?.onDeselect()
        current = null
    }

    private fun handle(raw: ByteArray): ResponseApdu {
        val c = try {
            CommandApdu.parse(raw)
        } catch (e: IllegalArgumentException) {
            return ResponseApdu.status(StatusWord.WRONG_LENGTH)
        }
        if (c.cla == 0x00 && c.ins == 0xA4 && c.p1 == 0x04) {
            // 見つからない場合、選択中の AP はそのまま（ISO/IEC 7816-4）
            val next = applets.firstOrNull { it.aid.contentEquals(c.data) }
                ?: return ResponseApdu.status(StatusWord.FILE_NOT_FOUND)
            if (next !== current) current?.onDeselect()
            current = next
            return next.onSelect()
        }
        val app = current ?: return ResponseApdu.status(StatusWord.NO_CURRENT_EF)
        return app.process(c)
    }
}
