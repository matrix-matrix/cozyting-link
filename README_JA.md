# CozyTing Link · Windows と Android の連携版

ここが CozyTing Link のメインリポジトリです。0.7.15 以降に上書き更新すると、次回から両アプリがこのリポジトリで更新を確認します。1.0.6 以降は GitHub に接続できない場合、CNB ミラーに自動で切り替わります。両方の配布元で同じ署名とハッシュ値を検証します。

[紹介サイト](https://matrix-matrix.github.io/cozyting-link/ja/) · [プライバシーポリシー](https://matrix-matrix.github.io/cozyting-link/ja/privacy.html) · [対応機器](https://github.com/matrix-matrix/cozyting-link/blob/main/COMPATIBILITY.md) · [不具合の報告](https://github.com/matrix-matrix/cozyting-link/issues/new/choose) · [質問](https://github.com/matrix-matrix/cozyting-link/discussions) · [セキュリティ報告](https://github.com/matrix-matrix/cozyting-link/security/advisories/new)

[简体中文](README.md) · [English](README_EN.md) · [ダウンロード](https://github.com/matrix-matrix/cozyting-link/releases/tag/v1.0.21) · [ビルド手順](docs/link/build.md)

スマートフォンで朗読を、PC で音楽を再生。二つの音声をミックスし、複数の Xiaomi スピーカーやスマートディスプレイで同時に再生できます。MiPlay 対応なら異なる機種も組み合わせられ、音量は機器ごとに調整できます。

[Windows 1.0.17 x64](https://github.com/matrix-matrix/cozyting-link/releases/download/v1.0.17/CozyTing-Windows-1.0.17-x64-Setup.exe) · [Android 1.0.21 arm64](https://github.com/matrix-matrix/cozyting-link/releases/download/v1.0.21/CozyTing-Link-Android-1.0.21-arm64-v8a.apk) · [CNB · Windows 1.0.17](https://cnb.cool/matrix-matrix-link/cozyting-link/-/releases/tag/v1.0.17) · [CNB · Android 1.0.21](https://cnb.cool/matrix-matrix-link/cozyting-link/-/releases/tag/v1.0.21) · [SHA-256](https://github.com/matrix-matrix/cozyting-link/releases/download/v1.0.21/SHA256SUMS.txt)

**Android 1.0.21 · ADB 認証のタイムアウト**　新規ペア設定時に期限を無効にする項目が初めから選択されています。承認済みの全 USB・ワイヤレス デバッグ機器が対象です。チェックを外せます。更新だけでは設定は変わりません。

**[スマートディスプレイから再生を操作](#家庭用スマートディスプレイから再生を操作する)**。両端を一緒に一時停止し、朗読の章を変えずに曲を送れます。

Spotify などで音声取得が制限された場合は [Bluetooth の手順](https://matrix-matrix.github.io/cozyting-link/ja/#bluetooth) をご確認ください。Windows のタイトルの下には PC とスマホの状態が個別に表示されます。

**もう一方の端末にインストールする**　Windows の **Settings → About → Get Android app** で QR コードを表示し、スマートフォンで読み取ります。コードの拡大、保存、APK リンクのコピーもできます。Android のアプリ情報で「Windows 版を入手」を選ぶと、x64 インストーラーのリンクを PC に送ったりコピーしたりできます。ペア設定前は連携画面からも入手できます。

この機能を開くと GitHub と CNB のリリース情報とリンクの有効性を確認します。PC 内で作る QR コードには公開 URL だけが含まれます。対象の端末で[ファイルを照合](https://matrix-matrix.github.io/cozyting-link/ja/privacy.html#verify)してインストールし、6 桁のコードでペア設定を行います。

**録音範囲の切り替え**　ホーム画面には同じ幅のボタンが 2 つ並びます。左は PC 連携、右は現在の録音範囲です。Android 13 以降のワイヤレスモードでは右のボタンで切り替えられます。音源選択と自動検出は単一アプリのときだけ表示し、全体メディアでも再生操作は使えます。設定では左が全体メディア、右が単一アプリです。互換モードで「全体メディア」をタップすると説明が表示されます。「設定を開く」で録音方式の項目に移動できます。Android 13 以降で単一アプリを選ぶ場合は、サイレントモードに切り替えてください。

**再生先の変更**　スマートフォンのホーム画面または Windows の右側で再生先を選べます。スマホのホーム画面で PC の再生を操作し、PC 連携画面で再生先の確認とミックスの調整ができます。Windows のスマートフォン操作欄には、前の曲、再生と一時停止、次の曲のボタンが並びます。

**Android 版の更新**　0.7.7 以前をお使いの場合は、[最新のリリース](https://github.com/matrix-matrix/cozyting-link/releases/latest)から署名済み APK を一度だけ上書きインストールしてください。0.7.8 から新しいタグでアプリ内の更新確認ができます。

**Windows の更新通知**　「Settings → About」の「Check for Windows updates every 24 hours」は既定でオンです。24 時間に 1 回まで自動確認し、GitHub に接続できないときは CNB を試します。Windows の新しい正式版があるときは、メイン画面のタイトル右側にある通知をクリックできます。トレイメニューと「About」にも新しいバージョンが表示されます。Android 版だけの更新では PC に通知しません。

**インストール**　自動確認では通知のみを行い、ダウンロードやインストールは行いません。オフにしても「Settings → About → Check updates」またはトレイメニューからいつでも確認できます。「Download and install」を選ぶと署名付きの更新情報とインストーラーを検証して上書きします。PC の配信は停止し、設定を保持したままアプリが再び開きます。

**両方のバージョンを合わせる必要はありますか？**　異なるバージョンでも使えます。スマートフォンの「PC 連携 → 接続情報」で Windows 版、PC の「Phone link → Connection & control」で Android 版のバージョンを確認できます。旧版では情報が届かない場合があります。スピーカーの一括ミュート操作、音声の補完、送信先の同期などに相手側が対応していないと確認できたときだけ更新を勧めます。案内が出ても再生は続けられます。

Windows インストーラーは未署名です。インストールする前に SHA-256 の値を照合してください。

[コード署名ポリシー · Code signing policy](https://matrix-matrix.github.io/cozyting-link/ja/signing.html) · [構成とライセンス](windows/COMPONENTS.md) · [Windows のテストビルド](https://github.com/matrix-matrix/cozyting-link/actions/workflows/windows-installer.yml)

PC がオンラインでスマホからのリモート操作を許可しているときは、ホーム画面の出力先に 4 つのボタンが表示されます。両方、PC のみ、スマホのみ、各端末での再生から選べます。PC を切断すると端末再生の行に戻ります。更新は「設定」のアプリ情報から確認できます。[matrix-matrix/cozyting-link のリリース](https://github.com/matrix-matrix/cozyting-link/releases)が対象です。

Android の通知では、PC との連携時に「スマホ」と「PC」の配信先を個別に切り替えられます。青いボタンが配信中の音源です。複数のスピーカーやスマートディスプレイに配信すると、音源と台数の間で機器名がスクロールします。両アプリとも「部屋名·機器名」の順に表示し、機器が通知した名前をそのまま使います。ペア設定済みのワイヤレス デバッグで配信する場合は、通知を開いたまま切り替えられます。新たに画面共有の許可が必要な場合は通知タイトルから操作します。通知のタイトルや余白、またはクイック設定のタイルをタップすると、ホーム画面が直接開きます。通知内の二つのスイッチは再生先の切り替え専用です。PC と連携していないときは「スマホ配信」「端末で再生」の二択です。ホーム画面で、歯車をタップすると PC 連携の設定を開けます。[画面例](docs/link/android.md#图标和电脑协同入口)

**機器の選択と音量**　両方で同じスピーカーを検出し、双方向のリモコン操作を許可してください。片方で機器を選ぶともう一方にも反映されます。再生先は別に指定できます。− / + ボタンで音量を 1 ポイントずつ調整できます。PC のみで配信するときは、スマートフォンの画面でスピーカー全体と各機器の音量を操作できます。本体の音量キーはスマートフォン側に作用します。新しいスピーカーのアドレスを許可するときは Windows で管理者の確認が必要です。

**Windows の設定**　専用ウィンドウから起動設定、音声、音量保護、接続の修復、更新情報を確認できます。音声は仮想デバイスを優先し、利用できない場合はシステムのループバックを使います。トレイではスマホ接続時に 4 項目、未接続時に 2 項目から選択できます。[音声](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/windows-audio.png) · [詳細設定](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/windows-advanced.png)

**ドライバーの導入**　既存の VB-CABLE を検出します。未導入の場合は、公式パッケージのダウンロードと検証を選択し、メーカーの画面で Install Driver を押します。初期設定では CABLE Input を「小米妙播」に変更し、独自の名前は維持します。アンインストール時は Link の変更を復元します。共有ドライバーは明示的に Remove Driver を選択しない限り保持されます。

**VB-CABLE の再生デバイス**　Windows のインストーラーでは CABLE In 16ch を非表示にする設定が初めから選択されています。この端子は他のアプリでも使用できなくなるため、必要な場合はチェックを外してください。通常の入力と CABLE Output は引き続き使えます。再インストール時にチェックを外すか、アンインストールすると、アプリが無効にした端子が復元されます。元から無効だった場合は変更しません。

**遅延の設定**　朗読には「低延迟」（250 ミリ秒）がおすすめです。音が途切れたら「均衡」（既定の 400 ミリ秒）または「标准」（800 ミリ秒）をお試しください。「极速」（150 ミリ秒）は安定した回線で 1 台のスピーカーを使う場合に適しています。150 ミリ秒未満は実験用です。両端末から配信するときは、どちらで操作しても PC 側の共通バッファが変わります。両端末の配信とスマホ単独の配信を直接切り替えると、現在のグループ遅延を引き継ぎます。表示される推定値にはスマホからの転送、ミックス待ち、スピーカー内部の処理時間は含まれません。

両方を最新版に更新すると、PC はスマホのロスレス音声を優先し、遅れた部分を暗号化された UDP の圧縮音声で補えます。UDP が使えない場合は 2 本の TCP 接続を使います。ネットワーク全体が途切れると音が切れる場合があります。スマホの一時ミュートは配信終了時に解除されます。異常終了後に理由を確認できない場合はホーム画面で音量を戻すか、ミュートを維持するかを選べます。

**接続が切れたとき**　Wi-Fi が一時的に切れた場合は、元の配信への復帰を試みます。スマホが LAN に接続できない状態が 45 秒続くと、本体再生に戻ります。再接続後にスマホの音声を送るには、スマホのみの配信または両端配信をもう一度選んでください。

ミックス中も PC は配信を続けられます。本体再生に戻るときに Link はプレーヤーを一時停止しないため、スマホのスピーカーから音が出ることがあります。長時間の機内モードを解除しても、前回の配信に関するワイヤレス デバッグの確認画面は表示されません。

スマホが LAN に接続中なら、スピーカーがオフラインでも 45 秒の制限はかかりません。直接配信では接続中の機器で再生を続けます。再試行しても 60 秒間すべての機器に接続できない場合、Link は一時停止を要求して本体出力に戻します。

**Windows の音量とミュート**　PC 単独または同時配信でシステム音量が連動しているときは、機器ごとの音量を保ったまま Windows の音量がグループの主音量に合います。主音量を 50% から 55% に上げると、30% と 50% の機器は 35% と 55% になります。元の最低値 30% より下げると、両方が主音量にそろいます。その後は機器の個別調整や選択の変更まで同じ音量で動きます。個別調整では主音量は変わりません。ミュートはスマホ音声を含む配信全体に適用されます。保護上限を超えるときはアプリ内で確認してください。スマホのみの配信やローカル再生に戻すと、PC の出力先、音量、ミュート状態が元に戻ります。

<p align="center">
  <a href="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/home-day.png"><img src="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/home-day.png" width="285" alt="Android · Light"></a>
  <a href="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/home-night.png"><img src="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/home-night.png" width="285" alt="Android · Dark"></a>
</p>

*スマホのホーム画面。再生情報と機器名は表示例です。*

Android 11 以降の初期設定はワイヤレス方式とグローバルメディアです。初回はワイヤレス デバッグをペア設定してください。複数のアプリの音声が含まれることがあります。

ワイヤレス デバッグのカードでは、現在の状態を確認し、通常時と配信中の動作を個別に設定できます。更新前に必要なときだけオンにする設定を使っていた場合は「自動管理」、オフだった場合は「手動管理」になります。

## ADB 認証のタイムアウト

Android の標準設定では、システムが記録した各 ADB 接続の最終時刻から 7 日間使わないと認証が失効します。毎日音声を配信していても、この記録が更新されるとは限りません。

> [!WARNING]
> 期限を無効にすると、このスマホで承認済みのすべての USB とワイヤレス デバッグ機器は、長期間未使用でも認証が失効しません。共有の PC を使う場合は期限を残し、不要な認証は開発者向けオプションで取り消してください。

新規ペア設定では「ペア設定完了時に ADB 認証のタイムアウトを無効にする」が初めから選択されています。期限を残す場合は完了前にチェックを外してください。高度な自動化の権限を許可してペア設定を完了すると適用されます。許可しなくてもペア設定はできます。

既存のペア設定は更新や再確認だけでは変更されません。「設定 → キャストとシステム権限 → ワイヤレス デバッグ → ADB 認証のタイムアウトを無効にする」でオンにすると期限を無効にし、オフにすると元の期間に戻します。

期限を戻す場合は、権限の取り消しやアンインストールの前にオフにしてください。以前から期限が無効で元の期間の記録がない場合は 7 日に戻ります。変更できない場合は開発者向けオプションを確認してください。

「オンを維持」は配信中のデバッグを管理します。期限の無効化でデバッグがオンになったり、新しい機器が承認されたり、失効したペア設定が復旧したりすることはありません。拒否された場合は「保存したペア設定を再確認」を選び、必要に応じてペア設定をやり直してください。


## 言語とミュート

Windows の「Settings → General → Language」ではシステム設定、簡体字中国語、英語を選べます。既定では簡体字中国語の環境のみ中国語、それ以外は英語です。Link が名前を付けた出力は「小米妙播」または「Mi Play」に切り替わります。ユーザーが変更した名前は維持されます。

PC 単独またはスマートフォンとの同時配信中に、Windows の既定の出力先が Link で使っている機器と一致していることを確認してください。システム音量の連動が有効なときは、キーボードのメディアミュートキー、タスクバーのミュート、PC 版 Link の主音量横のスピーカー、遠隔操作を許可したスマートフォンの Link から、同じ配信音声をミュートできます。どこからでも解除できます。

ミュート中も再生は進み、各機器の音量はそのままです。PC が配信中ならスマートフォンの Link を終了してもミュートは続きます。再接続後はスマートフォンでも解除できます。着信音の消音や通知のミュートモードは連動しません。PC からの配信を終了すると元の音量とミュート状態に戻ります。スマートフォン単独で配信しているときは、PC の音量キーで PC 本体の音を操作できます。

## 使い方

1. PC、スマートフォン、MiPlay 対応機器を同じ家庭内 LAN に接続します。Windows 10 バージョン 2004 以降と [.NET 8 デスクトップ ランタイム x64](https://dotnet.microsoft.com/download/dotnet/8.0) が必要です。システムのループバックか、インストール時に選択した [VB-CABLE](https://vb-audio.com/Cable/) を使用します。
2. Android 10 以降では、システムで画面共有を許可すると対象メディアの音声を送れます。Android 11 以降ではワイヤレス デバッグのペアリングが利用できます。アプリごとの分離は Android 13 以降に対応します。Google Play 版の番茄小説で切り替え前から再生中の音声を扱う処理も追加しました。
3. スマホのロックを解除して CozyTing Link のホーム画面を開き、Windows の「Phone link」で「Find phone」を押します。スマホを選んで「Pair」を押し、パソコンに表示される 6 桁のコードをスマホに入力します。画面が開かない場合はスマホの「PC 連携」を押してください。信頼できる端末だけをペアリングしてください。初回は相互のリモコン操作とスマホ音声の受信が有効になります。無感モードの設定後は、ロック中でもパソコンから配信を開始できます。ペアリングだけでは配信は始まりません。個別に無効にした設定は再接続後も維持されます。
4. PC でミックスした同じステレオ音声を各機器に送ります。音源ごとの音量と、機器ごとの音量・遅延を調整できます。機器と音量はメイン画面で操作します。キャスト中の遅延と機器ごとの補正も両方のメイン画面から調整できます。リモコン操作を許可した状態でスマホから更新すると、PC でも再検索します。[Windows のリモコン](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/windows-source.png) にキャプチャモード、アプリ名、配信先が表示されます。単一アプリで配信中は「Choose audio app」で登録したアプリを切り替えられます。5 台以上のスピーカーがあるときは、主音量を表示したまま一覧を縦にスクロールできます。「PC のみ配信」ではスマートフォンでローカル再生し、「スマホのみ配信」ではスマートフォンから直接キャストします。「個別に再生」では接続を維持して配信を停止します。

[![機器と音量の設定を左側、スマートフォンとの連携とミキサーを右側に表示](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/windows-rooms.png)](https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/windows-rooms.png)

*ペアリング済みの Bluetooth 同時再生例です。機器名とアドレスは表示例です。*

音量キー補助は Android のユーザー補助設定で手動で有効にできます。この補助機能とワイヤレス デバッグの自動切り替えには、強力な `WRITE_SECURE_SETTINGS` 権限と対応する OS が必要です。[設定と権限の取り消し手順（中国語）](docs/link/android.md) を確認してください。

実機でのミックス再生は Xiaomi Smart Home Screen 10 一台で確認した後、[二台の同時再生](COMPATIBILITY.md) も確認しました。複数台の同期と再接続は二台の模擬受信機で検証しています。[変更点](docs/link/changes.md) · [AGPL-3.0-only](LICENSE)

## 家庭用スマートディスプレイから再生を操作する

スマホで番茄小説を朗読しながら PC で音楽を流すとき、妙播の再生画面で「次へ」を押すと、朗読を続けたまま曲を変えられます。「一時停止」で両方を止め、どちらの画面でも「再生」を押すと、今回 Link が止めたプレーヤーだけが再開します。片方だけの配信では配信元だけを操作します。

Android 1.0.21 と Windows 1.0.17 を使用し、Link でペアリングして相互操作を許可します。Android では通知へのアクセスが必要です。プレーヤーは OS のメディア操作に対応している必要があります。本体の音量キーはその機器だけに作用し、音量の通知を受けるとスライダーも更新されます。

Android の「PC 連携 → 同時再生中のスピーカーの曲送り」または Windows の「Phone link → Playback → Speaker skips」で設定します。変更は両端に反映されます。

<p align="center">
  <a href="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/tracks-ja.png"><img src="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/tracks-ja.png" width="38%" alt="Android で曲送りの対象と朗読の保護を設定"></a>
  <a href="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/tracks-win-en.png"><img src="https://cnb.cool/matrix-matrix-link/cozyting-link/-/git/raw/main/docs/link/tracks-win-en.png" width="59%" alt="Windows の曲送り設定（英語表示）"></a>
</p>

- **自動**では再生中の一方だけに曲送りを送ります。両方が再生中なら音楽を優先します。両方が音楽なら Link で最後に操作した側、まだ操作していなければ PC が対象です。確認画面は出ません。
- **スマホ / PC** で対象を固定できます。指定した側が一時停止中、保護対象、または操作できない場合、もう一方の曲は変わりません。
- **曲送りで朗読アプリを除外**は同時再生時に既定でオンです。対象を固定しても、認識した朗読アプリの章は変わりません。一時停止と再開は可能です。章を送りたい場合は保護を解除し、対応するアプリのある端末を選びます。

中国本土版と Google Play 版の番茄小説に対応しています。メディアの種類を正しく通知しないアプリでは、音楽側に固定してください。Xiaomi スマートディスプレイ 10 を 2 台使い、Wi-Fi と Bluetooth での同時一時停止と再開、スマホ単独の操作、Bluetooth での曲送りを確認しました。対応は機器のファームウェアと再生アプリによって異なります。

## Bluetooth でスマホと PC の音を同時に再生する

一部のアプリで Wi-Fi 経由の音声取得が制限される場合、スマホから Windows に Bluetooth で音声を送り、PC の音と合わせて家庭内ネットワーク経由で MiPlay 対応機器に配信できます。**自動切り替えを有効にすると、スマホ単独で配信中でも、バックグラウンドで PC の音が一緒に流れる場合があります。** アプリ単位で音声を分けたい場合は自動切り替えをオフにしてください。

1. Android 1.0.21 と Windows 1.0.17 を使用し、同じ LAN で Link のペアリングを完了します。相互操作、PC でのスマホ音声の受信、ミックスを許可します。
2. OS の Bluetooth 設定でもスマホと PC をペアリングします。「付近のデバイス」の許可を求められたら確認します。PC には Bluetooth 音声受信機能（A2DP Sink）が必要です。
3. Windows の出力で Mi Play を選び、配信先のスピーカーを選択します。自動切り替えを有効にするか、両端配信中に手動で Bluetooth に切り替えます。Spotify の再生先は「このスマートフォン」のままにします。
4. 最初はスピーカーの音量を下げてください。Android 13 以降で接続先を確認できる場合、ミュート中を除き、その PC への Bluetooth 音量を一時的に最大にします。終了時には手動変更を優先します。スマホの他のメディア音も含まれるため、音源別の調整には Wi-Fi を使ってください。
5. 切り替え時に再生が数秒止まることがあります。一時停止や曲送りでは Bluetooth を維持します。手動で Wi-Fi に戻すか、配信を終了してください。次回は Wi-Fi が優先されます。PC は起動してオンラインのままにし、Bluetooth の範囲内でお使いください。配信先は引き続き MiPlay 対応機器に限ります。

[画像付きの手順](https://matrix-matrix.github.io/cozyting-link/ja/#bluetooth)

## Android の任意の権限

**まず基本の音量操作を試す**　「設定 → キャストとシステム権限 → 音量キーの設定」で「バックグラウンド音量操作」をオンにします。スマートフォンから配信中は通常、ホーム画面やロック画面から音量キーでスピーカーを操作できます。番茄小説などを開くと端末の音量が優先される場合は、音量キー補助を試してください。動作は端末とアプリによって異なります。

**スイッチの連動**　「キャスト中のみ音量キー補助を自動で有効にする」をオンにすると、バックグラウンド音量操作もオンになります。次にスマートフォン単独または PC と同時に配信を始めるときに補助を試みます。Link で「配信していないときも補助をオン」を選び、サービスが起動した場合もバックグラウンド音量操作が有効になります。PC だけで配信中はスマートフォンの音量キーで端末の音量を調整します。

バックグラウンド音量操作をオフにすると、配信時の補助の自動切り替えもオフになります。手動で有効にしたユーザー補助サービスは停止しません。自動切り替えだけをオフにした場合は、バックグラウンド音量操作を引き続き使えます。

**手動操作**　音量キー補助は Android の「ユーザー補助」で、ワイヤレス デバッグはペア設定後に「開発者向けオプション」で切り替えられます。手動操作には下記の権限は不要です。

**スマートフォンで許可する場合（Android 11 以降）**　[WRITE_SECURE_SETTINGS](https://developer.android.com/reference/android/Manifest.permission#WRITE_SECURE_SETTINGS) は、複数のシステム設定を変更できる強い権限です。Link は音量キー補助、ワイヤレス デバッグ、端末全体の ADB 認証期限の設定に使います。信頼できる APK にのみ許可してください。

1. 信頼できる Wi-Fi に接続し、開発者向けオプションとワイヤレス デバッグを有効にします。Link とこの端末をペア設定します。PC とのペア設定は別に行います。
2. Link の「設定 → キャストとシステム権限」でワイヤレス デバッグの「自動管理」「オンを維持」「ADB 認証のタイムアウトを無効にする」のいずれかを選ぶか、キャスト中の音量キー補助を有効にします。権限がない場合は説明を読み、「許可手順へ」を選びます。キャンセルして手動で操作することもできます。
3. 説明を確認して「許可」を押します。確認後に選んだ設定が適用されます。音量キー補助を選んだ場合はバックグラウンド操作も有効になります。キャンセルや確認の失敗で設定は変わりません。権限だけを許可した場合は、必要な項目を別途選んでください。
4. ADB 認証の期限を戻す場合は、取り消す前に設定をオフにしてください。取り消す場合はキャストと音量キーのリモコン操作を終了し、ワイヤレス デバッグをオンにしてから「権限を取り消す → 取り消す」を選びます。必要に応じて Link を開き直し、状態を確認します。設定は保存されます。使用中のサービスは別途確認してください。

**USB 経由で許可する場合**　信頼できる PC に USB デバッグを許可したスマートフォンを一台だけ接続し、[Platform-Tools](https://developer.android.com/tools/releases/platform-tools) のフォルダで PowerShell を開きます。

```powershell
.\adb.exe -d shell pm grant io.github.matrixmatrix.cozyting.link android.permission.WRITE_SECURE_SETTINGS
.\adb.exe -d shell "dumpsys package io.github.matrixmatrix.cozyting.link | grep 'android.permission.WRITE_SECURE_SETTINGS: granted='"
```

`granted=true` を確認し、Link で必要な自動設定を選びます。音量キー補助を一時的に使うときは、通常時の補助をオフにしておきます。ワイヤレス デバッグには初回のペア設定、開発者向けオプションと Wi-Fi 接続が必要です。

**USB 経由で取り消す場合**　キャストとリモコンを終了し、二つの自動設定をオフにして、Android 側でも不要なサービスを停止します。取り消しだけでは動作中のサービスは止まりません。次のコマンドを実行し、上記の確認を繰り返します。

```powershell
.\adb.exe -d shell pm revoke io.github.matrixmatrix.cozyting.link android.permission.WRITE_SECURE_SETTINGS
```

[JasirVoriya/cozyting](https://github.com/JasirVoriya/cozyting) の [v0.9.14](https://github.com/JasirVoriya/cozyting/releases/tag/v0.9.14) と [a0e3357](https://github.com/JasirVoriya/cozyting/tree/a0e3357e9baa71d9eb1594a17f46366be7857fbb) までの修正を基にした非公式フォークです。

[@matrix-matrix](https://github.com/matrix-matrix) が Link 用に Windows の GUI、PC 音声の取り込み、スマホとのミキシング、インストールスクリプトを開発し、保守しています。別途ビルドする `cozyting_core.dll` は、上流の Rust コアに機器別の遅延補正や送信タイミングの変更を加えたものです。上流の著作権表示と [AGPL-3.0-only](LICENSE) を引き継いでいます。
