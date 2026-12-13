# マイナ免許証リーダー

マイナンバーカードに記録した運転免許情報（マイナ免許証）を NFC で読み取り、電子署名を検証して端末内に暗号化保存する Android アプリ。

- 読み取りには暗証番号（4桁）が必要。本人のカードを読む前提で、読み取り前に「自分のカードである」ことを確認させる
- 暗証番号は保存しない。残り試行回数が少ない場合（免許 PIN は残り3回以下、券面事項入力補助の PIN は残り1回）は照合せずに止める
- INTERNET 権限なし。保存データは Android Keystore の鍵で AES-GCM 暗号化し、バックアップ・機種変更転送の対象外

仕様の根拠は `docs/driver.md`（トレース解析）・`docs/myna.md`（ファイル ID）・`docs/menkyo20240719_145.pdf` 別紙3。

## 構成

```
apdu/     CommandApdu / ResponseApdu（エンコードとパースの両方）、ApduTransport
tlv/      標準 BER-TLV と、免許情報用 TLV（タグ C1〜10D、0x100 以上は 01 xx）
card/     AID・EF 定義、CardSession（SELECT/READ BINARY/VERIFY）、MynaLicenseReader、生データ LicenseCardData
model/    DriverLicense（001B の解釈）、LicenseSignatureRecord（001C）、KenmenAttributes（4属性）
verify/   TrustStore、LicenseSignatureVerifier、KenmenVerifier
hce/      VirtualMynaCard（カード側の APDU 処理）、LoopbackTransport
nfc/      IsoDepTransport（実カード）
storage/  SecureLicenseStore
```

`apdu` `tlv` `card` `model` `verify` `hce` は Android API に依存しないため、JVM のユニットテストで確認している（`./gradlew testDebugUnitTest`）。

## 署名検証

- **免許情報**：001C タグ 108 の署名を、主体者鍵識別子（タグ 10D）またはシリアル番号（タグ 109）に対応する都道府県公安委員会の証明書で検証する。その証明書は自己署名の NPA ICDL Root CA まで辿る
- **実カードで確認した署名形式**：RSA-2048、PKCS#1 v1.5（ブロックタイプ1）。中身は **DigestInfo で包まない生の SHA-256（32バイト）** で、対象は 001B の全 5845 バイト（末尾の `00` 埋めを含む）。DigestInfo を前提にする JCA の `SHA256withRSA` では検証に失敗するので、`verify/RsaSignatureInspector` で署名を生の RSA で開いて照合している（`NONEwithRSA` にハッシュ値をそのまま渡すのと同じ）
- 合格とするのは「SHA-256 / 001B 全体」だけ。仕様書どおりの DigestInfo 付きも受け付ける。それ以外の形で一致した場合や一致しなかった場合は不合格とし、どこで食い違ったか（鍵が違う／ハッシュが違う／想定外の形式）を画面の「診断情報」に出す
- 証明書は [roro3828/JapanCACerts](https://github.com/roro3828/JapanCACerts) の police 以下を `app/src/main/assets/certs/police` に同梱（取得元コミットは `assets/certs/SOURCE.txt`）。新しい公安委員会証明書が出たら、ここに PEM を追加する
- このリポジトリは作者が独自に集めた証明書で、本物である公的な保証はない。したがって「署名が有効」は、**同梱したルートCA証明書を信頼する限り**有効という意味になる
- **券面事項入力補助AP**（任意）：0004 の鍵で 0007 のカード公開鍵と 0003 の署名を検証し、0002 のハッシュと照合する。さらに `80 2A` で乱数チャレンジに署名させてカード認証する。0004 を発行した上位CAの鍵はないので、そこから先は検証していない

## 保存データと HCE

保存するのは解釈後の値ではなく **EF のバイト列そのもの**（001A/001B/001C、任意で 0002/0003/0004/0007）。こうしておくと、署名をあとから何度でも検証し直せる。また、HCE で READ BINARY の応答としてそのまま返せる。

`hce/VirtualMynaCard` は SELECT（AID/EF）・VERIFY（P2=80、試行回数つき）・READ BINARY（短縮・拡張 Le、オフセット指定）を実装したカード側の処理。現状はリーダのテスト（`ReaderLoopbackTest`）で使っている。HCE を入れるときの作業は次のとおり。

1. `HostApduService` を作り、`processCommandApdu` → `VirtualMynaCard.process`、`onDeactivated` → `reset` とつなぐ
2. `res/xml/apduservice.xml` に AID `A0000002310600000000000000000000` と `D3921000310001010408` を登録し、manifest のコメントアウト部分を有効にする
3. HCE 用の PIN を決める（カードの PIN は保存していない）

制約は次のとおり。

- Android の HCE は ISO-DEP（NFC-A）でしか応答しない。実カードは Type B なので、Type B を前提にしたリーダとはつながらない
- カード秘密鍵は取り出せないので、`80 2A` によるカード認証は再現できない（`6D00` を返す）
- 免許情報の電子署名は元データのまま検証できる

## 未対応・推定の部分

- **顔写真**：JPEG2000（384×480 グレースケール）。Android 標準ではデコードできないため、OpenJPEG の JNI ラッパ [JP2ForAndroid](https://github.com/ThalesGroup/JP2ForAndroid)（`io.github.michaldvorak-gemalto:jp2-android`、BSD-2-Clause）で表示する。ネイティブライブラリは 16KB ページ境界に揃っている。デコードの確認は `Jp2DecoderTest`（instrumented test、`./gradlew connectedDebugAndroidTest`）で、実写真ではなく同じ形式のダミー画像を使っている
- **免許の種類**：`00` 以外を「保有」としている。仕様書では符号を確認できず、`01`=保有は推定
- 欠字（外字、タグ CA/CB/D4〜D6）は件数の表示のみ
- 実カードでの動作はまだ確認していない（仮想カードとのループバックでテスト済み）
