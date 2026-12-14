package com.example.driver_license_mobile.card

/** カードとのやりとりで起きるエラー。UI 用の日本語メッセージを持つ。 */
sealed class CardException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class NotMynaCard :
        CardException("マイナンバーカードではないか、券面事項入力補助APが見つかりません")

    class NoLicenseApplet : CardException("このカードには運転免許情報が記録されていません")

    class WrongPin(val remaining: Int?, val pinName: String) :
        CardException("${pinName}が違います" + (remaining?.let { "（残り${it}回）" } ?: ""))

    class PinBlocked(val pinName: String) :
        CardException("${pinName}がロックされています。窓口で解除してください")

    /** 残り回数が少ないため、ロックを避けて照合しなかった */
    class RetryGuard(val remaining: Int, val pinName: String) :
        CardException("${pinName}の残り試行回数が${remaining}回のため、ロック防止のため中止しました")

    class Status(val sw: Int, val step: String) :
        CardException("%s に失敗しました（SW=%04X）".format(step, sw))

    class Io(cause: Throwable) :
        CardException(
            "カードとの通信が途切れました。カードを動かさずにもう一度かざしてください",
            cause
        )
}
