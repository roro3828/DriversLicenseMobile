package com.example.driver_license_mobile.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.driver_license_mobile.LicenseViewData
import com.example.driver_license_mobile.ui.theme.failureColors
import com.example.driver_license_mobile.ui.theme.successColors
import com.example.driver_license_mobile.verify.LicenseVerification
import com.gemalto.jp2.JP2Decoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * JPEG2000 のデコード。Android 標準の BitmapFactory は JP2 に対応していないので、
 * OpenJPEG（JP2ForAndroid）でデコードする。
 */
fun interface Jp2Decoder {
    fun decode(jp2: ByteArray): Bitmap?

    companion object {
        val Default = Jp2Decoder { JP2Decoder(it).decode() }
    }
}

@Composable
fun LicenseDetail(
    v: LicenseViewData,
    onExportPhoto: () -> Unit,
    modifier: Modifier = Modifier,
    decoder: Jp2Decoder = Jp2Decoder.Default,
) {
    val l = v.license
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        VerificationCard(v)

        Card(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Photo(v, decoder, onExportPhoto)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    v.attributes?.name?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.titleLarge
                        )
                    }
                    Text("免許証番号", style = MaterialTheme.typography.labelSmall)
                    Text(l?.licenseNumber ?: "—", style = MaterialTheme.typography.titleMedium)
                    Text("有効期限", style = MaterialTheme.typography.labelSmall)
                    Text(l?.expiry?.toString() ?: "—", style = MaterialTheme.typography.bodyMedium)
                    l?.colorLabel?.let {
                        Text("色区分", style = MaterialTheme.typography.labelSmall)
                        Text(it, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        if (l != null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(
                        "免許の種類",
                        l.categories.joinToString("・") { it.label }.ifEmpty { "—" })
                    Field("免許の条件", l.conditions.joinToString("、").ifEmpty { "なし" })
                    l.issuedNishoGen?.let { Field("免許の年月日（二・小・原）", it.toString()) }
                    l.issuedOther?.let { Field("免許の年月日（他）", it.toString()) }
                    l.issuedSecondClass?.let { Field("免許の年月日（二種）", it.toString()) }
                    if (l.remarks.isNotEmpty()) Field("備考", l.remarks.joinToString("\n"))
                    if (l.reserved.isNotEmpty()) Field("予備", l.reserved.joinToString("\n"))
                    if (l.missingCharCount > 0) Field(
                        "欠字（外字）",
                        "${l.missingCharCount}件（表示未対応）"
                    )
                    l.drivingHistoryNumber?.let { Field("運転経歴情報記録番号", it) }
                    l.drivingHistoryDate?.let { Field("運転経歴情報記録年月日", it.toString()) }
                }
            }
        } else {
            Text(
                "免許情報を解釈できませんでした: ${v.parseError}",
                color = MaterialTheme.colorScheme.error
            )
        }

        v.attributes?.let { a ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("券面事項入力補助AP", style = MaterialTheme.typography.titleSmall)
                    a.name?.let { Field("氏名", it) }
                    a.address?.let { Field("住所", it) }
                    a.birthDateLabel?.let { Field("生年月日", it) }
                    a.sexLabel?.let { Field("性別", it) }
                }
            }
        }

        Text(
            "読み取り日時: " + DateFormat.getDateTimeInstance()
                .format(Date(v.raw.readAtEpochMillis)),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun VerificationCard(v: LicenseViewData) {
    val ver = v.verification
    val ok = ver.status == LicenseVerification.Status.VALID
    // 背景と文字色を組で指定する（文字色をテーマ任せにするとダークモードで背景と同化する）
    val colors = if (ok) successColors() else failureColors()
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = colors.container,
            contentColor = colors.content
        ),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                if (ok) "✓ 免許情報の電子署名を確認しました" else "✗ 免許情報の電子署名を確認できません",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(ver.status.label, style = MaterialTheme.typography.bodySmall)
            ver.signer?.let {
                Text(
                    "署名者: ${cn(it.subjectX500Principal.name)}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            ver.root?.let {
                Text(
                    "ルート: ${it.subjectX500Principal.name.substringBefore(",")}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (ver.expiredInChain) {
                Text(
                    "注意: 証明書チェーンに現在有効期限切れの証明書があります",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            ver.scheme?.let { Text("署名形式: $it", style = MaterialTheme.typography.bodySmall) }
            if (ver.detail.isNotEmpty()) {
                // 失敗時は最初から開く。長押しで選択・コピーできる
                var open by rememberSaveable { mutableStateOf(!ok) }
                TextButton(
                    onClick = { open = !open },
                    contentPadding = PaddingValues(0.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.content),
                ) {
                    Text(if (open) "診断情報を閉じる" else "診断情報を表示")
                }
                if (open) SelectionContainer {
                    Text(
                        ver.detail,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                }
            }

            v.kenmenVerification?.let { k ->
                HorizontalDivider(
                    Modifier.padding(vertical = 4.dp),
                    color = colors.content.copy(alpha = 0.3f)
                )
                Text(
                    "券面事項入力補助AP（カード内の鍵で検証。上位CAは未検証）",
                    style = MaterialTheme.typography.labelMedium
                )
                Check("4属性のハッシュ一致", k.attributesHashMatches)
                Check("4属性ハッシュへの署名", k.attributesSignedByCa)
                Check("カード公開鍵への署名", k.cardKeySignedByCa)
                Check("カード認証（チャレンジへの署名）", k.cardAuthenticated)
            }
        }
    }
}

@Composable
private fun Check(label: String, ok: Boolean?) {
    val mark = when (ok) {
        true -> "✓"; false -> "✗"; null -> "－"
    }
    Text("$mark $label", style = MaterialTheme.typography.bodySmall)
}

private fun cn(dn: String) =
    dn.split(",").firstOrNull { it.trim().startsWith("CN=") }?.substringAfter("CN=") ?: dn

@Composable
private fun Field(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Photo(v: LicenseViewData, decoder: Jp2Decoder, onExport: () -> Unit) {
    val jp2 = v.license?.photoJp2
    // デコードは数ミリ秒だがネイティブ呼び出しなのでメインスレッドを避ける
    val bitmap by produceState<Bitmap?>(null, jp2, decoder) {
        value =
            jp2?.let { withContext(Dispatchers.Default) { runCatching { decoder.decode(it) }.getOrNull() } }
    }
    Column(Modifier.width(120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bmp.asImageBitmap(),
                contentDescription = "顔写真",
                Modifier.size(width = 120.dp, height = 150.dp)
            )
        } else {
            Box(
                Modifier
                    .size(width = 120.dp, height = 150.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (jp2 == null) "写真なし"
                    else "JPEG2000\n" + (v.photoInfo?.let { "${it.width}×${it.height}" } ?: ""),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (jp2 != null) {
            OutlinedButton(onClick = onExport, Modifier.padding(top = 4.dp)) { Text("書き出し") }
        }
    }
}
