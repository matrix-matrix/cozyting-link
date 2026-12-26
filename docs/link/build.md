# 构建与校验 · v1.0.17

[项目主页](../../README.md) · [本次发布](https://github.com/matrix-matrix/cozyting-link/releases/tag/v1.0.17) · [Android 1.0.17](https://github.com/matrix-matrix/cozyting-link/releases/tag/v1.0.17) · [修改范围](changes.md)

Android 1.0.17（构建 93）与 Windows 1.0.17 同步发布，附件包含两个平台的安装包、源码包、签名更新清单和 SHA-256 校验文件。

## 安装前校验

在下载目录打开 PowerShell，分别执行下列命令，将输出与 [SHA256SUMS.txt](https://github.com/matrix-matrix/cozyting-link/releases/download/v1.0.17/SHA256SUMS.txt) 的同名文件逐字比较。

```powershell
Get-FileHash -Algorithm SHA256 .\CozyTing-Windows-1.0.17-x64-Setup.exe
Get-FileHash -Algorithm SHA256 .\CozyTing-Link-Android-1.0.17-arm64-v8a.apk
```

Windows 程序使用 Inno Setup 打包，无商业代码签名。Android 包名为 `io.github.matrixmatrix.cozyting.link`，内部构建号 91，证书标识为 `CN=CozyTing Link, O=matrix-matrix`。可用 Android SDK Build Tools 中的 `apksigner verify --verbose --print-certs` 核对。此处列的是 **APK 签名证书** 的 SHA-256，和 APK 文件本身的哈希值不同。

```text
6E:CA:AA:90:5E:CD:B7:26:12:AC:C8:35:04:70:A7:D0:10:43:79:D8:7B:A4:BF:95:1F:41:0D:9F:CC:27:08:4A
```

正式发布密钥不随源码提供。自行构建请使用自己的签名。只有同一包名需要匹配更新签名。Link 与原版包名不同，可以共存。参考 [Android 应用签名](https://developer.android.com/studio/publish/app-signing)。

## Windows

在源码根目录运行。依赖 Rust 稳定版、可用的 Windows x64 链接器、.NET 8 SDK 和 Inno Setup 6.7.4。首次构建需要下载依赖。详见 [Windows 构建说明](../../windows/BUILD.md)。

```powershell
.\windows\Build.ps1
dotnet run --project .\windows\Tests\GroupTests.csproj -c Release -- --mix
dotnet run --project .\windows\Tests\GroupTests.csproj -c Release --no-build -- --peer
dotnet run --project .\windows\Tests\GroupTests.csproj -c Release --no-build -- --layout
dotnet run --project .\windows\Tests\GroupTests.csproj -c Release --no-build
```

生成的安装程序在 `.local/setup`。安装程序不内置第三方驱动。可按 [Windows 使用说明](../../windows/使用说明.txt) 在安装时选择从原厂下载。只需系统回环时可以不装驱动。

## Android

使用 JDK 17、Android SDK 36、NDK r28c、Rust 稳定版和 Gradle Wrapper。将 `ANDROID_HOME` 指向 SDK。如使用发布页的 Android 源码包，已附本次构建的 ARM64 核心库，可直接到下面的 Gradle 步骤。Git 源码需要先生成该库。

以下命令适用于 Windows x64 的 PowerShell，在源码根目录执行。

```powershell
rustup target add aarch64-linux-android
$llvm = Join-Path $env:ANDROID_HOME 'ndk\28.2.13676358\toolchains\llvm\prebuilt\windows-x86_64\bin'
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = Join-Path $llvm 'clang.exe'
$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS = '-C link-arg=--target=aarch64-linux-android29 -C link-arg=-Wl,-z,max-page-size=16384'
cargo build --locked --release -p cozyting-core --features jni --target aarch64-linux-android
$abi = 'android/app/src/main/jniLibs/arm64-v8a'
New-Item -ItemType Directory -Force -Path $abi
Copy-Item -LiteralPath 'target/aarch64-linux-android/release/libcozyting_core.so' -Destination $abi
```

生成 APK、运行单元测试与 Lint。项目自带 Gradle Wrapper 的 JAR 文件。

```powershell
Set-Location android
java -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain :app:assembleStandardRelease :app:testStandardDebugUnitTest :app:lintStandardDebug
```

APK 位于 `app/build/outputs/apk/standard/release`。没有配置发布签名时输出未签名包。使用自有 keystore 和 Android SDK 的 `apksigner` 完成签名，不要把密钥、密码、配对资料、诊断日志和本地配置提交到 Git。

## 维护 README 图片

编辑仓库根目录的 `README.md`、`README_EN.md` 或 `README_JA.md` 后，运行以下命令。GitHub 主页优先读取 `.github/` 下的渲染版本，三种语言的截图和两种宽度的动画均从项目网站加载。CNB 使用根目录中的文档，图片指向国内仓库。两处内容由同一份原稿生成。

```bash
python3 scripts/build_readme.py
python3 tests/check_portal.py
```

将修改过的原稿和生成文件一起提交。新增图片时在 `scripts/readme_images.py` 中登记文件，并同步调整测试中的预期布局。先发布图片，确认网址可用，再切换文档引用。动画源文件变更后，先运行 `node scripts/build-demo.cjs`。

Pages 部署完成后和每天北京时间 09:23 的定时任务会匿名检查官网、CNB 图片和状态徽章。手动复查可运行 `python3 scripts/readme_images.py --online`。若只有一处报错，按日志里的地址检查响应类型和文件内容。CNB 跟随正式发布，巡检会检查图片格式和完整性，允许截图版本暂时不同。

## 双渠道发布与回退

GitHub 为正式发布源。CNB 的 `codex/cnb-sync` 分支运行 `.cnb.yml` 和 `scripts/cnb_mirror.py`，每小时第 7、22、37 和 52 分钟检查新发布。也可在 CNB 构建页选择这个分支手动触发。同步逻辑有变动时，先审核再单独更新同步分支。流水线使用 CNB 注入的临时令牌。密钥只用于本地签名。

### 发布前检查

1. 从审核通过的提交创建一个新的版本标签。GitHub 的 `v*` 和 `link-v*` 标签允许创建，禁止移动和删除。先确认提交和版本号再推送。
2. 在 GitHub 创建草稿，一次备齐两个安装包、两份平台源码包、`update.json` 和 `SHA256SUMS.txt`。核对平台签名、清单、附件大小和 SHA-256 后再发布。新发布的附件会锁定，文件修正须另发新版本。不要删除整条 Release。
3. CNB 仅允许仓库负责人和管理员推送或删除标签、创建或删除发布。由具备权限的维护者更新定时任务。同步会先检查历史，再核对新版本的不可变标记、标签与清单，快进镜像主分支并推送原始标签，然后建立草稿。附件齐全后发布，最后匿名下载复核。已发布的版本不会覆盖。
4. 复核两端最新版本、下载和签名后，将安装包、源码包、清单、说明、Git 标签和提交另存独立备份。对已核实的新版本可通过审查追加历史基线，保留原记录。

### 历史巡检和故障处理

- 每轮先比对 GitHub 标签和历史发布记录。历史基线在 `scripts/release_baseline.json`，记录标签对象、发布编号，以及每个附件的编号、字节数和 SHA-256。CNB 从 v1.0.5 起核对，未发布到镜像的更早期版本只查 GitHub。
- 每天北京时间 04:15、更新同步分支、手动触发及写入新版本前，还会匿名下载镜像中的历史附件，逐个对照 GitHub 摘要。日常轮询只检查元数据。新版本发布后的匿名验证仍会运行。
- 出现历史缺失、标签变化或摘要不符时，流水线停止并输出出错项。接口不可用时也会停止本轮写入，下一次定时任务重试。请先核对独立备份和两端的发布记录。不要用修改历史基线、强推或覆盖同名文件来消除告警。
- 请勿并行手动上传同一版本的附件。程序在申请上传地址、传输文件、确认上传前分别重查草稿和重名文件。上传中断后可接续已核实的草稿。如果只有标签而没有对应发布，先查明是草稿创建中断还是正式版本被删除，核实后由管理员处理。无法验证已有附件时先检查草稿。GitHub 的不可变设置只适用于开启后发布的版本，历史附件依靠独立备份和比对。CNB 权限限制不能阻止管理员误操作。
- 本地运行 `python3 tests/check_mirror.py` 可离线检查删除、替换、标签移动和分阶段发布等情形。测试使用模拟数据，不创建真实版本。

客户端保留清单中的 GitHub 地址及原始签名数据，只在传输时根据固定的仓库、标签和文件名选择镜像。两端只通过 HTTPS 下载，校验不通过时终止安装。Windows 验证清单签名、大小、SHA-256 和安装程序版本。Android 验证大小、SHA-256、包名及签名证书。Windows 可用 `GroupTests.exe --verify-channels 1.0.17` 做在线检查。Android 设置环境变量 `LINK_PROBE_VERSION=1.0.17` 后运行 `LinkUpdateRoutesTest` 进行同版下载测试。这两项均不启动安装器。

## 分平台维护更新清单

两端更新时，使用 [Windows 构建说明](../../windows/BUILD.md)中的签名脚本处理各自的安装包。仅更新一个平台时，保留另一平台原有的版本、下载地址和签名。

GitHub Actions 运行 Android 测试时，优先从 [Google Cloud 的 Maven Central 镜像](https://docs.cloud.google.com/docs/buildpacks/java)解析中央仓库依赖和 Robolectric 运行环境。本地构建与客户端更新源不变。

## 版本核对

**配套客户端直链**　手动打开下载面板后，客户端分别验证另一平台的签名记录，再检查文件是否可访问、长度是否一致。Windows 通过 `GroupTests.exe --verify-companion 1.0.17` 验证两条 APK 直链。Android 为 `WindowsDownloadsTest` 设置环境变量 `LINK_WINDOWS_PROBE_VERSION=1.0.17` 可在线验证两条 Windows 直链。以上操作不会运行安装程序。浏览器取得的完整文件仍应单独校验。

**1.0.17 核对要点**　确认 Android 构建 93、Windows 1.0.17 与签名清单一致。分别在手机首页和通知栏测试断网时退出混音，重新联网后手机保持本地。检查 Windows 标题下两个菜单只切换所选端。交接后以每台设备稳定回报的音量为准。

**1.0.16 核对要点**　核对 Android 构建 91 的包签名与两个客户端的签名下载记录。验证两台接收端的暂停、继续、上一首、下一首和独立音量。蓝牙双端暂停后等待数秒，确认不会因缓冲尾音误恢复。检查自动与固定目标、听书保护、两端偏好同步。正式构建不启用可选的 receiver-trace 诊断功能。

**1.0.15 核对要点**　手机直投进入飞行模式超过 15 秒，恢复联网后确认每台写入数和心跳递增、独立音量不变。模拟长时间断网、60 秒回退、部分可用、原混音恢复和手动取消。

**1.0.12 核对要点**　检查 Windows 安装程序版本和签名清单，确认 Android 仍为 1.0.11（构建 81）。在电脑投送和双端投送中，分别核对系统媒体静音键、任务栏静音、Link 总音量喇叭和已授权手机遥控的状态一致性。换入口解除静音，核对设备分音量不变。结束电脑投送后检查原音量和原静音状态。仅手机投送时，Windows 音量键应控制电脑本机。

**1.0.11 核对要点**　检查 Android 构建号 81 和 Windows 1.0.9 的原始更新记录。验证打开按需辅助或在 Link 内成功打开平时辅助时，后台控制随之开启。验证拒绝授权、授权失败、只关按需辅助和关闭后台控制时的偏好变化，并核对用户手动开启的无障碍服务仍保留。实际按键表现受系统和前台应用影响。

**1.0.10 核对要点**　检查 Android 构建号 80、Windows 1.0.9 记录和两端的下载地址。分别从无线调试、音量键辅助的按需开关进入「高级自动化权限」。验证通过后仅改变所选项，取消或验证失败应保留原选择。核对未授权时的手动路径。

**1.0.9 核对要点**　检查两端更新清单各自的版本、安装包名和校验值。Windows 自动检查只显示 Windows 新版，不自动下载安装包。检查自动功能关闭时是否仍可手动检查。配对后，分别验证对方提供版本、没有提供版本、功能缺失三种情况。版本号不同本身不应触发升级建议。

**1.0.8 验证范围**　使用模拟接收端和独立测试配置，不覆盖用户已安装的客户端。音频核心沿用 1.0.6 的同一份二进制。

| 项目 | 覆盖范围 |
|---|---|
| Windows 界面 | 语言切换、简体中文和其他系统语言的选择规则、设备原名、主窗口、配对与设置布局 |
| Windows 虚拟声卡 | 受管名称双向切换、旧版名称、保留自定义名称、卸载还原 |
| 投送 | 两个模拟接收端、静音期间连接和分音量、旧会话指令、恢复播放 |
| Android | 中英文协同界面、亮色和深色主页、遥控静音、音量恢复与异常退出 |

### 以往版本验证记录

**1.0.6 发布前验证**　使用相同的到达时间分别模拟 125、231、427、710、852 和 1057 毫秒的传输停顿。150 和 400 毫秒档测试中，备用数据能及时到达时未发生输入取空。两路同时中断时仍会有缺口。模拟测试未增加启动等待或改变音箱缓冲目标。Android 测试覆盖异常中断、已有静音、用户音量变化、恢复失败、设备环境变化和存疑时选择保持静音。

**1.0.6 真机切换**　Windows x64 和 Android 覆盖安装正式包后保留原配对。两台家庭屏 10 使用 150 毫秒档。手机正在朗读时从「双端投送」切到「仅电脑投送」，Android 记录到 Link 解除媒体静音，媒体音量回到投送前的值，朗读音轨继续在手机扬声器上运行。暂停后恢复双端混音，两台设备的音量保持不变。验证依据为系统音轨、路由和客户端日志，未使用麦克风测量。异常中断用自动化测试模拟。

**1.0.4 发布前验证**　使用 Android 16 手机、Windows x64 电脑与两台家庭屏 10。开发构建实测手机停在首页时被发现，电脑开始配对后手机自动打开输入页，输码配对成功。实测断开后首页显示两键，重新连接恢复四键。新配对默认开启三项协同权限、拒绝错误配对码、保留手动关闭项分别由 Windows 本地连接测试与 Android 状态测试覆盖。正式安装包在保留配对的设备上覆盖安装，核对应用名称、快捷方式和 150 毫秒双端投送。缓冲值不代表实际出声延迟。

**1.0.3 发布前验证**　使用一部 Android 16 手机、一台 Windows x64 电脑与两台小米智能家庭屏 10。最终测试构建 `1.0.2-audio.3` 在三种投送方式下均回报 150 毫秒。手机直投连续读取 70 次状态，两台屏分别写入 3,240 帧。电脑直投发送 2,581 帧。两次均未重连。手机直投在连接准备阶段有旧帧未能入队，传输开始后计数保持不变。最终构建使用静音数据，先前构建另做过短时听书试听。未测量扬声器实际出声延迟。

双端混音的 150 秒静音观察中，两条连接都出现过约 187 毫秒的间隔。20 次短暂等待中，14 次在原定期限内收到数据。仍有 7 次输入缓冲不足，音箱输出队列未丢帧。两个计数的统计时机不同。模拟单条连接停顿 710 毫秒时，另一条连接及时补上 32 帧。两路同时停顿时仍有间断。另用 143 毫秒的发送停顿验证，若音频已经入队且最早播放的设备仍有余量，后续帧的播放时间就保持不变。

**如何读诊断数据**　`appliedMs` 是妙播核心使用的全组缓冲。`mainGap` 和 `copyGap` 记录主、备 TCP 的到达间隔。`udp=1` 表示备用通道双向探测已成功，`udpGap` 是其到达间隔，`repairRx` 是收到的有效备用包数，`repaired` 是实际送进混音队列的备用帧数。备用帧也可能是静音。`arrivalMax` 是进入混音队列的最大间隔。`seqLost` 是接收端采用的序号跳跃数，连续序号也可能因为迟到而触发 `expired`。这些计数不能替代端到端听感。

`under` 包含静音时段，`underActive` 只在最近有声音时增加。发生有声缺口时，Windows 在本地 `input-gaps.log` 记录对应的统计窗口，方便与 `playback.log` 对照。`speakerGap` 反映发往接收端的最大写入间隔。

**1.0.2 双端实测**　在 Windows x64 电脑和 Android 16 手机上覆盖安装，保持原配对。使用两台同型号的家庭屏 10，核对两端房间名、机型、总音量和分音量。通过通知从双端切到仅电脑，再恢复双端，全组缓冲保持 150 毫秒。手机上检查了单行设备名、等高的分音量按钮与延迟框、深色模式和通知返回首页。短暂播放听书音频后暂停，确认电脑收到非静音音频且两台接收端持续回应。未对实际扬声器出声做声学测量。

**0.7.14 Windows 实测**　在单 App 模式下用手机向两台家庭屏直投番茄小说，覆盖安装后配对和设备选择保留。Windows 显示「单APP模式 · 番茄小说 · 手机直投」，恢复双端投送后显示「单APP模式 · 番茄小说 · 混音中」。全组缓冲保留在 250 毫秒。列表另用 2、4、5、12 台模拟设备验证，5 台起出现纵向滚动条，能滚动至最后一台并返回第一台，总音量保持固定。

**0.7.13 双设备实测**　使用两台小米智能家庭屏 10。检查专用网络中两个地址的 TCP、UDP 规则，手机独立直投两台，电脑与手机分别更改所选设备，随后切回双端投送。检查实际传输计数、手机输入、设备回应和各设备音量。实机小幅调节与连续反向操作，低音量合并和边界值另用自动化测试覆盖。250 毫秒档输入目标为 64 毫秒。设备升级和网络中断仍会影响收听。仅手机投送时，用电脑左侧将全组缓冲从 250 改到 260 再恢复 250 毫秒，手机日志确认生效。给其中一台增加 10 毫秒补偿后，两台发送端延迟估算相差 10 毫秒，归零后相同。直投切回双端时保持原协同连接。连接保活、首条混音确认丢失及受限重试另有模拟测试。未测量实际扬声器出声时间。

**0.7.12 Windows 实测**　在已有 VB-CABLE 的 Windows x64 电脑上覆盖安装，验证独立设置、中文托盘名称、原有配对、自动采集、手机直投切回双端混音及家庭屏数据传输。对话框截图来自模拟设备。用隔离安装目录和参数记录程序检查默认任务、取消勾选、升级和卸载流程。另用真实官网下载并校验原厂压缩包和安装工具，未在这台电脑移除并重装共享驱动。

**0.7.11 双端实测**　在 Android 16 与 Windows x64 上覆盖安装，保留配对。点兼容模式下的「全局媒体」，分别验证取消和定位到「采集引擎」。恢复无感模式后，在手机首页选择双端投送。手机协同页显示当前去向，Windows 右侧保留四种去向和三个播放器按键。使用一台家庭屏 10 验证连接与数据传输，缓冲 250 毫秒。未测量实际出声延迟。核对安装包和已安装程序中 10 种尺寸的图标与 Android 浅色预览一致。

**0.7.10 首页实测**　在 Android 16 手机上覆盖安装，确认「电脑协同」和采集范围按钮各宽 532 像素，与顶部延迟按钮同高，均为 104 像素（32 dp）。从全局媒体切至单 App 时恢复保存的音源和快捷栏。通过 Windows 0.7.9 的更新模块检查新清单，确认 Android 升级不改变电脑版本。

**0.7.7 双端实测**　使用 Android 16 手机、Windows 虚拟声卡、一台智能家庭屏 10 和 Google Play 版番茄小说。在手机直投与双端投送之间切换，核对原发送方先释放连接。协同一度断开约 2.1 秒，随后恢复同一次混音。电脑到家庭屏没有重连，用户确认恢复后可以听到朗读。协同中断时，手机音频仍可能暂停。

**延迟怎么读**　测试中把缓冲设为 250 毫秒。播放中从其他档位切换过来时，发送端估算约 260 毫秒。重新连接后，因启动预读，发送端估算约 335 毫秒。手机还需经过采集、网络和电脑混音队列。部分测试出现了手机音频缓冲不足，低于 150 毫秒也曾遇到卡顿和无声。因此 250 毫秒只是本次听书建议的起点，不能据此推算所有音箱的最低出声延迟。

Windows 本地日志中的 `estimate` 从编码后入队算到计划播放时刻，`phoneWait` 是手机音频到达电脑后进入混音前的等待时间，`under` 记录手机输入缓冲不足，`reconnect` 表示电脑到音箱的重连次数。以上数据均不包含扬声器的实际出声时间。本次未使用麦克风。

### 其他功能的既有验证

**Windows 0.7.6 实测**　用单独安装目录和应用标识复用发布版的程序文件及端点处理脚本，验证默认隐藏、重复覆盖安装、取消勾选恢复、重新勾选和卸载还原。测试实例不包含正式版的配对与设置清理步骤。随后在实际 Windows 环境覆盖安装，检查 16ch 已禁用、主播放设备和录音端保持启用。通过「小米妙播」向一台家庭屏 10 投送，检查音频帧、设备计时响应及重连情况。

**Windows 0.7.5 实测**　使用 Windows、虚拟声卡、一台家庭屏 10 和已配对手机。电脑投送时，分别修改系统主音量与应用总控，核对两者双向联动。单独调整设备音量后验证混音静音和取消静音。切到手机直投后，确认电脑本地音量恢复且独立可调。最后恢复双端投送。边界音量和多设备使用模拟接收端验证。

**双端协同既有验证**　使用一部 Android 16 手机、一台 Windows 电脑和一台智能家庭屏 10。保留配对覆盖升级后，从手机通知控制电脑投送、切回本地、加入混音和退出混音，核对通知栏保持展开、两端的音频服务、虚拟声卡和到家庭屏的连接。

手机锁屏且无线调试关闭时，在 Windows 主窗口从仅电脑投送切到仅手机投送，再加入混音。另从各自本地启动双端投送，再交还手机直投。最后切回各自本地，检查按需开启的无线调试及音量键辅助恢复原状，协同连接保留。

**范围**　全新安装默认值、引擎切换和授权边界使用 Android 测试验证。多设备使用模拟接收端，未对多台实体音箱做声学同步测量。其他系统可能限制锁屏启动。兼容模式仍需用户确认每次新的投屏会话。

[Windows 主窗口预览](windows-rooms.png)由布局测试在独立配置目录里生成，使用模拟设备。正式安装包不包含测试配对资料。手机通知预览由 Android 测试直接渲染，示例使用模拟设备名。首次配对请使用可信网络，并在手机输入自己电脑上显示的六位码。

检查手机和电脑音源的独立状态，验证受限、暂停、持续静音、恢复、全组静音。检查按需调试仅在助手启动期间临时启用，手动开启的保持原样。

**蓝牙与遥控回归**　在两端连接后确认手机首页的电脑播放器可发送三种媒体键。关闭电脑的遥控许可或断开连接后，首页应收起卡片。手机协同设置不再重复显示这些按键。检查 Windows 标签分别显示全局、单 App 隔离和蓝牙状态。分别测试首次连接、空闲会话、重新接管和停止投送，核对手动调音与静音优先。仅使用示例设备生成公开截图。

**Windows 蓝牙依赖**　Windows 目标框架为 `net8.0-windows10.0.19041.0`。系统蓝牙接收使用 Microsoft 的 `AudioPlaybackConnection`。构建时从 `Microsoft.Windows.SDK.NET.Ref` 还原 `Microsoft.Windows.SDK.NET.dll` 与 `WinRT.Runtime.dll`，两者都列入安装和卸载校验。测试程序的目录保持为 `windows/Tests/bin/Release/net8.0-windows/win-x64/`，不随目标 SDK 的最低版本变化。
