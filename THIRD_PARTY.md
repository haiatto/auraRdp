# 第三者のライセンスと変更内容

[MIT License](LICENSE) は Aura RDP の独自部分に適用されます。各コンポーネントを再配布するときは、その著作権表示、ライセンス本文、変更についての表示を保持してください。

## リポジトリに含まれるもの

- Gradle Wrapper 9.3.1（`gradlew`、`gradlew.bat`、`gradle/wrapper/gradle-wrapper.jar`）は [Apache-2.0](licenses/Apache-2.0.txt) です。起動スクリプトの著作権表示と JAR 内のライセンスを保持しています。
- [FreeRDP 3.35.0](https://github.com/FreeRDP/FreeRDP/tree/3.35.0) のソースから引用した置換対象のコードと、その変更後の FreeRDP ファイルには [Apache-2.0](licenses/Apache-2.0.txt) が適用されます。[対象ファイルごとの著作権表示](licenses/FreeRDP-attribution.txt) を収録しています。

## Android アプリ

[ビルドスクリプト](tools/native.sh) が [固定バージョンのソース](tools/dependencies.txt) を取得し、ライセンス本文を APK の `assets/licenses/` に収録します。

| コンポーネント | ライセンス | 用途 |
| --- | --- | --- |
| FreeRDP / WinPR 3.35.0 | Apache-2.0 | RDP クライアント、描画、仮想チャネル |
| [OpenSSL 3.5.10](https://github.com/openssl/openssl/blob/openssl-3.5.10/LICENSE.txt) | Apache-2.0 | 通信の暗号化 |
| [cJSON 1.7.19](https://github.com/DaveGamble/cJSON/blob/v1.7.19/LICENSE) | MIT | JSON 処理 |
| [uriparser 1.0.2](https://github.com/uriparser/uriparser/blob/uriparser-1.0.2/COPYING.BSD-3-Clause) | BSD-3-Clause | URI 解析 |

FreeRDP にはビルド時に次の変更を適用します。

- [codec.py](tools/codec.py) で MediaCodec の選択と初期化、失敗時の再試行、復号器の割り当てを変更します。
- [gfx.py](tools/gfx.py) で RDPGFX の圧縮後の通信量を計測し、フレーム確認応答のタイミングを制御できるようにします。

## Windows 側とテスト

- [Aura RDP Companion](Windows/) の EXE には GPU ライブラリと、Aura RDP および NVIDIA ヘッダーのライセンス文を埋め込んでいます。画面上部の「ライセンス」から確認できます。

- [Windows のビルド](tools/windows/BuildStream.ps1) は MIT 条件の [NVIDIA nvEncodeAPI.h](https://github.com/FFmpeg/nv-codec-headers/blob/n13.0.19.0/include/ffnvcodec/nvEncodeAPI.h) を取得します。ヘッダーの許諾はヘッダー自体に限られます。生成する `AuraRegion.dll` には Aura RDP の `LICENSE.AuraRDP.txt` を添付してください。
- [ループバック試験](tools/loopback/build.sh) は FreeRDP のサンプルサーバーをローカル接続に限定し、試験用認証、映像、画面サイズ変更、仮想チャネルの処理を加えます。[OpenH264 2.6.0](https://github.com/cisco/openh264/blob/v2.6.0/LICENSE)（BSD-2-Clause）は Linux 側の試験専用です。Android アプリには含めていません。
