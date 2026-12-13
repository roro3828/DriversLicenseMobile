package com.example.driver_license_mobile.nfc

import android.nfc.Tag
import android.nfc.tech.IsoDep
import com.example.driver_license_mobile.apdu.ApduTransport
import java.io.IOException

/** 実カード（ISO/IEC 14443-4 Type B）との通信 */
class IsoDepTransport private constructor(private val isoDep: IsoDep) : ApduTransport {

    override val supportsExtendedLength: Boolean = isoDep.isExtendedLengthApduSupported

    override fun transceive(command: ByteArray): ByteArray = isoDep.transceive(command)

    override fun close() {
        runCatching { isoDep.close() }
    }

    companion object {
        /** FWT は約2.5秒（FWI=13）なので余裕を持たせる */
        private const val TIMEOUT_MS = 5000

        @Throws(IOException::class)
        fun connect(tag: Tag): IsoDepTransport {
            val iso = IsoDep.get(tag) ?: throw IOException("ISO-DEP に対応していないカードです")
            iso.connect()
            iso.timeout = TIMEOUT_MS
            return IsoDepTransport(iso)
        }
    }
}
