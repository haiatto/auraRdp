# Aura RDP Companion（Windows 版）

Aura RDP で接続した Windows PC から、動く部分を H.264 で転送するアプリです。通常のリモートデスクトップ接続では不要です。

## 入手と起動

[AuraRDP-Companion.exe をダウンロード](https://github.com/haiatto/auraRdp/releases/download/v0.1.12/AuraRDP-Companion.exe) し、接続先の Windows PC で起動します。インストールは不要です。EXE にコード署名はありません。[リリースページ](https://github.com/haiatto/auraRdp/releases/tag/v0.1.12) に SHA-256 を掲載しています。

ソースから作る場合は、リポジトリ全体をダウンロードし、この **Windows** フォルダーで PowerShell 7 を開いて次のコマンドを実行します。

```powershell
.\Build.ps1
```

このフォルダーに **AuraRDP-Companion.exe** ができます。初回ビルドでは Zig と NVENC ヘッダーをダウンロードします。Android SDK は不要です。

## GPU 映像転送（実験機能）

Aura RDP で色数を 32 bit にし、「GPU 映像転送（実験機能）」をオンにして接続します。接続先の Windows で「転送を開始」を押すと、同じ RDP 接続を通して転送します。

0.1.12 以降の組み合わせでは「自動停止 → なし」で時間制限なく使えます。前の設定が「2 分」などの場合は「なし」に変更してください。左下の STOP、通知領域、Aura 下部の「GPU 転送を停止」から標準表示に戻せます。

Windows 11 x64 と NVENC 対応の NVIDIA GPU、対応ドライバーが必要です。アプリの「GPU を確認」で初期化を試せます。動作確認も含めてビルドする場合は `.\Build.ps1 -Test` を実行します。

ビルド時の自己テストはリポジトリ内の `build\windows` にライブラリとテスト画像を出力します。通常起動時は `%LOCALAPPDATA%\AuraRDP\Companion` に設定とライブラリを保存します。

[接続から転送停止までの手順](../README.md#windows-用-aura-rdp-companion) · [アプリ本体](Companion.cs) · [映像転送の共通コード](../tools/windows/)
