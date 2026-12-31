# Aura RDP

XREAL Aura の Android XR ウィンドウから Windows を操作できる、FreeRDP ベースの非公式 RDP クライアントです。Android 12 以上の ARM64 向けに開発しています。

| アプリ | 入手先 |
| --- | --- |
| **Aura RDP**（Android XR） | [0.1.12 APK をダウンロード](https://github.com/haiatto/auraRdp/releases/download/v0.1.12/AuraRDP-0.1.12-arm64-v8a.apk) |
| **Aura RDP Companion**（Windows 11 x64） | [0.1.12 EXE をダウンロード](https://github.com/haiatto/auraRdp/releases/download/v0.1.12/AuraRDP-Companion.exe) · [起動手順](Windows/) · GPU 映像転送を使う場合のみ必要 |

[リリースノートと SHA-256](https://github.com/haiatto/auraRdp/releases/tag/v0.1.12) · Windows 版はコード署名を付けていません。

[Android 版のビルド手順](#windows-でビルドする) · [操作方法](#操作) · [検証記録](docs/validation.md) · [MIT ライセンス](LICENSE)

- ウィンドウに追従する解像度、接続中の表示設定、物理キーボードとマウス入力に対応します。
- 接続先を複数保存でき、セッションごとの送受信量や H.264 のハードウェア復号枚数を確認できます。
- 通常の RDP 接続には Windows 側の追加ソフトは不要です。動く部分だけを GPU で圧縮して転送する実験機能には、Windows 側の補助ツールと対応する NVIDIA GPU が必要です。

専用の没入空間と複数モニターは未対応です。

<details>
<summary>接続画面のプレビュー（テストデータ）</summary>

![接続先と表示設定を選ぶ画面](docs/login-test.png)

</details>

## 接続する

1. Windows 側でリモートデスクトップと NLA が有効で、対象ユーザーに接続権限があることを確認します。接続先は Windows Pro、Enterprise、Education、Server などです。信頼できる LAN または VPN 内で使ってください。[Microsoft の接続先設定](https://learn.microsoft.com/en-us/windows-server/remote/remote-desktop-services/remotepc/remote-desktop-allow-access)
2. Aura RDP で PC 名または IP、ポート（通常 3389）、ユーザー名、Windows パスワードを入力します。ドメインは `DOMAIN\user` 形式です。Microsoft アカウントでは「Microsoft アカウントで接続」を選び、メールアドレスとパスワードを入力します。Windows Hello の PIN は使えません。
3. 初回は「ウィンドウに合わせる」、文字優先、物理キーボードの配列に合わせた JIS 設定を推奨します。「接続する」を選びます。
4. 証明書の確認画面が出たら、対象 PC の RDP 証明書の SHA-256 指紋と別の信頼できる経路で照合します。不一致・不明なら中止してください。「今回のみ」は次回に信頼を引き継ぎません。
5. 切断するには上部の「切断」を選びます。操作バーを隠している場合は 上端中央の取っ手をタップ、または Android の戻る操作で表示します。

最後に入力した PC 名、ポート、ユーザー名と表示・配列・音声の選択を端末のアプリ領域に保存します。証明書の保存先もアプリ領域です。ドライブ、クリップボード、マイクの共有は無効です。0.1.2 以降はアプリ側でスクリーンショットや画面録画を制限しません。接続先や作業内容も録画に映ります。

## 複数の接続先

- 「設定を保存」で名前を付けると、PC 名、ポート、ユーザー名、アカウント種別、キーボード配列、音声、解像度、倍率、映像形式、回線、色数、表示効果を一緒に保存します。同じ PC に「自宅用」「外出用」を作れます。同名の場合は上書き確認があります。
- 「接続設定」から読み込んで「接続する」を押します。変更した内容を登録するにはもう一度「設定を保存」を選びます。「削除」は設定だけが対象です。パスワードは端末の暗号化ストアに別途保存し、同一のホスト・ポート・ドメイン・ユーザーなら複数設定から使えます。
- PC 欄を入力中、または「PC 候補」を押すと、直近の接続成功履歴（最大 20 件）と保存済み設定から候補が出ます。接続成功時の証明書の CN が単純なホスト名なら補助表示します。選択時には元のホストとポートを使います。「履歴を消去」で履歴だけ消せます。
- **Tailscale** を Aura で有効にして「PC 候補」を開くと、Android がアプリに公開している [VPN の個別経路](https://developer.android.com/reference/android/net/LinkProperties#getRoutes()) から IPv4 アドレスを最大 100 件表示します。履歴がない初回でも利用できます。API キーや Windows 側の追加ソフトは不要です。MagicDNS で名前が取得できた場合は IP に併記します。選択すると IP とポート 3389 が入り、接続操作は手動で行います。
- Tailscale の候補には Windows 以外の機器やオフラインの端末も含まれます。RDP の利用可否は確認していません。VPN が端末ごとの経路を提供しない場合や、複数端末が一つの経路にまとめられた場合は、PC 名か IP を入力してください。IP 範囲のスキャンは行いません。
- 「PC 候補」→「LAN で検索」は [Android の DNS-SD](https://developer.android.com/reference/android/net/nsd/NsdManager) で約 10 秒間 `_rdp._tcp` を公開する機器を探します。通常の Windows PC が必ず一覧に出るわけではありません。表示されない場合は PC 名または IP を直接入力してください。候補を選んでも自動接続しません。接続先と証明書を確認してください。

## 今回の通信量

上部に接続開始からの合計を表示します。数字を選ぶと受信と送信の内訳を確認できます。通常の切断後は接続画面にも最終値を表示します。次の接続でゼロから計測し直します。

Android の [TrafficStats](https://developer.android.com/reference/android/net/TrafficStats#getUidRxBytes(int)) で、このアプリのネットワーク層の送受信量の差を測ります。音声や入力、接続処理も含み、他のアプリの通信量は含みません。Windows の RDP 統計や通信事業者の請求単位とは差が出ることがあります。1 MB は 1,000,000 バイトです。計測に対応しない端末では「計測不可」と表示します。

## パスワードを保存する

- 0.1.1 以降で「この端末にパスワードを保存」にチェックし、接続します。初期設定はオフです。旧版で入力したパスワードは引き継げないため、初回だけ再入力してください。
- 接続に成功すると、接続先、ポート、ドメイン、ユーザー名の組み合わせごとに保存します。次回は「保存済みのパスワードを使用」が選択され、パスワード欄を空欄のまま「接続する」を押せます。PC 名と IP は別の接続先として扱います。
- 更新するには「保存済みのパスワードを使用」を選んだまま新しいパスワードを入力します。接続に失敗した場合は既存の保存内容を維持します。チェックを外すと一時的に別のパスワードで接続できます。
- 削除するには「保存分を削除」から「この接続だけ削除」か「すべて削除」を選びます。

パスワードは [Android Keystore](https://developer.android.com/privacy-and-security/keystore) の鍵を使い、AES-256-GCM で暗号化してアプリ内に保存します。復号時に端末の本人確認は求めないので、ロック解除後の端末を操作できる人は保存したアカウントで接続できます。共有端末では保存をオフにしてください。

通信量を押すと接続時の色深度、表示領域とリモート解像度、実際の映像形式、H.264 の復号成功数、物理 Win の押下・解放の受信回数も確認できます。HW が増えれば実際にハードウェアで復号しています。0 の場合、静止画や別形式などが考えられます。画面の更新回数と H.264 の復号数は一致するとは限りません。

## 回線と表示効果

「回線に合わせる · 32 bit」などの回線ボタンで高速 LAN、自動判定、節約から選び、壁紙、ドラッグ中の内容、メニューアニメーション、テーマ、文字の平滑化を調整できます。回線を選び直すと表示効果もその初期値に戻ります。節約時は 5 項目をオフにします。回線設定は帯域の上限ではなく接続先への希望です。0.1.4 で節約時の HD 制限を撤廃しました。

0.1.5 では初回の回線設定を「回線に合わせる」にしました。以前選んだ回線や画質は維持するので、更新後に「高速 LAN」が表示されている場合は、回線ボタンから変更できます。自動判定では回線測定機能を提示します。アプリによる解像度や画質設定の引き下げはありません。実際の送信量・圧縮の強さ・フレームレートには Windows 側の判断も影響します。

32 bit では H.264 を選べます。24 bit と 16 bit は従来の RDP 描画を要求します。この場合は H.264 を使えないため、画面の動き次第で通信量が増えることもあります。効果と色数は次の接続から適用され、接続先の対応状況に左右されます。

### 画像キャッシュと非表示時の通信

- RDPGFX の接続中のキャッシュを 4,096 スロットから最大 25,600 スロットに拡張しました。使う数は接続先が決めます。映像によってはキャッシュを使わないこともあります。
- 32 bit の場合、回線ボタン内の「次回の接続でも画像を再利用する」をオンにすると、RDPGFX が対応する画像を接続先とユーザーごとに保存します。既定はオフです。上部の通信量表示から有効状態を確認できます。これは実際に再利用された枚数を示すものではありません。
- 画像にはデスクトップの一部が含まれます。アプリ専用キャッシュに保存され、パスワードとは別に扱います。画像にはアプリ独自の暗号化は行いません。切断後に合計 128 MiB を目安に整理し、Android の判断でも消去されます。オフにしても既存ファイルは残るので、必要に応じて「全接続先の画像キャッシュを消去」を選んでください。
- ウィンドウが非表示になり Activity が停止したとき、または描画先を失ったとき、対応する接続先に画面更新の停止を要求します。再表示時に再開します。XR で別のウィンドウを操作しても、Aura RDP が見えていれば映像を維持します。接続維持や音声の通信は続くことがあります。

## 映像と音声

AVC420 は 2 × 2 画素ごとに色差を共有します。AVC444 は各画素の色差を表現でき、色付きの文字や罫線のにじみを抑えやすい形式です。色深度は 1 画素の色の段階数に関係する別の設定です。[Microsoft の AVC444 解説](https://techcommunity.microsoft.com/blog/microsoft-security-blog/remote-desktop-protocol-rdp-10-avch-264-improvements-in-windows-10-and-windows-s/249588)

| 選択 | 挙動 |
| --- | --- |
| AVC420 のみ（旧「標準」） | H.264 は AVC420 のみに絞り、RDPGFX 8.0 と 8.1 の機能を提示します。今回の Windows では AVC 対応 0 と記録されました。 |
| 文字優先 | AVC420 と AVC444 / AVC444v2 に対応し、新しい RDPGFX の機能も提示します。0.1.1 から新規利用時の初期値です。更新時は前回の選択を維持します。 |
| 互換 | AVC の利用をオフにします。映像の乱れや黒画面が出た場合は、この設定で再接続します。 |

「ウィンドウに合わせる」が初期設定です。接続後に Android の表示領域を測り、サイズ変更が止まって約 0.4 秒後に RDP Display Control で Windows の解像度を変更します。操作バーを隠したときにも追従します。XR 上で窓の見かけの大きさだけが変わり、アプリのピクセル寸法が同じ場合は解像度を維持します。

上部の接続情報または下部の解像度ボタンを押します。画面を広げている間は上端中央の取っ手を長押しすると、バーを戻さず設定を開けます。固定は 1600 × 900、1920 × 1080、2560 × 1440、3440 × 1440、3840 × 2160 から選べます。

自動では表示領域 1 px に Windows 1 px を基本とします。偶数への丸め、最小 320 × 240、長辺 3840・短辺 2160 までの調整があります。最初は前回の固定解像度（初回 1920 × 1080）で接続し、変更非対応なら縦横比を保って画面を拡縮します。

「表示倍率」は初期値 100% で、解像度を保ったまま Windows の文字やアイコンの大きさを 100〜300% から指定できます。接続中は解像度のダイアログからも指定できます。[Display Control の DesktopScaleFactor](https://learn.microsoft.com/en-us/openspecs/windows_protocols/ms-rdpedisp/ea2de591-9203-42cd-9908-be7a55237d1c) を使います。表示される倍率は希望値です。Windows が反映しない場合や再接続が必要な場合があります。

MediaCodec は指定解像度に対応するハードウェアを優先し、候補が複数なら低遅延対応を優先します。初期化できない場合はソフトウェアの候補、Android の自動選択の順に試します。接続前の初期化確認が失敗した場合は自動的に AVC なしで接続します。再生中に問題が出たときは手動で互換に変更してください。

希望設定と実際に送られる映像形式は異なることがあります。上部には復号に成功した AVC 形式、デコーダー名、平均復号時間（色変換を含む）、描画更新数を表示します。HW はハードウェア、SW はソフトウェアです。Android が自動選択した場合は MediaCodec と表示し、HW と断定しません。静止画面で更新が 0 fps になるのは正常です。復号時間は入力から表示までの遅延全体を示す値ではありません。ハードウェアの選択に成功しても画面合成とバッファ転送には CPU を使います。音声再生は Windows から Aura への片方向です。

映像形式の提示には Microsoft の [RDPGFX 8.1](https://learn.microsoft.com/en-us/openspecs/windows_protocols/ms-rdpegfx/487e57cc-cd16-44c4-add8-60b84bf6d9e4) と [RDPGFX 10](https://learn.microsoft.com/en-us/openspecs/windows_protocols/ms-rdpegfx/d1899912-2b84-4e0d-9e6d-da0fd25d14bc) の仕様を参照しています。デコーダーの分類には Android の [MediaCodecInfo](https://developer.android.com/reference/android/media/MediaCodecInfo) を使用します。

## 操作

| やりたいこと | 操作 |
| --- | --- |
| 文字やショートカットを入力 | デスクトップを選択して物理キーボードで入力します。Windows 側の IME を使えます。スキャンコードが届かない場合は、英数字、修飾キー、JIS 変換キーなどを Android のキー名から補います。 |
| Android IME で日本語を入力 | 「文字入力」で変換を確定して「送信」。1 回につき最大 1024 UTF-16 コード単位です。 |
| Android が横取りするキーを送る | 下部の Win、Win + ←、Win + →、Alt + Tab、Ctrl + Alt + Del、Esc、半角 / 全角を選びます。物理キーボードの Win キーは、アプリに届いたキーイベントと修飾情報を使って送信します。  Android が Win 単体を処理してアプリに届かない場合は、下部の「右 Ctrl を Win として使う」も選べます。 |
| マウス操作 | 左・右・中・戻る・進む、ドラッグ、縦横スクロール。Android がアプリに渡すイベントが対象です。 |
| マウスが窓の外に出ないようにする | 「マウス固定」でマウスやタッチパッドの相対移動を取り込みます。固定中は Windows 側のカーソル位置変更にも追従します。Esc または戻るで解除します。 |
| デスクトップ表示を広げる | 「画面を広げる」で上下のバーを隠します。画面上端中央の取っ手をタップまたはクリックして再表示します。Ctrl + Alt + F や Android の戻る操作でも再表示できます。 |
| タッチや XR のタップ | Android からタッチとして届く場合は左クリック、押したままの移動はドラッグです。 |

## Windows 用 Aura RDP Companion

Windows 11 x64 のリモートデスクトップから、動く部分を H.264 で転送するためのアプリです。通常の RDP 接続だけで使う場合は導入不要です。Windows 側に NVENC 対応の NVIDIA GPU と対応ドライバーが必要です。

1. [AuraRDP-Companion.exe](https://github.com/haiatto/auraRdp/releases/download/v0.1.12/AuraRDP-Companion.exe) を Windows PC にダウンロードします。自分でビルドする場合は [Windows フォルダー](Windows/) を参照してください。
2. EXE を起動します。別の PC で使う場合も EXE だけをコピーできます。「GPU を確認」はデスクトップを取得せずに NVENC の初期化を試します。
3. Aura RDP で接続先とユーザーを入力し、色数を 32 bit にして「GPU 映像転送（実験機能）」をオンにします。初期状態はオフです。「設定を保存」で接続先ごとに記憶できます。最後の接続でも選択を記憶します。PC 名、ポート、ユーザー、アカウント種別を編集するとオフになります。
4. Aura から接続し、同じ Windows セッション内で Companion の「転送を開始」を押します。オンにしただけでは画面取得は始まりません。画面全体が取得対象で、映像は同じ接続の Aura にだけ送ります。転送中はウィンドウサイズを変更しないでください。
5. Windows 左下の **STOP**、通知領域の「転送を停止」、または Aura 下部の「GPU 転送を停止」で標準 RDP に戻ります。操作バーを隠している場合は上端中央をタップします。再開は Companion の「転送を開始」から行います。

**自動停止** は初期値が「なし」です。連続転送には両側で 0.1.12 以降が必要です。旧設定に「2 分」などが保存されている場合は「なし」を選び直してください。30 秒・1 分・2 分・5 分のタイマーも使えます。旧版の Aura には時間を指定して接続してください。

静止中は標準 RDP で描画し、動きが続く間だけ H.264 を重ねます。連続転送でも通信途絶時は約 2.2 秒で確認応答の保留を解除します。通知領域では転送中の H.264 容量と復号枚数、通常終了後は H.264 と RDPGFX の合計容量を確認できます。音声や通信ヘッダーなどは含みません。

転送設定と内蔵する GPU ライブラリの展開先は `%LOCALAPPDATA%\AuraRDP\Companion` です。接続先やパスワードは保存しません。Windows サービスや自動起動への登録も行いません。

## 動く領域の転送と文字の画質（0.1.11）

試験パネルと `-Live` は静止部分に通常の RDP を使います。0.1.10 では、動きが続いた範囲を Windows 側で切り出して NVENC に渡します。周辺の余白を含めて指定の送信サイズに収まれば、動く領域を等倍で送れます。画面の大半が動く場合は指定倍率に戻ります。旧版から更新するときも Windows 側で `./tools/windows/BuildStream.ps1` を実行してください。0.1.9 の受信側には従来の形式を使い、静止部分をエンコード前に単色で埋めます。

[日本語スクロールの復号画像を比較する](docs/quality-0.1.10.png)　·　[測定条件と結果](docs/validation.md)

[Try-Aura.cmd](Try-Aura.cmd) からは、ビルド済みの Companion が開きます。EXE がない場合は PowerShell パネルを使います。パネルを使う場合は先に `./tools/windows/BuildStream.ps1` を実行してください。どちらも初期値は 75%、2.5 Mbps、自動停止なしです。「小さな領域は等倍で転送」をオフにすると、切り出し後も選んだ倍率を維持します。Windows の解像度、DPI、入力経路は維持します。

0.1.11 では復号停止（20〜24）が表示されたとき、同じ接続で「転送を開始」を押して再試行できます。その接続では切り出しを休止し、画面全体を指定倍率でエンコードして動く部分だけに重ねます。切り出しを再度有効にするには RDP に接続し直します。0.1.10 の Status 2 は、更新して再接続してください。

単一モニター、NVENC 対応 GPU、Windows 11 x64 用の実験機能です。標準映像が戻る際に一瞬古い画面が見える場合があります。静止中は取得枚数が自然に減ります。標準映像のデータ量が少ない作業では追加の H.264 通信で合計が増えることがあります。[測定結果](docs/validation.md) を参照してください。

```powershell
# 試験画面を開く
powershell.exe -NoProfile -STA -File tools/windows/Stream.ps1 -Panel
# 通常デスクトップを直接試す
powershell.exe -NoProfile -STA -File tools/windows/Stream.ps1 -Run -Live -AckMs 5000 -Scale 75 -Kbps 2500 -Seconds 120
# スクロール 3 秒と静止 2 秒を 2 回繰り返して自動切り替えを確認
powershell.exe -NoProfile -STA -File tools/windows/Stream.ps1 -Run -Hybrid -Scroll -Seconds 10 -Scale 75 -Kbps 2500
# 以下は比較用。0.1.8 と同様、全体を動画で覆う
# 同じスクロールを標準 RDP と DVC 併用で順に比較
powershell.exe -NoProfile -STA -File tools/windows/Stream.ps1 -Run -Scroll -AckMs 5000 -Scale 75 -Kbps 1200 -Seconds 30
```

GPU で縮小前のフレームを比較し、32 × 32 ピクセルごとに変化した画素数と強い輪郭の数を集計します。一定以上の動きが続いたら、Aura で動いた範囲に限って H.264 を重ねます。動きが収まって約 230 ms で標準 RDP の確認応答を再開し、約 140 ms 待って動画を隠します。動き続ける間は一度変化した範囲も動画に含みます。静止中は H.264 を送信しません。

`-Live` と `-Hybrid` に `-FixedScale` を足すと等倍への自動切り替えを止められます。`-Classic` は従来の 0.1.9 方式で比較するときや、GPU が新しい NVENC 設定に対応しないときに使えます。初期設定では指定した映像帯域の 90% をエンコーダーの目標値にします。帯域指定は通信全体の上限ではありません。

`-AckMs` は標準映像のフレーム確認応答を返す間隔です。指定時は通常の出力を維持し、受け取ったフレームの確認応答を順番に返します。保留は最大 128 件で、終了時に残りを返します。通信途絶時は約 2.2 秒で解除します。時間指定の計測は最大 300 秒で、端末側では切替時間を含め 315 秒で解除します。連続転送にはこの上限がありません。次の完全停止方式とは別の試験です。

## デスクトップ全体の転送試験（0.1.7）

Windows 11 x64、NVIDIA の NVENC 対応 GPU と Video Codec SDK 13.0 対応ドライバー、単一の RDP モニターを対象にしています。Windows 側の補助プログラムは手動起動で、接続中の同じ Aura だけに送ります。映像ファイルを作らず、受信数や性能カウンターを出力します。画面全体に映っているものが対象になるため、試験時には機密情報を閉じてください。

1. Windows のプロジェクト直下で以下の準備を行います。ビルド時に Zig 0.14.1 と NVENC ヘッダー 13.0.19.0 をハッシュ照合して `.deps/stream` に展開します。最初の動作確認では生成模様のみを使います。
2. Aura の「GPU 映像転送（実験機能）」をオンにしてから Windows に接続します。解像度や表示倍率は普段のままで構いません。試験中のサイズ変更は避けてください。
3. 同じ Windows セッションで計測や転送を開始します。標準映像に復帰するときも RDP 接続は維持します。試験中は Aura の「GPU 転送を停止」または試験ウィンドウにフォーカスがあるときの Esc で中断できます。

```powershell
./tools/windows/BuildStream.ps1
powershell.exe -NoProfile -STA -File tools/windows/Stream.ps1
# 以下は上記の許可を付けて接続した Windows デスクトップ内で実行
powershell.exe -NoProfile -STA -File tools/windows/Stream.ps1 -Run -Timing
# ウィンドウとモニターの取得間隔を同時に比較する場合
powershell.exe -NoProfile -STA -File tools/windows/Stream.ps1 -Run -Timing -Fps 60 -CompareWindow
powershell.exe -NoProfile -STA -File tools/windows/Stream.ps1 -Run -Scale 75 -Fps 30 -Kbps 5000 -Seconds 7
```

`-Timing` は GPU の画像を読み出さず Windows Graphics Capture のフレーム時刻だけを計測します。転送時はモニター全体を D3D11 で縮小し、NVENC で H.264 に圧縮、同じ RDP の DVC から Aura の MediaCodec と TextureView に渡します。倍率は 50〜100% で、転送用の縦横のピクセル数だけに適用します。Windows の解像度と DPI、マウスの座標系は変わりません。

転送試験は最初の約 1.8 秒間、標準映像と同時に全画面を送ってデコーダーを準備します。その後、標準映像を停止して 3〜9 秒間計測し、自動復帰します。切り替え待ちを含めた停止上限は 13 秒です。[実機での測定結果](docs/validation.md) では、停止中の画面取得は約 10 fps でした。`-Fps` は描画目標とエンコードの上限を指定します。

## DVC 映像テスト（0.1.6、検証専用）

Windows から Aura へ、RDP の中に追加した仮想チャネルで小さなテスト模様を送ります。通常の接続ではこのチャネルを登録しません。Windows への常駐ソフトやポートの追加は不要です。

1. 接続時に「GPU 映像転送（実験機能）」をオンにします。検証後は接続画面でオフに戻してください。
2. Windows デスクトップを開いたまま、同一の RDP セッション内で下記を実行します。画面取得対象は手前の試験ウィンドウ内に描画する模様だけです。約 10 秒間、テスト画面を覆わず、ほかのアプリを操作しないでください。
3. 標準映像の停止中は Aura に白黒のテスト画像と受信数が表示されます。中止ボタン、Windows の Esc、チャネル切断、通信途絶（約 2.2 秒）、停止要求から 13 秒経過のいずれかで停止を解除します。ウィンドウ自体を非表示にした場合は、再表示時に通常の再開処理が働きます。

```powershell
# テスト画像の照合のみ、実画面の取得なし
powershell.exe -NoProfile -STA -File tools/windows/Probe.ps1
# 接続中の Windows 側でモニター取得と映像停止・再開を検証
powershell.exe -NoProfile -STA -File tools/windows/Probe.ps1 -Run -Monitor
# 送受信の往復を待たずに取得頻度を比較
powershell.exe -NoProfile -STA -File tools/windows/Probe.ps1 -Run -Cadence
# 対照試験。DXGI と WGC ウィンドウ取得、続いて GDI 単独
powershell.exe -NoProfile -STA -File tools/windows/Probe.ps1 -Run -Gpu
powershell.exe -NoProfile -STA -File tools/windows/Probe.ps1 -Run
```

標準映像の停止前、停止中、再開後を比較します。送るのは 48 × 30 のグレースケール画像で、1 枚につき 1,440 バイトとヘッダーです。照合に合格しなかった画像は送信しません。試験は画像をファイルに保存しません。全画面の動画転送や遅延・帯域の評価は別工程です。

`-Monitor` と `-Cadence` は Windows Graphics Capture のモニター取得を使います。GPU から CPU に転送するのは試験ウィンドウ内の 384 × 240 の領域だけです。8 × 8 ごとに中央の画素を採り、1,440 点すべてが期待した模様と一致した場合に送信します。試験中はマウスを模様の外に置いてください。モニター全体のピクセルを保存することはありません。

通常の照合試験で画像が一致しないときは、仮想チャネル自体の健全性を判定するため合成した縞模様を送ります。結果の `syntheticControls` はこの枚数です。`-Cadence` は一致した新しい模様だけを送ります。実接続での結果と解釈は [検証記録](docs/validation.md) にあります。

## Windows でビルドする

Windows x64、PowerShell 7、JDK 21、Android SDK Platform 36、Build Tools 36.0.0、Windows 用 NDK r27c（27.2.12479018）、WSL の Ubuntu を使います。Gradle Wrapper 9.3.1 と Android Gradle Plugin 9.1.1 を使用します。

1. `JAVA_HOME` に JDK 21 のルートを設定します。未設定の場合はプロジェクト内の `.deps/jdk21` を探します。
2. `ANDROID_HOME` に Android SDK のルートを設定します。既定値は `%LOCALAPPDATA%\Android\Sdk` です。NDK が `%ANDROID_HOME%\ndk\27.2.12479018` 以外にある場合は `ANDROID_NDK_HOME` も指定します。
3. WSL に `Ubuntu` という名前のディストリビューションを用意し、プロジェクトのルートで以下を実行します。

```powershell
# 初回または FreeRDP パッチ更新後。依存ソースのハッシュを検証してコンパイル
.\build.ps1 -Native -Check
# 通常の APK 作成
.\build.ps1
# キャッシュ取得後にクリーンビルド、Lint、単体テスト、APK 検査
.\build.ps1 -Clean -Offline -Check
# PC 内のループバック接続試験。最初の 1 回は -Build が必要
.\tools\loopback\test.ps1 -Build
# 上の試験環境で 1080p 映像を生成し、実機の復号テスト用 APK も作成
.\build.ps1 -Check -Offline -Probe
```

- デバッグ版の出力先は `app/build/outputs/apk/debug/app-debug.apk` です。自分の検証端末にインストールする場合は `adb -s <端末のシリアル> install -r app/build/outputs/apk/debug/app-debug.apk` を使います。デバッグ版には ADB で保存済みの接続先に一度だけ再接続する試験機能があります。
- リリース版はネイティブライブラリの生成後に `.\gradlew.bat :app:assembleRelease` でビルドします。ADB 用の再接続処理は含まれません。配布する場合は自分のリリース鍵で署名してください。
- 初回はネットワークが必要です。WSL の Ubuntu に bash、Python 3、Perl、curl、tar、sha256sum が必要です。ネイティブビルド専用の NDK、CMake、Ninja、FreeRDP、OpenSSL、cJSON、uriparser は [固定した配布元と SHA-256](tools/dependencies.txt) から取得します。作業領域は Windows の `.deps` と WSL の `~/.cache/aurardp/3.35-r27c` です。
- Java だけを Gradle でビルドする場合も、先に `build.ps1` で ARM64 ライブラリを生成します。ビルドやテストによる自動インストールはありません。
- テスト用 Linux ビルドでは別途 C/C++ ツールチェーン、OpenSSL 3 と zlib の開発ファイル、Java 17 以上、OpenSSL CLI を使います。[OpenH264 2.6.0](tools/loopback/openh264.sh) は Linux の映像試験専用にビルドします。テストサーバーや `gfx.h` に変更がなければ `-Build` を省略できます。

## 実装と依存関係

- [FreeRDP 3.35.0](https://github.com/FreeRDP/FreeRDP/releases/tag/3.35.0) のクライアントと WinPR を使用します。[Android の MediaCodec バックエンド](https://github.com/FreeRDP/FreeRDP/blob/3.35.0/libfreerdp/codec/h264_mediacodec.c) は実験的です。[ローカルの変更](tools/codec.py) はハードウェアデコーダーの名前指定と、GFX の各サーフェス以外での余分なデコーダー確保の抑止です。 [GFX の変更](tools/gfx.py) は圧縮後のチャネル受信量の計測と確認応答のタイミング制御に使用します。
- [接続と描画](app/src/main/cpp/aura.c) は JNI と FreeRDP ソフトウェア GDI を使い、変更領域を Android Surface に転送します。入力キューは連続する移動だけをまとめ、押下・解放とスクロールの順序を保ちます。
- [Android のイベント処理](app/src/main/java/dev/aurardp/DesktopView.java) と [RDP 入力変換](app/src/main/java/dev/aurardp/RemoteInput.java) を分離しています。相対移動は [MotionEvent](https://developer.android.com/reference/android/view/MotionEvent#AXIS_RELATIVE_X) の履歴も含めて順番に反映します。[Android 大画面での入力指針](https://developer.android.com/develop/ui/views/touch-and-input/input-compatibility-on-large-screens) と [Android XR 品質ガイド](https://developer.android.com/docs/quality-guidelines/android-xr) を参照しています。

## ライセンス

Aura RDP の独自コードとドキュメントは [MIT License](LICENSE) で公開します。FreeRDP 由来のコード、Gradle Wrapper、その他の外部コンポーネントには、それぞれのライセンスが適用されます。[第三者のライセンスと変更内容](THIRD_PARTY.md) を参照してください。

Android アプリでは接続画面の「オープンソース ライセンス」から本体と同梱ライブラリのライセンスを確認できます。
