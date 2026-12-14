package com.example.driver_license_mobile.hce

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import android.util.Log
import com.example.driver_license_mobile.storage.SecureLicenseStore

/**
 * HCE（Host Card Emulation）。外部の NFC リーダに対して、保存した免許情報をマイナ免許証として返す。
 *
 * - AID の登録は `res/xml/apduservice.xml`
 * - manifest では `android:enabled="false"`。アプリの画面から [HceSettings] で有効にしたときだけ応答する
 * - `requireDeviceUnlock="true"` なので、端末のロックを解除しているときだけ応答する
 */
class MynaHceService : HostApduService() {
    /** タッチ（接続）ごとに作り直す。読み取り直したデータも次のタッチから反映される */
    private var card: ApduProcessor? = null

    override fun processCommandApdu(commandApdu: ByteArray, extras: Bundle?): ByteArray {
        val c = card ?: VirtualMynaCard(loadData()).also { card = it }
        val response = c.process(commandApdu)
        // 暗証番号などが含まれうるのでデータ部は出さない
        Log.d(
            TAG,
            "%s -> SW=%02X%02X".format(
                header(commandApdu),
                response[response.size - 2],
                response[response.size - 1]
            )
        )
        return response
    }

    override fun onDeactivated(reason: Int) {
        Log.d(
            TAG,
            "deactivated: " + if (reason == DEACTIVATION_LINK_LOSS) "link loss" else "deselected"
        )
        card?.reset()
        card = null
    }

    private fun loadData() = runCatching { SecureLicenseStore(this).load() }
        .onFailure { Log.w(TAG, "保存データを読めません", it) }
        .getOrNull()

    private fun header(b: ByteArray) = b.take(4).joinToString(" ") { "%02X".format(it) }

    private companion object {
        const val TAG = "MynaHce"
    }
}

/** HCE サービスの有効・無効（コンポーネントの enabled 状態で切り替える） */
object HceSettings {
    private fun component(context: Context) = ComponentName(context, MynaHceService::class.java)

    fun isSupported(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)

    fun isEnabled(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(component(context)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    fun setEnabled(context: Context, enabled: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            component(context),
            if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
    }
}
