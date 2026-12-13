package com.example.driver_license_mobile.hce

import com.example.driver_license_mobile.apdu.CommandApdu
import com.example.driver_license_mobile.apdu.ResponseApdu
import com.example.driver_license_mobile.apdu.StatusWord

/**
 * SELECT に `90 00` を返すだけの AP。
 *
 * 読み取り側は警察のカードAPを選ぶ前に券面事項入力補助AP（`D3 92 10 00 31 00 01 01 04 08`）を
 * SELECT するので（docs/driver.md「通信の流れ」#5）、その応答だけを返す。EF は持たない。
 *
 * 不要になったら次の3か所を消せばよい：
 * - このファイル
 * - [VirtualMynaCard] の `SelectOnlyApplet(MynaAid.KENMEN_HOJO)` の行
 * - `res/xml/apduservice.xml` の券面事項入力補助AP の `aid-group`
 */
class SelectOnlyApplet(override val aid: ByteArray) : Applet {
    override fun onSelect(): ResponseApdu = ResponseApdu.status(StatusWord.OK)

    override fun process(command: CommandApdu): ResponseApdu = ResponseApdu.status(
        if (command.ins == 0xA4) StatusWord.FILE_NOT_FOUND else StatusWord.INS_NOT_SUPPORTED,
    )
}
