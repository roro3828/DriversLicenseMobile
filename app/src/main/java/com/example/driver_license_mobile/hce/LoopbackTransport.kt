package com.example.driver_license_mobile.hce

import com.example.driver_license_mobile.apdu.ApduTransport

/** リーダと [ApduProcessor]（仮想カード）を直結する。テストや動作確認用。 */
class LoopbackTransport(
    private val card: ApduProcessor,
    override val supportsExtendedLength: Boolean = true,
) : ApduTransport {
    val log = mutableListOf<Pair<ByteArray, ByteArray>>()

    override fun transceive(command: ByteArray): ByteArray =
        card.process(command).also { log += command to it }

    override fun close() = card.reset()
}
