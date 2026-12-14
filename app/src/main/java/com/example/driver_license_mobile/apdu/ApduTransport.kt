package com.example.driver_license_mobile.apdu

import java.io.Closeable

/**
 * APDU を1往復させる抽象。
 *
 * 実カード（[com.example.driver_license_mobile.nfc.IsoDepTransport]）と、
 * 仮想カードへの直結（[com.example.driver_license_mobile.hce.LoopbackTransport]）を差し替えられる。
 * 読み取りロジックは Android API に依存しないので、JVM のユニットテストで検証できる。
 */
interface ApduTransport : Closeable {
    /** 拡張長 APDU（Lc/Le が2バイト）を送れるか */
    val supportsExtendedLength: Boolean

    fun transceive(command: ByteArray): ByteArray

    override fun close() {}
}

fun ApduTransport.send(command: CommandApdu): ResponseApdu =
    ResponseApdu.parse(transceive(command.encode()))
