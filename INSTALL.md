# 从安装到第一次播放

**旧版升级**　Windows 和 Android 均可覆盖安装。0.7.15 起由此主仓库提供后续更新。旧设备也可以从[原发布渠道](https://github.com/matrix-matrix/cozyting/releases/tag/v0.7.15)升级到过渡版。原有的配对、音量和音箱选择无需手动清除。仍在用 Android 0.7.7 或更早版本的用户，请从本页的正式版下载入口手动覆盖升级一次。

[项目首页](README.md) · [下载正式安装包](https://github.com/matrix-matrix/cozyting-link/releases/latest) · [兼容性](COMPATIBILITY.md) · [报告问题](https://github.com/matrix-matrix/cozyting-link/issues/new/choose)

先确认音箱支持小米妙播，将要使用的设备接入能互访的家庭网络。从较低音量开始。只用手机或电脑时，不需要安装另一端。

## Windows

1. 在 Windows 10 2004 或更新的 x64 系统安装 [Microsoft .NET 8 Desktop Runtime](https://dotnet.microsoft.com/download/dotnet/8.0)。下载名称以 `CozyTing-Windows-` 开头、以 `-x64-Setup.exe` 结尾的安装程序。
2. 安装程序没有商业代码签名。可在 PowerShell 中运行 `Get-FileHash -Algorithm SHA256 .\文件名.exe` 并与同一 Release 的 `SHA256SUMS.txt` 核对。如不一致，请勿运行。
3. 想让电脑本身保持安静时，可以选择安装原厂 VB-CABLE。按原厂向导完成安装，按提示重启。默认将标准播放端点改名为「小米妙播」，并隐藏额外的 CABLE In 16ch。其他软件使用 16 声道时请取消勾选。也可以选择系统回环，声音可能同时从电脑播放。
4. 打开窝爱听，刷新并勾选音箱，选择电脑投送。家庭屏需要回连电脑，新地址缺少规则时请核对地址和专用网络提示。不要为此关闭防火墙。
5. 用「测试音」确认听得到再播放媒体。更新入口在「设置 → 关于 → 检查更新」。[安装、驱动归属及卸载说明](https://github.com/matrix-matrix/cozyting-link/blob/main/windows/使用说明.txt)

## Android

1. 在 Android 10 及以上的 64 位 ARM 手机安装名称以 `CozyTing-Link-Android-` 开头、以 `-arm64-v8a.apk` 结尾的文件。第一次安装请核对[发布证书与哈希](https://github.com/matrix-matrix/cozyting-link/blob/main/docs/link/build.md)。
2. 要快速试用，可选「兼容模式」并按系统提示确认投送。此模式仅支持全局媒体，其他应用允许共享的声音也可能被投出。
3. 要使用无感模式，请在受信任的网络按 App 指引完成无线调试配对。只投一个应用时，在支持的系统中选择「单 App 隔离」，再选择番茄小说等音源。[单 App 模式的电脑遥控界面](docs/assets/windows-source.png)
4. 在首页刷新、选中音箱后播放。只有需要后台控制或自动化时再考虑通知使用权、音量键辅助或写入系统设置授权。[手动及自动路径、权限范围和撤销方法](https://github.com/matrix-matrix/cozyting-link/blob/main/docs/link/android.md)

## 手机与电脑一起听

1. 手机打开「电脑协同」。电脑在「手机协同」搜索手机、开始配对，只允许自己的手机在专用网络回连。
2. 在手机核对电脑指纹并输入临时配对码。不要把配对码发给别人。允许双方遥控，在电脑上勾选「允许接收手机声音」。
3. 手机选「全局媒体」，在任一端的首页选房间，切到「双端投送」。手机和电脑各自播放媒体，电脑把混合后的节目送到选中的音箱。手机上其他允许共享的媒体声音也会投出。只想分享一个应用时可改用单 App 模式。[全局媒体混音示例](docs/assets/mix-global.png)
4. 听书可从 250 毫秒开始。出现卡顿先试 400 毫秒。只有某个房间先响时，给该房间增加 10 毫秒补偿后再听。缓冲数值不等于实际出声延迟。
5. 选「各自本地」停止投送并保留连接。如要停止对方遥控，请在协同设置中撤销授权或解除配对。

## 常见问题

- **搜不到设备**　先看[已测设备](COMPATIBILITY.md)。确认没有访客网络隔离、固件升级或其他设备占用。电脑能发现却连不上时，检查专用网络回连规则。
- **只有一个房间有声**　确认房间仍选中、对应分音量非零。先测试单台再加入第二台。
- **其他 App 也被投送**　检查是否仍在全局媒体模式。部分播放器会限制音频采集。
- **手机按键为什么调本地音量**　仅电脑投送时，手机侧键调本地音量。要调音箱请使用手机页面上的滑块。

[更详细的故障排查](https://github.com/matrix-matrix/cozyting-link#常见问题) · [向 Link 提交反馈](https://github.com/matrix-matrix/cozyting-link/issues/new/choose)
