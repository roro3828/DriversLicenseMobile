package com.example.driver_license_mobile.storage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.example.driver_license_mobile.card.LicenseCardData
import com.example.driver_license_mobile.card.LicenseCardDataCodec
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 読み取ったデータを端末内に AES-256-GCM で暗号化して保存する。
 * 鍵は Android Keystore にあり端末外へ出ない。バックアップ対象外（manifest で allowBackup=false）。
 */
class SecureLicenseStore(context: Context) {
    private val file = File(context.noBackupFilesDir, FILE_NAME)

    fun exists(): Boolean = file.exists()

    fun save(data: LicenseCardData) {
        val plain = LicenseCardDataCodec.encode(data)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val enc = cipher.doFinal(plain)
        plain.fill(0)
        val iv = cipher.iv
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        tmp.outputStream().use { o ->
            o.write(iv.size); o.write(iv); o.write(enc)
        }
        if (!tmp.renameTo(file)) {
            file.delete(); tmp.renameTo(file)
        }
    }

    fun load(): LicenseCardData? {
        if (!file.exists()) return null
        val b = file.readBytes()
        val ivLen = b[0].toInt() and 0xFF
        val iv = b.copyOfRange(1, 1 + ivLen)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        }
        val plain = cipher.doFinal(b, 1 + ivLen, b.size - 1 - ivLen)
        return LicenseCardDataCodec.decode(plain).also { plain.fill(0) }
    }

    fun delete() {
        file.delete()
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    companion object {
        private const val FILE_NAME = "license.bin"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "myna_license_store"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
