package com.example.driver_license_mobile

import android.graphics.Bitmap
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.driver_license_mobile.card.LicenseCardData
import com.example.driver_license_mobile.ui.LicenseDetail
import com.example.driver_license_mobile.ui.theme.Driver_license_mobileTheme
import com.example.driver_license_mobile.ui.theme.StatusColors
import com.example.driver_license_mobile.ui.theme.failureColors
import com.example.driver_license_mobile.ui.theme.successColors
import com.example.driver_license_mobile.verify.LicenseVerification
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** ダークモード・ライトモードで検証結果カードの文字が読めること */
@RunWith(AndroidJUnit4::class)
class DarkModeColorsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    private fun viewData(status: LicenseVerification.Status) = LicenseViewData(
        raw = LicenseCardData(0, ByteArray(3), ByteArray(0), ByteArray(0)),
        license = null,
        parseError = "テスト",
        verification = LicenseVerification(
            status,
            scheme = if (status == LicenseVerification.Status.VALID) "PKCS#1 v1.5 + 生のSHA-256（DigestInfo なし） / 001B 全体" else null,
            detail = "001B: 5845バイト\n診断情報のサンプル",
        ),
        photoInfo = null,
        attributes = null,
        kenmenVerification = null,
    )

    @Test fun darkStatic() = render(dark = true, dynamic = false)
    @Test fun darkDynamic() = render(dark = true, dynamic = true)
    @Test fun lightStatic() = render(dark = false, dynamic = false)
    @Test fun lightDynamic() = render(dark = false, dynamic = true)

    /** 成功・失敗のカードを描画してコントラストを確認し、目視用に PNG を保存する */
    private fun render(dark: Boolean, dynamic: Boolean) {
        val colors = mutableListOf<StatusColors>()
        compose.setContent {
            Driver_license_mobileTheme(darkTheme = dark, dynamicColor = dynamic) {
                colors += successColors(); colors += failureColors()
                // アプリでは Scaffold が Surface（文字色 onBackground）を用意するので、同じ条件にする
                Surface(Modifier.testTag("root").width(400.dp), color = MaterialTheme.colorScheme.background) {
                    androidx.compose.foundation.layout.Column(Modifier.padding(8.dp)) {
                        LicenseDetail(viewData(LicenseVerification.Status.VALID), onExportPhoto = {})
                        LicenseDetail(viewData(LicenseVerification.Status.SIGNATURE_INVALID), onExportPhoto = {})
                    }
                }
            }
        }
        val img = compose.onNodeWithTag("root").captureToImage().asAndroidBitmap()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val out = File(ctx.getExternalFilesDir(null), "verification_dark=${dark}_dynamic=$dynamic.png")
        out.outputStream().use { img.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val label = "dark=$dark dynamic=$dynamic"
        // WCAG AA（通常の文字）は 4.5:1
        for (c in colors.take(2)) {
            assertTrue("$label ${contrast(c.container, c.content)}", contrast(c.container, c.content) >= 4.5f)
        }
    }
}
