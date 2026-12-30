# CozyTing Windows 1.1.3

本地构建基于 JasirVoriya/cozyting 的 a0e3357。Windows 客户端和安装脚本位于 windows 目录。单台设备的延迟补偿需要本地配套的 Rust C ABI 扩展和对应的动态库。主程序与安装程序共用 windows/Cozy.ico，由 Android Link 浅蓝色自适应图标渲染为多种尺寸后打包。上游代码和本地修改沿用 AGPL-3.0-only。NAudio 的许可见 NAudio-LICENSE.txt。

## Windows 代码签名与构建核验

[Code signing policy](https://matrix-matrix.github.io/cozyting-link/en/signing.html) · [简体中文](https://matrix-matrix.github.io/cozyting-link/signing.html) · [日本語](https://matrix-matrix.github.io/cozyting-link/ja/signing.html) · [依赖与许可](COMPONENTS.md)

Windows 客户端、手机协同和安装脚本由 Link 开发。客户端经 C ABI 加载单独编译的上游衍生库 `cozyting_core.dll`。拟申请的范围只有 `CozyTing.exe`、`CozyTing.dll` 和最外层安装程序。Rust 库、语言资源、脚本、第三方依赖和外部驱动不在拟签名范围内。当前没有接入证书服务。

[Windows installer](https://github.com/matrix-matrix/cozyting-link/actions/workflows/windows-installer.yml) 在涉及 Windows、核心和构建材料的拉取请求和主分支推送时运行，也支持版本标签和手动运行。它只申请读取仓库的权限，不使用发布密钥或生成 Release。正式下载仍以 [Releases](https://github.com/matrix-matrix/cozyting-link/releases) 为准。

1. 先看运行记录中的分支、提交和编译器。工作流从当前提交重建原生库，以锁定模式还原依赖，核对中文语言文件的 SHA-256 并编译安装程序。
2. 在一次性托管环境中检查产品名称、版本及未签名状态。禁用驱动与声卡配置选项，静默安装到临时目录。逐个核对安装文件的 SHA-256，卸载后检查文件和卸载注册项。
3. 从通过的运行记录下载 `windows-x64-unsigned-<commit>`，保留期为 14 天。解压后检查 `build-info.json` 的提交号、`installTest`、文件列表和 `SHA256SUMS.txt`。拉取请求使用测试合并提交，正式候选包以受保护主分支或复核过的标签为准。同版本候选包和已发布文件可能不同。
4. 在干净的本地 Git 工作树运行下方编译命令后，执行 `pwsh -File windows/tools/Check-Installer.ps1` 做静态检查。安装测试只在 GitHub 托管的 Windows 环境运行。更新依赖后，在完成 Cargo 构建和 NuGet 还原的环境运行 `python windows/tools/components.py --refresh`，逐项复核许可证后再提交清单。普通构建遇到清单变化会停止。

## 编译

Windows 源码包内含可直接编译的 Cozy.ico。若在完整仓库中修改了手机图标，请先按照 docs/link/build.md 运行 Android 的 :app:testStandardDebugUnitTest，再回到仓库根目录执行 .\windows\Pack-LinkIcon.ps1。脚本将 DesktopLinkAppearanceTest 导出的 10 种尺寸的 PNG 封装到同一个图标文件。普通 Windows 构建无需 Android 环境。

在干净的 Windows x64 环境安装 Rust 稳定版及配套的本机链接器、.NET 8 SDK、Python 3.11 以上和 Inno Setup 6。本地使用 6.7.4，GitHub 使用 Windows Server 2022 托管镜像内置的 Inno Setup 6。MSVC 工具链需要 Visual Studio 的 C++ 桌面开发工具和 Windows SDK。GNU 工具链需可用的 MinGW 链接器和 dlltool。将 cargo、dotnet、ISCC.exe 加入 PATH，或传入 -Dotnet 与 -Iscc 的完整路径。在源码根目录运行以下 PowerShell 命令。

    .\windows\Build.ps1

首次构建从 Cargo、NuGet 以及 Inno Setup 的版本固定资源获取依赖。构建脚本会校验中文语言包的 SHA-256，执行 Rust 测试，生成 .local\published 目录和 .local\setup 下的安装包。请勿将其他文件放进发布目录。驱动需通过 VB-Audio 独立安装，使用说明包含下载入口。

## 验证

先编译核心，再在源码根目录运行以下本机测试。两台模拟接收端使用回环地址，不会把测试音或 100% 音量指令发给真实音箱。布局测试使用独立的临时配置。

    dotnet restore .\windows\Tests\GroupTests.csproj --locked-mode
    dotnet run --project .\windows\Tests\GroupTests.csproj -c Release --no-restore
    dotnet run --project .\windows\Tests\GroupTests.csproj -c Release --no-build -- --layout
    dotnet run --project .\windows\Tests\GroupTests.csproj -c Release --no-build -- --peer
    dotnet run --project .\windows\Tests\GroupTests.csproj -c Release --no-build -- --mix
    dotnet run --project .\windows\Tests\GroupTests.csproj -c Release --no-build -- --cable

安装向导检测驱动卸载项及播放设备，只有缺少 VB-CABLE 且用户选择安装时才请求下载。程序按 SHA-256 核对官方 Pack46 压缩包和 x64 安装器，通过后由用户操作原厂界面。若原厂更换版本，需先独立复核完整包和 x64 安装器再更新 DriverSetup.cs。可运行 dotnet run --project .\windows\Tests\GroupTests.csproj -c Release -- --vendor-check 执行下载和双重校验，不会运行安装器。覆盖更新保留配置，普通安装默认选中 rename 和 hide16。应用单独记录本次安装的播放设备、实际改名和隐藏的端点。

--cable 用模拟播放端点验证原先已禁用、重复安装、恢复失败、设备标识变化及同名设备等情况，不修改系统音频配置。安装任务 hide16 默认勾选。安装程序使用 Windows 音频策略接口单独更改 CABLE In 16ch 的可见状态，并在修改前记录端点标识。恢复时要求设备标识、驱动、名称和播放方向都与目标匹配。

双接收端测试通过模拟系统音量设备验证接管、系统静音、阈值保护、各设备独立调节及停投还原。模拟测试不会调整真实系统音量。协同测试使用独立的临时目录。--peer 覆盖配对码、连接校验、双向状态、立体声数据、重启重连和解除配对。--layout 检查在主窗口并排显示音箱与手机协同，以及窄屏换行和矮屏滚动。--mix 检查四种播放去向的切换、退出混音后的电脑投送、断线重入、接管提示、手机固定缓冲和短包恢复、音源增益、限幅、自动压低、逐路延迟及手机发现回应。配套 Android 1.1.3。将解锁后的手机停在 Link 首页或「电脑协同」，再从电脑搜索手机。实际配对需要用户确认防火墙授权并在手机输入电脑显示的六位码。控制连接和可选的音频备用连接共用 TCP 49761。备用连接使用当前主会话签发的临时凭据，只接收音频和保活消息。局域网搜索向 UDP 49762 发送请求。

1.1.3 的 `--mix` 检查手机输入的动态升降档、有效期、备用音频和统计窗口。用 `--layout` 检查设备分配菜单的点击与释放顺序。[实机检查方法](../docs/link/build.md#验证-wi-fi-自适应缓冲)

独立设备分配和部分混音也需要分别验证。使用 `GroupTests.exe --split` 验证每个接收端的音源，使用单独的测试目录运行 `GroupTests.exe --tray` 核对启动后保持托盘、保留分配且不投送。`--layout` 覆盖遥控键、横竖屏与卡片宽度。

1.0.17 增加标题标签菜单的播放去向组合测试，并验证交接后稳定回报的音量不会被强行调高。双接收端测试覆盖按键方向、无效事件和重复消息、音量回读、暂停状态保持、切歌目标选择及听书保护。布局测试检查「音箱切歌」与听书开关是否在播放去向卡片内完整显示。发布时使用默认核心功能，不启用 receiver-trace。

1.0.15 的静音联动核对范围包括仅电脑和双端投送。Windows 默认输出与投送绑定且系统音量联动正常时，分别从系统媒体静音键、任务栏、电脑总音量喇叭和获准遥控的手机静音，再换一个入口解除。检查各设备的分音量不变，停止电脑投送后恢复原音量及原静音状态。另检查仅手机投送时电脑按键只控制本机。模拟端点测试与真实设备听音的结论应分开记录。

单台真实设备还可用 --check --silence --timing --to 加已发现的音箱地址，在静音会话内测试补偿 +60 毫秒和恢复 0 毫秒，核对两次 RTSP 应答。

以普通用户安装，确认已安装的应用、开始菜单和桌面快捷方式。退出托盘进程后，可从安装目录执行下列有界测试。仅命令行测试写入 %LOCALAPPDATA%\CozyTing.Windows\check.log。使用 --trace 会额外写入本机网络诊断日志。

    .\CozyTing.exe --check --list
    .\CozyTing.exe --check --loop --cable
    .\CozyTing.exe --check --route --cable --to <发现的家庭屏局域网IPv4地址>

最后一条会真实切换默认媒体输出并通过局域网播放两组提示音。先停止其他投送。结束时核对音频帧数、计时请求、心跳与重连次数，并检查默认输出已恢复。独立复测时，由另一进程播放到系统默认设备，验证 Win + Ctrl + V 切换虚拟声卡后自动投送、切回后自动停止。通过已安装的应用卸载，确认应用文件、注册项、快捷方式与用户配置的清理。共享驱动需用户确认后在原厂维护工具中单独移除。

## Windows 更新与协同版本识别

运行下列第一条命令执行本地测试。第二条读取正式版更新清单并从公开 GitHub 下载包进行校验，不会运行安装器。加上本地清单路径和安装包路径可改为离线验证。

    dotnet run --project .\windows\Tests\GroupTests.csproj -c Release -- --update
    dotnet run --project .\windows\Tests\GroupTests.csproj -c Release -- --verify-release

稳定版清单的顶层 `windows` 对象独立于 Android 的 `channels.stable`。Windows 默认每 24 小时最多自动检查一次，也可在「设置 → 关于」关闭或随时手动检查。检查时请求 GitHub 最新发行版的 `update.json`，网络不可用时优先尝试腾讯 CNB 正式版清单，再尝试 GitHub `main` 分支。下载中断时会改用另一条渠道，从头下载同一安装包。只发布 Android 时，原样保留上次的 Windows 记录及其下载链接。仅发布 Windows 时，同样保留 Android 原有标签、版本和下载链接。

新 Windows 安装包编译完成后，先用 PowerShell 7.5 及以上执行签名脚本。发布专用的 P-256 密钥由签名用户在本机用 Windows DPAPI 保护。签名覆盖目标仓库、标签、平台、版本、文件名、下载地址、字节数、哈希和更新说明。客户端只内置公钥，校验采用 ECDSA/SHA-256。此签名用于应用内更新清单，安装包没有商业 Authenticode 证书。发布密钥不随源码分发。

    .\windows\New-WindowsUpdate.ps1 -Installer .\.local\setup\CozyTing-Windows-1.1.3-x64-Setup.exe -Manifest .\update.json -SigningKey $keyPath -Notes '改进 Wi-Fi 双端混音交接与唤醒后的音箱发现'

从 Android 1.0.8 起，先用 apksigner 确认正式 APK 签名，再写入 channels.stable 的版本、名称、字节数、地址和哈希。对上述脚本增加 `-AndroidApk <正式 APK 路径>`，用同一清单密钥签发独立的 ARM64 下载记录。仅发布 Android 时省略 `-Installer` 和 `-Notes`，保留原有 Windows 记录。仅发布 Windows 时保留 Android 的 `link_signature`。签名绑定独立用途、仓库、标签、版本、文件名、规范地址、长度和 SHA-256。Windows 只使用通过验证的记录在本机生成二维码。安装包的 Android 签名仍由原发布证书完成。

发布时将相同的清单放到仓库根目录和 Release 附件，重新生成 SHA256SUMS.txt。发布新 Windows 二进制时必须使用更高的三段版本号。其他 Fork 需改为自己的仓库标识、公钥和签名密钥。

## 配对版本及功能提示

手机在原有 TLS 连接的配对或重连消息中发送 `appVersion` 和 `features`，电脑在认证完成的应答中回传同名字段。应用版本与协议字段 `version`、`audio` 分开。新增字段不参与配对校验、权限决策或音频格式选择。版本号只作展示。

已知功能标识是 `castMute`（投送总静音）、`repairAudio`（备用音频补帧）、`syncTargets`（投送设备同步）。仅在对端明确缺少功能时提示。对于不提供这两项元数据的早期客户端，可在对端实际投送且允许遥控时，根据完整状态是否提供静音字段识别旧版。未开始投送、关闭授权或无法判断时保持安静。每次重连重新判断。

## 设备与传输诊断

--mix 覆盖两端选择设备的顺序、未知地址拒绝、私有网络规则覆盖、短包恢复和固定缓冲。--peer 用配对测试连接模拟超过原读取期限的交接。--layout 检查音量加减键和边界、手机音源名称及去向、长名称截断、卡片间距和 2、4、5、12 台设备时的滚动范围。日志只输出计数与时间。captureMax 为手机上行采集最大间隔，txSkip 为手机发送队列跳过的包数，arrivalMax 和 mixMax 为最近统计窗口内最大收包与混音间隔，单位为毫秒。under 统计输入队列耗尽或不足一个可恢复块的次数，包括静音期间。连续调节音量时，uiWaitMax 和 applyMax 分别表示该轮指令在电脑界面队列中的最长等待时间和最长处理时间，单位为毫秒。日志无法测量音箱实际出声时间。
