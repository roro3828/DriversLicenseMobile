package com.example.driver_license_mobile.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

val Purple80 = Color(0xFFD0BCFF)
val PurpleGrey80 = Color(0xFFCCC2DC)
val Pink80 = Color(0xFFEFB8C8)

val Purple40 = Color(0xFF6650a4)
val PurpleGrey40 = Color(0xFF625b71)
val Pink40 = Color(0xFF7D5260)

/** 背景色と、その上に載せる文字色の組 */
data class StatusColors(val container: Color, val content: Color)

/**
 * 「検証成功」を示す緑。Material3 の配色に成功色はないので自前で持つ。
 * ダイナミックカラーでも明暗を正しく判定できるよう、テーマの surface の明るさで切り替える。
 */
@Composable
fun successColors(): StatusColors =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
        StatusColors(container = Color(0xFF1E3A26), content = Color(0xFFC4EED0))
    } else {
        StatusColors(container = Color(0xFFE6F4EA), content = Color(0xFF0D652D))
    }

/** 「検証失敗」はテーマのエラー色をそのまま使う */
@Composable
fun failureColors(): StatusColors =
    StatusColors(
        MaterialTheme.colorScheme.errorContainer,
        MaterialTheme.colorScheme.onErrorContainer
    )
