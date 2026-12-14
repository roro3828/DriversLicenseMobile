package com.example.driver_license_mobile

import android.app.Application
import android.nfc.Tag
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.driver_license_mobile.card.CardException
import com.example.driver_license_mobile.card.LicenseCardData
import com.example.driver_license_mobile.card.LicenseEf
import com.example.driver_license_mobile.card.LicenseImport
import com.example.driver_license_mobile.card.MynaLicenseReader
import com.example.driver_license_mobile.card.ReadRequest
import com.example.driver_license_mobile.hce.HceSettings
import com.example.driver_license_mobile.nfc.IsoDepTransport
import com.example.driver_license_mobile.storage.SecureLicenseStore
import com.example.driver_license_mobile.verify.TrustStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

sealed interface UiState {
    data object Loading : UiState
    data class Home(val stored: LicenseViewData?) : UiState

    /** カード待ち。この状態のときだけ NFC リーダモードを有効にする */
    data object Scanning : UiState
    data object Reading : UiState

    /** [detail] は原因の例外（不具合調査用） */
    data class Error(val message: String, val detail: String? = null) : UiState
}

class LicenseViewModel(app: Application) : AndroidViewModel(app) {
    private companion object {
        const val TAG = "MynaLicense"
    }

    private val store = SecureLicenseStore(app)

    var state: UiState by mutableStateOf(UiState.Loading)
        private set

    /** インポート・書き出しの結果メッセージ（トースト用の1回限り）。表示したら [clearMessage] で消す */
    var message: String? by mutableStateOf(null)
        private set

    fun clearMessage() {
        message = null
    }

    /** スキャン中だけ保持し、終わったらすぐ捨てる */
    private var pending: ReadRequest? = null
    private var trust: TrustStore? = null

    init {
        viewModelScope.launch { state = UiState.Home(loadStored()) }
    }

    private suspend fun trustStore(): TrustStore = trust ?: withContext(Dispatchers.IO) {
        val am = getApplication<Application>().assets
        val dir = "certs/police"
        val files = am.list(dir).orEmpty().filter { it.endsWith(".pem") }
        TrustStore.fromPem(files.map { am.open("$dir/$it") })
    }.also { trust = it }

    private suspend fun loadStored(): LicenseViewData? = withContext(Dispatchers.IO) {
        runCatching { store.load() }.getOrNull()?.let { LicenseViewData.from(it, trustStore()) }
    }

    fun startScan(request: ReadRequest) {
        pending = request
        state = UiState.Scanning
    }

    fun cancelScan() {
        pending = null
        backHome()
    }

    fun backHome() {
        viewModelScope.launch { state = UiState.Home(loadStored()) }
    }

    /** NFC リーダモードのコールバック（バインダスレッド）から呼ばれる */
    fun onTagDiscovered(tag: Tag) {
        val request = pending ?: return
        viewModelScope.launch {
            if (state != UiState.Scanning) return@launch
            state = UiState.Reading
            pending = null
            state = try {
                val data = withContext(Dispatchers.IO) {
                    IsoDepTransport.connect(tag).use { MynaLicenseReader(it).read(request) }
                }
                withContext(Dispatchers.IO) { store.save(data) }
                UiState.Home(withContext(Dispatchers.IO) {
                    LicenseViewData.from(
                        data,
                        trustStore()
                    )
                })
            } catch (e: CardException) {
                Log.w(TAG, "read failed", e)
                UiState.Error(e.message ?: "読み取りに失敗しました", e.cause?.let(::describe))
            } catch (e: IOException) {
                // TagLostException など
                Log.w(TAG, "read failed", e)
                UiState.Error(CardException.Io(e).message!!, describe(e))
            } catch (e: SecurityException) {
                // Tag out of date（カードが離れて別のタグとして再検出された）
                Log.w(TAG, "read failed", e)
                UiState.Error(CardException.Io(IOException(e)).message!!, describe(e))
            }
        }
    }

    private fun describe(e: Throwable) = "${e.javaClass.simpleName}: ${e.message ?: ""}"

    /** エクスポートしたバイナリから免許情報（EF 001B、5845バイト以下）を取り込む */
    fun importLicense(bytes: ByteArray) =
        importPart("免許情報", bytes, LicenseEf.LICENSE_SIZE, parses = true) { cur ->
            LicenseImport.withLicense(cur, bytes, System.currentTimeMillis())
        }

    /** エクスポートしたバイナリから電子署名（EF 001C、584バイト以下）を取り込む */
    fun importSignature(bytes: ByteArray) =
        importPart("電子署名", bytes, LicenseEf.SIGNATURE_SIZE, parses = false) { cur ->
            LicenseImport.withSignature(cur, bytes, System.currentTimeMillis())
        }

    /**
     * 上限を超えていなければ、[build] で既存データにマージして保存し、ホームを作り直す。
     * 解釈に失敗しても保存する（画面に解釈エラーを出す）。[parses] が true のときだけ解釈失敗をメッセージに添える。
     */
    private fun importPart(
        name: String,
        bytes: ByteArray,
        maxSize: Int,
        parses: Boolean,
        build: (LicenseCardData?) -> LicenseCardData,
    ) {
        if (bytes.size > maxSize) {
            message =
                "${name}は${maxSize}バイト以下にしてください（選択したファイルは${bytes.size}バイト）"
            return
        }
        viewModelScope.launch {
            val view = withContext(Dispatchers.IO) {
                val merged = build(runCatching { store.load() }.getOrNull())
                store.save(merged)
                LicenseViewData.from(merged, trustStore())
            }
            message = if (parses && view.license == null) {
                "${name}を保存しました（内容を解釈できませんでした）"
            } else {
                "${name}を保存しました"
            }
            state = UiState.Home(view)
        }
    }

    fun deleteStored() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.delete() }
            // 返すデータがなくなるので HCE も止める
            HceSettings.setEnabled(getApplication(), false)
            state = UiState.Home(null)
        }
    }
}
