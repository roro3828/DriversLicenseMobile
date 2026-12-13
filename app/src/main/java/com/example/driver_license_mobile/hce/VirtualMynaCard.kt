package com.example.driver_license_mobile.hce

import com.example.driver_license_mobile.card.LicenseCardData
import com.example.driver_license_mobile.card.MynaAid

/**
 * 保存済みの免許情報でマイナ免許証を模擬するカード。[MynaHceService] から使い、
 * テストでは [LoopbackTransport] で読み取り処理と直結する。
 *
 * - 警察のカードAP：全機能（[LicenseApplet]）。保存データがなければ置かない（SELECT に `6A 82`）
 * - 券面事項入力補助AP：SELECT に `90 00` を返すだけ（[SelectOnlyApplet]）
 */
class VirtualMynaCard(data: LicenseCardData?) : ApduProcessor by AppletRouter(
    listOfNotNull(
        data?.let(::LicenseApplet),
        SelectOnlyApplet(MynaAid.KENMEN_HOJO), // 券面事項入力補助AP。不要になったらこの行を消す
    ),
)
