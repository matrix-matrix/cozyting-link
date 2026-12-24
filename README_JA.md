# CozyTing Link · Windows と Android の連携版

ここが CozyTing Link のメインリポジトリです。0.7.15 以降に上書き更新すると、次回から両アプリがこのリポジトリで更新を確認します。1.0.6 以降は GitHub に接続できない場合、CNB ミラーに自動で切り替わります。両方の配布元で同じ署名とハッシュ値を検証します。

[紹介サイト](https://matrix-matrix.github.io/cozyting-link/ja/) · [プライバシーポリシー](https://matrix-matrix.github.io/cozyting-link/ja/privacy.html) · [対応機器](https://github.com/matrix-matrix/cozyting-link/blob/main/COMPATIBILITY.md) · [不具合の報告](https://github.com/matrix-matrix/cozyting-link/issues/new/choose) · [質問](https://github.com/matrix-matrix/cozyting-link/discussions) · [セキュリティ報告](https://github.com/matrix-matrix/cozyting-link/security/advisories/new)

[简体中文](README.md) · [English](README_EN.md) · [ダウンロード](https://github.com/matrix-matrix/cozyting-link/releases/tag/v1.0.9) · [ビルド手順](docs/link/build.md)

スマートフォンで朗読を、PC で音楽を再生。二つの音声をミックスし、複数の Xiaomi スピーカーやスマートディスプレイで同時に再生できます。MiPlay 対応なら異なる機種も組み合わせられ、音量は機器ごとに調整できます。

[Windows 1.0.9 x64](https://github.com/matrix-matrix/cozyting-link/releases/download/v1.0.9/CozyTing-Windows-1.0.9-x64-Setup.exe) · [Android 1.0.9 arm64](https://github.com/matrix-matrix/cozyting-link/releases/download/v1.0.9/CozyTing-Link-Android-1.0.9-arm64-v8a.apk) · [中国国内向けダウンロード（CNB）](https://cnb.cool/matrix-matrix-link/cozyting-link/-/releases/tag/v1.0.9) · [SHA-256](https://github.com/matrix-matrix/cozyting-link/releases/download/v1.0.9/SHA256SUMS.txt)

**もう一方の端末にインストールする**　Windows の **Settings → About → Get Android app** で QR コードを表示し、スマートフォンで読み取ります。コードの拡大、保存、APK リンクのコピーもできます。Android のアプリ情報で「Windows 版を入手」を選ぶと、x64 インストーラーのリンクを PC に送ったりコピーしたりできます。ペア設定前は連携画面からも入手できます。

この機能を開くと GitHub と CNB のリリース情報とリンクの有効性を確認します。PC 内で作る QR コードには公開 URL だけが含まれます。対象の端末で[ファイルを照合](https://matrix-matrix.github.io/cozyting-link/ja/privacy.html#verify)してインストールし、6 桁のコードでペア設定を行います。

**録音範囲の切り替え**　ホーム画面には同じ幅のボタンが 2 つ並びます。左は PC 連携、右は現在の録音範囲です。Android 13 以降のワイヤレスモードでは右のボタンで切り替えられます。音源選択と自動検出は単一アプリのときだけ表示し、全体メディアでも再生操作は使えます。設定では左が全体メディア、右が単一アプリです。互換モードで「全体メディア」をタップすると説明が表示されます。「設定を開く」で録音方式の項目に移動できます。Android 13 以降で単一アプリを選ぶ場合は、サイレントモードに切り替えてください。

**再生先の変更**　スマートフォンのホーム画面または Windows の右側で再生先を選べます。スマートフォンの PC 連携画面では、現在の再生先を確認し、プレーヤーやミキサーを操作できます。Windows のスマートフォン操作欄には、前の曲、再生と一時停止、次の曲のボタンが並びます。

**Android 版の更新**　0.7.7 以前をお使いの場合は、[最新のリリース](https://github.com/matrix-matrix/cozyting-link/releases/latest)から署名済み APK を一度だけ上書きインストールしてください。0.7.8 から新しいタグでアプリ内の更新確認ができます。

**Windows の更新通知**　「Settings → About」の「Check for Windows updates every 24 hours」は既定でオンです。24 時間に 1 回まで自動確認し、GitHub に接続できないときは CNB を試します。Windows の新しい正式版があるときは、メイン画面のタイトル下にある通知をクリックできます。トレイメニューと「About」にも新しいバージョンが表示されます。Android 版だけの更新では PC に通知しません。

**インストール**　自動確認では通知のみを行い、ダウンロードやインストールは行いません。オフにしても「Settings → About → Check updates」またはトレイメニューからいつでも確認できます。「Download and install」を選ぶと署名付きの更新情報とインストーラーを検証して上書きします。PC の配信は停止し、設定を保持したままアプリが再び開きます。

**両方のバージョンを合わせる必要はありますか？**　異なるバージョンでも使えます。スマートフォンの「PC 連携 → 接続情報」で Windows 版、PC の「Phone link → Connection & control」で Android 版のバージョンを確認できます。旧版では情報が届かない場合があります。スピーカーの一括ミュート操作、音声の補完、送信先の同期などに相手側が対応していないと確認できたときだけ更新を勧めます。案内が出ても再生は続けられます。

Windows インストーラーは未署名です。インストールする前に SHA-256 の値を照合してください。

PC がオンラインでスマホからのリモート操作を許可しているときは、ホーム画面の出力先に 4 つのボタンが表示されます。両方、PC のみ、スマホのみ、各端末での再生から選べます。PC を切断すると端末再生の行に戻ります。更新は「設定」のアプリ情報から確認できます。[matrix-matrix/cozyting-link のリリース](https://github.com/matrix-matrix/cozyting-link/releases)が対象です。

Android の通知では、PC との連携時に「スマホ」と「PC」の配信先を個別に切り替えられます。青いボタンが配信中の音源です。複数のスピーカーやスマートディスプレイに配信すると、音源と台数の間で機器名がスクロールします。両アプリとも「部屋名·機器名」の順に表示し、機器が通知した名前をそのまま使います。ペア設定済みのワイヤレス デバッグで配信する場合は、通知を開いたまま切り替えられます。新たに画面共有の許可が必要な場合は通知タイトルから操作します。通知のタイトルや余白、またはクイック設定のタイルをタップすると、ホーム画面が直接開きます。通知内の二つのスイッチは再生先の切り替え専用です。PC と連携していないときは「スマホ配信」「端末で再生」の二択です。ホーム画面で、歯車をタップすると PC 連携の設定を開けます。[画面例](docs/link/android.md#图标和电脑协同入口)

**機器の選択と音量**　両方で同じスピーカーを検出し、双方向のリモコン操作を許可してください。片方で機器を選ぶともう一方にも反映されます。再生先は別に指定できます。− / + ボタンで音量を 1 ポイントずつ調整できます。PC のみで配信するときは、スマートフォンの画面でスピーカー全体と各機器の音量を操作できます。本体の音量キーはスマートフォン側に作用します。新しいスピーカーのアドレスを許可するときは Windows で管理者の確認が必要です。

**Windows の設定**　専用ウィンドウから起動設定、音声、音量保護、接続の修復、更新情報を確認できます。音声は仮想デバイスを優先し、利用できない場合はシステムのループバックを使います。トレイではスマホ接続時に 4 項目、未接続時に 2 項目から選択できます。[音声](docs/link/windows-audio.png) · [詳細設定](docs/link/windows-advanced.png)

**ドライバーの導入**　既存の VB-CABLE を検出します。未導入の場合は、公式パッケージのダウンロードと検証を選択し、メーカーの画面で Install Driver を押します。初期設定では CABLE Input を「小米妙播」に変更し、独自の名前は維持します。アンインストール時は Link の変更を復元します。共有ドライバーは明示的に Remove Driver を選択しない限り保持されます。

**VB-CABLE の再生デバイス**　Windows のインストーラーでは CABLE In 16ch を非表示にする設定が初めから選択されています。この端子は他のアプリでも使用できなくなるため、必要な場合はチェックを外してください。通常の入力と CABLE Output は引き続き使えます。再インストール時にチェックを外すか、アンインストールすると、アプリが無効にした端子が復元されます。元から無効だった場合は変更しません。

**遅延の設定**　朗読には「低延迟」（250 ミリ秒）がおすすめです。音が途切れたら「均衡」（既定の 400 ミリ秒）または「标准」（800 ミリ秒）をお試しください。「极速」（150 ミリ秒）は安定した回線で 1 台のスピーカーを使う場合に適しています。150 ミリ秒未満は実験用です。両端末から配信するときは、どちらで操作しても PC 側の共通バッファが変わります。両端末の配信とスマホ単独の配信を直接切り替えると、現在のグループ遅延を引き継ぎます。表示される推定値にはスマホからの転送、ミックス待ち、スピーカー内部の処理時間は含まれません。

両方を最新版に更新すると、PC はスマホのロスレス音声を優先し、遅れた部分を暗号化された UDP の圧縮音声で補えます。UDP が使えない場合は 2 本の TCP 接続を使います。ネットワーク全体が途切れると音が切れる場合があります。スマホの一時ミュートは配信終了時に解除されます。異常終了後に理由を確認できない場合はホーム画面で音量を戻すか、ミュートを維持するかを選べます。

**接続が切れたとき**　スマホは約 15 秒間、元のミックスへの復帰を試みます。自動でスマホの直接配信に切り替わることはありません。PC を終了する前に「スマホのみ配信」を選ぶと、スマホで再生を続けられます。スピーカーから切り替え通知が届いた場合、PC は送信状況と機器の応答を確認します。

**Windows の音量とミュート**　PC のみ、または両方の配信を開始すると、機器ごとの音量を保ったまま Windows の音量がグループの主音量に合います。主音量を 50% から 55% に上げると、30% と 50% の機器は 35% と 55% になります。元の最低値 30% より下げると、両方が主音量にそろいます。その後は機器の個別調整や選択の変更まで同じ音量で動きます。個別調整では主音量は変わりません。ミュートはスマホ音声を含む配信全体に適用されます。保護上限を超えるときはアプリ内で確認してください。スマホのみの配信やローカル再生に戻すと、PC の出力先、音量、ミュート状態が元に戻ります。

<p align="center">
  <a href="docs/link/home-day.png"><img src="docs/link/home-day.png" width="285" alt="Android · Light"></a>
  <a href="docs/link/home-night.png"><img src="docs/link/home-night.png" width="285" alt="Android · Dark"></a>
</p>

*スマホのホーム画面。再生情報と機器名は表示例です。*

Android 11 以降の初期設定はワイヤレス方式とグローバルメディアです。初回はワイヤレス デバッグをペア設定してください。複数のアプリの音声が含まれることがあります。

Android の設定では、ワイヤレス デバッグの状態と通常時・配信時のスイッチをまとめて表示します。任意の自動化権限は音量キー補助と共用します。バックグラウンドでの操作と補助機能の設定は「音量キーの設定」にまとめました。


## 言語とミュート

Windows の「Settings → General → Language」ではシステム設定、簡体字中国語、英語を選べます。既定では簡体字中国語の環境のみ中国語、それ以外は英語です。Link が名前を付けた出力は「小米妙播」または「Mi Play」に切り替わります。ユーザーが変更した名前は維持されます。

マスター音量の横にあるスピーカーを押すと、各機器の音量を保ったまま全出力をミュートできます。もう一度押すと解除されます。PC から配信中にスマホが終了してもミュートは続きます。再接続後はどちらからでも解除でき、配信を終了するとリセットされます。

## 使い方

1. PC、スマートフォン、MiPlay 対応機器を同じ家庭内 LAN に接続します。Windows 10 バージョン 2004 以降と [.NET 8 デスクトップ ランタイム x64](https://dotnet.microsoft.com/download/dotnet/8.0) が必要です。システムのループバックか、インストール時に選択した [VB-CABLE](https://vb-audio.com/Cable/) を使用します。
2. Android 10 以降では、システムで画面共有を許可すると対象メディアの音声を送れます。Android 11 以降ではワイヤレス デバッグのペアリングが利用できます。アプリごとの分離は Android 13 以降に対応します。Google Play 版の番茄小説で切り替え前から再生中の音声を扱う処理も追加しました。
3. スマホのロックを解除して CozyTing Link のホーム画面を開き、Windows の「Phone link」で「Find phone」を押します。スマホを選んで「Pair」を押し、パソコンに表示される 6 桁のコードをスマホに入力します。画面が開かない場合はスマホの「PC 連携」を押してください。信頼できる端末だけをペアリングしてください。初回は相互のリモコン操作とスマホ音声の受信が有効になります。無感モードの設定後は、ロック中でもパソコンから配信を開始できます。ペアリングだけでは配信は始まりません。個別に無効にした設定は再接続後も維持されます。
4. PC でミックスした同じステレオ音声を各機器に送ります。音源ごとの音量と、機器ごとの音量・遅延を調整できます。機器と音量はメイン画面で操作します。キャスト中の遅延と機器ごとの補正も両方のメイン画面から調整できます。リモコン操作を許可した状態でスマホから更新すると、PC でも再検索します。[Windows のリモコン](docs/link/windows-source.png) にキャプチャモード、アプリ名、配信先が表示されます。単一アプリで配信中は「Choose audio app」で登録したアプリを切り替えられます。5 台以上のスピーカーがあるときは、主音量を表示したまま一覧を縦にスクロールできます。「PC のみ配信」ではスマートフォンでローカル再生し、「スマホのみ配信」ではスマートフォンから直接キャストします。「個別に再生」では接続を維持して配信を停止します。

[![機器と音量の設定を左側、スマートフォンとの連携とミキサーを右側に表示](docs/link/windows-rooms.png)](docs/link/windows-rooms.png)

*ペアリング前の画面例です。レイアウトテスト用の二つの模擬受信機を使用しています。*

音量キー補助は Android のユーザー補助設定で手動で有効にできます。この補助機能とワイヤレス デバッグの自動切り替えには、強力な `WRITE_SECURE_SETTINGS` 権限と対応する OS が必要です。[設定と権限の取り消し手順（中国語）](docs/link/android.md) を確認してください。

実機でのミックス再生は Xiaomi Smart Home Screen 10 一台で確認した後、[二台の同時再生](COMPATIBILITY.md) も確認しました。複数台の同期と再接続は二台の模擬受信機で検証しています。[変更点](docs/link/changes.md) · [AGPL-3.0-only](LICENSE)

## Android の任意の権限

**手動**　Link のバックグラウンド音量操作を有効にし、必要なら Android のユーザー補助で Link の音量キー補助を手動でオン・オフします。ワイヤレス デバッグはペア設定後に開発者向けオプションから切り替えます。手動操作には下記の権限は不要です。

**スマートフォンで許可する場合（Android 11 以降）**　[WRITE_SECURE_SETTINGS](https://developer.android.com/reference/android/Manifest.permission#WRITE_SECURE_SETTINGS) は、複数のシステム設定を変更できる強い権限です。Link は自分の音量キー補助とワイヤレス デバッグの切り替えに使います。信頼できる APK にのみ許可してください。

1. 信頼できる Wi-Fi に接続し、開発者向けオプションとワイヤレス デバッグを有効にします。Link とこの端末をペア設定します。PC とのペア設定は別に行います。
2. ペア設定直後の案内か設定内の「自動設定の権限」で「PC なしで許可」を選びます。説明を読み「許可」を押し、「状態を確認」で結果を確認します。必要な項目だけ自動切り替えを有効にします。
3. 取り消す場合はキャストと音量キーのリモコン操作を終了し、ワイヤレス デバッグをオンにしてから「権限を取り消す → 取り消す」を選びます。必要に応じて Link を開き直し、状態を確認します。設定は保存されます。使用中のサービスは別途確認してください。

**USB 経由で許可する場合**　信頼できる PC に USB デバッグを許可したスマートフォンを一台だけ接続し、[Platform-Tools](https://developer.android.com/tools/releases/platform-tools) のフォルダで PowerShell を開きます。

```powershell
.\adb.exe -d shell pm grant io.github.matrixmatrix.cozyting.link android.permission.WRITE_SECURE_SETTINGS
.\adb.exe -d shell "dumpsys package io.github.matrixmatrix.cozyting.link | grep 'android.permission.WRITE_SECURE_SETTINGS: granted='"
```

`granted=true` を確認し、Link で必要な自動設定を選びます。音量キー補助はキャスト前にオフにし、バックグラウンド音量操作はオンにします。ワイヤレス デバッグには初回のペア設定、開発者向けオプションと Wi-Fi 接続が必要です。

**USB 経由で取り消す場合**　キャストとリモコンを終了し、二つの自動設定をオフにして、Android 側でも不要なサービスを停止します。取り消しだけでは動作中のサービスは止まりません。次のコマンドを実行し、上記の確認を繰り返します。

```powershell
.\adb.exe -d shell pm revoke io.github.matrixmatrix.cozyting.link android.permission.WRITE_SECURE_SETTINGS
```

[JasirVoriya/cozyting](https://github.com/JasirVoriya/cozyting) の [v0.9.14](https://github.com/JasirVoriya/cozyting/releases/tag/v0.9.14) と [a0e3357](https://github.com/JasirVoriya/cozyting/tree/a0e3357e9baa71d9eb1594a17f46366be7857fbb) までの修正を基にした非公式フォークです。
