# 从安装到第一次播放

**旧版升级**　Windows 和 Android 均可覆盖安装。0.7.15 起由此主仓库提供后续更新。旧设备也可以从[原发布渠道](https://github.com/matrix-matrix/cozyting/releases/tag/v0.7.15)升级到过渡版。原有的配对、音量和音箱选择无需手动清除。仍在用 Android 0.7.7 或更早版本的用户，请从本页的正式版下载入口手动覆盖升级一次。

[项目首页](README.md) · [国内下载（腾讯 CNB，免登录）](https://cnb.cool/matrix-matrix-link/cozyting-link/-/releases/tag/v1.0.6) · [下载正式安装包](https://github.com/matrix-matrix/cozyting-link/releases/latest) · [兼容性](COMPATIBILITY.md) · [报告问题](https://github.com/matrix-matrix/cozyting-link/issues/new/choose)

**更新渠道**　1.0.6 起，电脑和手机优先访问 GitHub。获取清单失败时尝试腾讯 CNB。安装包下载遇到网络错误时，从另一个渠道重新下载同一份文件，校验失败就停止安装。镜像每 15 分钟检查一次正式发布，附件上传和复核还需要时间。两端各自比较版本，单端更新不会让另一端重复提示。

如果 1.0.5 或更早版本无法访问 GitHub，请先在上面的国内下载页手动安装新版。Windows 选择 x64 安装程序，Android 选择 ARM64 APK。同一发布签名的 Link 可直接覆盖安装，升级前先停止投送。

先确认音箱支持小米妙播，将要使用的设备接入能互访的家庭网络。从较低音量开始。只用手机或电脑时，不需要安装另一端。

## 从应用内升级

1. Windows 打开「设置 → 关于 → 检查更新」，核对版本 1.0.6 后选择「下载并安装」。两端分开判断版本，可分别更新。
2. Android 打开「设置 → 关于窝爱听·Link → 检查更新」。确认找到 1.0.6，下载完成后，在系统安装界面确认更新。如果系统要求允许该来源安装应用，请先核对来源为窝爱听·Link，升级后可在系统设置中撤销。
3. 覆盖安装会短暂中断这一端的投送。无需卸载、清除配对或重装虚拟声卡。两端重新连接后，按「房间·设备名」核对所选音箱和分音量，再选择「双端投送」。点手机通知主体或控制中心的「窝爱听·Link」磁贴可直接返回首页。

## Windows

1. 在 Windows 10 2004 或更新的 x64 系统安装 [Microsoft .NET 8 Desktop Runtime](https://dotnet.microsoft.com/download/dotnet/8.0)。下载名称以 `CozyTing-Windows-` 开头、以 `-x64-Setup.exe` 结尾的安装程序。
2. 安装程序没有商业代码签名。可在 PowerShell 中运行 `Get-FileHash -Algorithm SHA256 .\文件名.exe` 并与同一 Release 的 `SHA256SUMS.txt` 核对。如不一致，请勿运行。
3. 想让电脑本身保持安静时，可以选择安装原厂 VB-CABLE。按原厂向导完成安装，按提示重启。默认将标准播放端点改名为「小米妙播」，并隐藏额外的 CABLE In 16ch。其他软件使用 16 声道时请取消勾选。也可以选择系统回环，声音可能同时从电脑播放。
4. 先在 Windows 任务栏打开系统声音输出设备列表，选择「小米妙播」。再打开窝爱听·Link，在「输出设备」勾选需要投送的音箱，开始投送。首次使用某台设备时，请核对音箱回连的地址和专用网络提示。
5. 用「测试音」确认听得到再播放媒体。更新入口在「设置 → 关于 → 检查更新」。[安装、驱动归属及卸载说明](https://github.com/matrix-matrix/cozyting-link/blob/main/windows/使用说明.txt)

## Android

1. 在 Android 10 及以上的 64 位 ARM 手机安装名称以 `CozyTing-Link-Android-` 开头、以 `-arm64-v8a.apk` 结尾的文件。第一次安装请核对[发布证书与哈希](https://github.com/matrix-matrix/cozyting-link/blob/main/docs/link/build.md)。
2. **全局模式**　选择「全局媒体」，手机上所有可共享的媒体声音都会投送到指定音箱。
3. **单 App 模式**　在支持的 Android 13 及以上设备上按引导完成无线调试配对，选择「单 App 隔离」。仅指定 App 的声音投送到音箱，其他声音仍在手机本地播放。[单 App 模式示例](docs/assets/windows-source.png)
4. 在首页刷新、选中音箱后播放。只有需要后台控制或自动化时再考虑通知使用权、音量键辅助或写入系统设置授权。[手动及自动路径、权限范围和撤销方法](https://github.com/matrix-matrix/cozyting-link/blob/main/docs/link/android.md)

## 手机与电脑一起听

1. 保持手机解锁并打开窝爱听·Link 首页。在 Windows 的「手机协同」点「搜索手机」，选中自己的手机并点「开始配对」。按提示只允许自己的手机在专用网络连接。
2. 在手机输入电脑显示的 6 位配对码并确认。未自动打开时，点手机首页「电脑协同」。只与自己信任的设备配对。配对后将开启双向遥控和电脑接收手机声音，无感模式就绪时电脑可在手机锁屏时启动投送。可随时关闭各项权限。[配对与故障排查](docs/link/pairing.md)
3. 手机选「全局媒体」，在任一端的首页选设备，切到「双端投送」。手机和电脑各自播放媒体，电脑把混合后的节目送到选中的音箱。手机上其他允许共享的媒体声音也会投出。只想分享一个应用时可改用单 App 模式。[全局媒体混音示例](docs/assets/mix-global.png)
4. 听书可从 250 毫秒开始。出现卡顿先试 400 毫秒。只有某台设备先响时，给该设备增加 10 毫秒补偿后再听。缓冲数值不等于实际出声延迟。
5. 选「各自本地」停止投送并保留连接。如要停止对方遥控，请在协同设置中撤销授权或解除配对。

## 常见问题

- **搜不到设备**　先看[已测设备](COMPATIBILITY.md)。确认没有访客网络隔离、固件升级或其他设备占用。电脑能发现却连不上时，检查专用网络回连规则。
- **只有一台设备有声**　确认设备仍处于选中状态、对应分音量非零。先测试单台再加入第二台。
- **其他 App 也被投送**　检查是否仍在全局媒体模式。部分播放器会限制音频采集。
- **手机按键为什么调本地音量**　仅电脑投送时，手机侧键调本地音量。要调音箱请使用手机页面上的滑块。

[更详细的故障排查](https://github.com/matrix-matrix/cozyting-link#常见问题) · [向 Link 提交反馈](https://github.com/matrix-matrix/cozyting-link/issues/new/choose)
