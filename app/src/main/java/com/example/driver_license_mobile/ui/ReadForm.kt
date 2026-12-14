package com.example.driver_license_mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.driver_license_mobile.card.KenmenPin
import com.example.driver_license_mobile.card.ReadRequest

private enum class KenmenMode { NONE, HOJO_PIN, PIN_B }

/** 暗証番号の入力。値は画面の外に保存しない。 */
@Composable
fun ReadForm(onSubmit: (ReadRequest) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    var pin by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(KenmenMode.NONE) }
    var hojoPin by rememberSaveable { mutableStateOf("") }
    var birth by rememberSaveable { mutableStateOf("") }
    var expiry by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var ownCard by rememberSaveable { mutableStateOf(false) }

    val request: ReadRequest? = runCatching {
        val k = when (mode) {
            KenmenMode.NONE -> null
            KenmenMode.HOJO_PIN -> KenmenPin.InputHelper(hojoPin)
            KenmenMode.PIN_B -> KenmenPin.PinB(birth, expiry, code)
        }
        ReadRequest(pin, k)
    }.getOrNull()

    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("マイナ免許証の読み取り", style = MaterialTheme.typography.titleLarge)
        Text(
            "マイナンバーカードに記録した運転免許情報を読み取ります。" +
                    "暗証番号はカードとの照合にだけ使い、保存しません。",
            style = MaterialTheme.typography.bodyMedium,
        )

        DigitsField(pin, { pin = it }, "マイナ免許証の暗証番号（4桁）", 4)
        Text(
            "カードに暗証番号を設定していない場合は、何を入力しても照合には使われません。" +
                    "残り試行回数が3回以下の場合は、ロック防止のため照合しません。",
            style = MaterialTheme.typography.bodySmall,
        )

        Text("氏名・住所などの読み取り（任意）", style = MaterialTheme.typography.titleMedium)
        ModeOption("読み取らない（免許情報のみ）", mode == KenmenMode.NONE) { mode = KenmenMode.NONE }
        ModeOption("券面事項入力補助用暗証番号（4桁）で読む", mode == KenmenMode.HOJO_PIN) {
            mode = KenmenMode.HOJO_PIN
        }
        ModeOption(
            "暗証番号B（生年月日＋有効期限＋セキュリティコード）で読む",
            mode == KenmenMode.PIN_B
        ) { mode = KenmenMode.PIN_B }

        when (mode) {
            KenmenMode.HOJO_PIN -> DigitsField(
                hojoPin,
                { hojoPin = it },
                "券面事項入力補助用暗証番号（4桁）",
                4
            )

            KenmenMode.PIN_B -> {
                DigitsField(birth, { birth = it }, "生年月日（YYMMDD）", 6, secret = false)
                DigitsField(
                    expiry,
                    { expiry = it },
                    "カードの有効期限の西暦（YYYY）",
                    4,
                    secret = false
                )
                DigitsField(code, { code = it }, "セキュリティコード（4桁）", 4)
            }

            KenmenMode.NONE -> {}
        }
        if (mode != KenmenMode.NONE) {
            Text(
                "この暗証番号は試行3回でロックされます。残り1回の場合は照合しません。",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(ownCard, role = Role.Checkbox, onValueChange = { ownCard = it }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(ownCard, onCheckedChange = null)
            Text(
                "読み取るのは自分自身のマイナンバーカードで、暗証番号は本人として入力します",
                Modifier.padding(start = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCancel) { Text("戻る") }
            Button(onClick = { request?.let(onSubmit) }, enabled = request != null && ownCard) {
                Text("カードを読み取る")
            }
        }
    }
}

@Composable
private fun ModeOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Text(label, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DigitsField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    length: Int,
    secret: Boolean = true
) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter(Char::isDigit).take(length)) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.NumberPassword else KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}
