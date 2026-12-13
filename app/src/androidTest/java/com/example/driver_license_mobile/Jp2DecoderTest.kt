package com.example.driver_license_mobile

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.driver_license_mobile.card.LicenseEf
import com.example.driver_license_mobile.model.DriverLicense
import com.example.driver_license_mobile.tlv.LicenseTlv
import com.example.driver_license_mobile.ui.Jp2Decoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 顔写真（タグ 107）の JPEG2000 を実機/エミュレータでデコードする。
 * photo_sample.jp2 は実カードと同じ 384×480・グレースケール・2000バイト以下で作ったダミー画像。
 */
@RunWith(AndroidJUnit4::class)
class Jp2DecoderTest {
    private val sample: ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets.open("photo_sample.jp2").use { it.readBytes() }

    @Test
    fun decodesSamplePhoto() {
        val bmp = Jp2Decoder.Default.decode(sample)
        assertNotNull(bmp)
        assertEquals(384, bmp!!.width)
        assertEquals(480, bmp.height)
        // 背景(200)・顔(120)・胴(60) の濃淡がおおよそ再現されている
        assertTrue(Color.red(bmp.getPixel(10, 10)) in 180..220)
        assertTrue(Color.red(bmp.getPixel(192, 180)) in 100..140)
        assertTrue(Color.red(bmp.getPixel(192, 450)) in 40..80)
    }

    @Test
    fun decodesPhotoFromLicenseRecord() {
        // 実カードではタグ 107 が固定長 2000 バイト。サンプルを 00 で埋めて同じ形にする
        val photo = sample.copyOf(2000)
        val record = LicenseTlv.encode(listOf(0xC2 to ByteArray(0), 0x107 to photo), padTo = LicenseEf.LICENSE_SIZE)
        val jp2 = DriverLicense.parse(record).photoJp2!!
        val bmp = Jp2Decoder.Default.decode(jp2)
        assertNotNull(bmp)
        assertEquals(384, bmp!!.width)
    }
}
