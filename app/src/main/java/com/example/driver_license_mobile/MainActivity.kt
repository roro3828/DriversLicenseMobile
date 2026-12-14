package com.example.driver_license_mobile

import android.content.Context
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.driver_license_mobile.hce.HceSettings
import com.example.driver_license_mobile.ui.LicenseDetail
import com.example.driver_license_mobile.ui.ReadForm
import com.example.driver_license_mobile.ui.theme.Driver_license_mobileTheme
import kotlinx.coroutines.launch
import java.io.InputStream

class MainActivity : ComponentActivity() {
    private val vm: LicenseViewModel by viewModels()
    private var nfc: NfcAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        nfc = NfcAdapter.getDefaultAdapter(this)

        // カード待ち〜読み取り中で画面が前面のときだけリーダモードにする。
        // 読み取り中に disableReaderMode するとカードとの接続が切れるので、Reading でも有効のままにする
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                snapshotFlow { vm.state.let { it is UiState.Scanning || it is UiState.Reading } }.collect { active ->
                    if (active) enableReader() else nfc?.disableReaderMode(this@MainActivity)
                }
            }
        }

        setContent {
            Driver_license_mobileTheme {
                App(vm, nfcAvailable = nfc != null, nfcEnabled = { nfc?.isEnabled == true })
            }
        }
    }

    override fun onPause() {
        super.onPause()
        nfc?.disableReaderMode(this)
    }

    private fun enableReader() {
        val adapter = nfc ?: return
        val extras = Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 1000) }
        // マイナンバーカードは Type B。NDEF チェックは不要なので飛ばす
        adapter.enableReaderMode(
            this,
            { tag -> vm.onTagDiscovered(tag) },
            NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
            extras,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(vm: LicenseViewModel, nfcAvailable: Boolean, nfcEnabled: () -> Boolean) {
    var showForm by rememberSaveable { mutableStateOf(false) }
    val state = vm.state

    val context = LocalContext.current
    LaunchedEffect(vm.message) {
        vm.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.clearMessage()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = { TopAppBar(title = { Text("マイナ免許証リーダー") }) },
    ) { inner ->
        val m = Modifier
            .padding(inner)
            .fillMaxSize()
        when (state) {
            UiState.Loading, UiState.Reading -> Centered(m) {
                CircularProgressIndicator()
                Text(
                    if (state == UiState.Reading) "読み取り中…\nカードを動かさないでください" else "読み込み中…",
                    textAlign = TextAlign.Center
                )
            }

            UiState.Scanning -> {
                BackHandler { vm.cancelScan() }
                Centered(m) {
                    Text(
                        "マイナンバーカードをスマートフォンの背面にかざしてください",
                        textAlign = TextAlign.Center
                    )
                    if (!nfcEnabled()) Text(
                        "NFC がオフになっています。設定でオンにしてください",
                        color = MaterialTheme.colorScheme.error
                    )
                    OutlinedButton(onClick = vm::cancelScan) { Text("キャンセル") }
                }
            }

            is UiState.Error -> Centered(m) {
                Text(
                    state.message,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
                state.detail?.let {
                    Text(
                        "詳細: $it",
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center
                    )
                }
                Button(onClick = vm::backHome) { Text("戻る") }
            }

            is UiState.Home -> if (showForm) {
                BackHandler { showForm = false }
                ReadForm(
                    onSubmit = { showForm = false; vm.startScan(it) },
                    onCancel = { showForm = false },
                    modifier = m,
                )
            } else {
                Home(
                    state.stored,
                    nfcAvailable,
                    onRead = { showForm = true },
                    onDelete = vm::deleteStored,
                    onImportLicense = vm::importLicense,
                    onImportSignature = vm::importSignature,
                    modifier = m,
                )
            }
        }
    }
}

@Composable
private fun Home(
    stored: LicenseViewData?,
    nfcAvailable: Boolean,
    onRead: () -> Unit,
    onDelete: () -> Unit,
    onImportLicense: (ByteArray) -> Unit,
    onImportSignature: (ByteArray) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val exportPhoto =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jp2")) { uri ->
            val jp2 = stored?.license?.photoJp2
            if (uri != null && jp2 != null) {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(jp2) }
                }.isSuccess
                Toast.makeText(
                    context,
                    if (ok) "書き出しました" else "書き出しに失敗しました",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    val exportLicense =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BIN_MIME)) { uri ->
            writeBytes(context, uri, stored?.raw?.licenseRecord, "免許情報")
        }
    val exportSignature =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BIN_MIME)) { uri ->
            writeBytes(context, uri, stored?.raw?.signatureRecord, "電子署名")
        }
    val importLicense =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            readBytes(context, uri)?.let(onImportLicense)
        }
    val importSignature =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            readBytes(context, uri)?.let(onImportSignature)
        }

    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!nfcAvailable) {
            Text(
                "この端末は NFC に対応していないため、カードを読み取れません",
                color = MaterialTheme.colorScheme.error
            )
        }
        if (stored == null) {
            Text("保存されたデータはありません。", style = MaterialTheme.typography.bodyLarge)
        } else {
            LicenseDetail(stored, onExportPhoto = { exportPhoto.launch("license_photo.jp2") })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onRead,
                enabled = nfcAvailable
            ) { Text(if (stored == null) "カードを読み取る" else "読み取り直す") }
            if (stored != null) OutlinedButton(onClick = { confirmDelete = true }) { Text("削除") }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("バイナリの書き出し／読み込み", style = MaterialTheme.typography.titleSmall)
            if (stored != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        { exportLicense.launch("license_001B.bin") },
                        Modifier.weight(1f)
                    ) { Text("免許情報を書き出す") }
                    OutlinedButton(
                        { exportSignature.launch("signature_001C.bin") },
                        Modifier.weight(1f)
                    ) { Text("署名を書き出す") }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    { importLicense.launch(arrayOf("*/*")) },
                    Modifier.weight(1f)
                ) { Text("免許情報を読み込む") }
                OutlinedButton(
                    { importSignature.launch(arrayOf("*/*")) },
                    Modifier.weight(1f)
                ) { Text("署名を読み込む") }
            }
            Text(
                "免許情報は最大5845バイト、署名は最大584バイト。短いファイルは残りを0で埋めて保存します。" +
                        "内容を解釈できなくても保存し、HCE ではそのまま応答します。",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (stored != null) HceSwitch()
        Text(
            "データはこの端末内にだけ暗号化して保存し、インターネットには送信しません（インターネット権限なし）。" +
                    "HCE を有効にしたときだけ、端末をかざした NFC リーダへ送ります。",
            style = MaterialTheme.typography.bodySmall,
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("保存データを削除") },
            text = { Text("端末に保存した免許情報を削除します。元に戻せません。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false; onDelete()
                }) { Text("削除") }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmDelete = false
                }) { Text("キャンセル") }
            },
        )
    }
}

/** HCE（このスマホをマイナ免許証としてリーダにかざせるようにする）の有効・無効 */
@Composable
private fun HceSwitch() {
    val context = LocalContext.current
    if (!HceSettings.isSupported(context)) {
        Text(
            "この端末は HCE（カードエミュレーション）に対応していません",
            style = MaterialTheme.typography.bodySmall
        )
        return
    }
    var enabled by remember { mutableStateOf(HceSettings.isEnabled(context)) }
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(enabled, role = Role.Switch) {
                HceSettings.setEnabled(context, it)
                enabled = HceSettings.isEnabled(context)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("HCE でマイナ免許証として応答する", style = MaterialTheme.typography.bodyLarge)
            Text(
                "有効にすると、ロック解除中にこのスマホを NFC リーダへかざしたとき、保存した免許情報を返します。" +
                        "暗証番号は4桁の数字なら何でも通ります。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Switch(checked = enabled, onCheckedChange = null, modifier = Modifier.padding(start = 8.dp))
    }
}

/** 書き出すバイナリ（EF の生データ）の MIME。拡張子は .bin を使う */
private const val BIN_MIME = "application/octet-stream"

private fun readBytes(context: Context, uri: Uri?): ByteArray? =
    uri?.let {
        runCatching {
            context.contentResolver.openInputStream(it)?.use(InputStream::readBytes)
        }.getOrNull()
    }

private fun writeBytes(context: Context, uri: Uri?, bytes: ByteArray?, label: String) {
    if (uri == null || bytes == null) return
    val ok = runCatching {
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
    }.isSuccess
    Toast.makeText(
        context,
        if (ok) "${label}を書き出しました" else "書き出しに失敗しました",
        Toast.LENGTH_SHORT
    ).show()
}

@Composable
private fun Centered(modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}
