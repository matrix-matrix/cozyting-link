<div align="center">

# 窝爱听 Link · CozyTing Link

**Windows / Android 小米妙播（MiPlay）多房间投音、双端混音与遥控**

手机读小说，电脑放音乐，两路声音还可以合并。小米音箱/小米家庭屏同时播放来自手机和电脑的声音（支持不同型号混合组网同步播放）。每个房间的音量都能单独调节。

[**进入项目网站**](https://matrix-matrix.github.io/cozyting-link/)　·　[下载安装包](https://github.com/matrix-matrix/cozyting/releases/latest)　·　[兼容性](COMPATIBILITY.md)　·　[提交问题](https://github.com/matrix-matrix/cozyting-link/issues/new/choose)　·　[使用交流](https://github.com/matrix-matrix/cozyting-link/discussions)

</div>

<p align="center">
  <a href="https://matrix-matrix.github.io/cozyting-link/#demo">
    <picture>
      <source media="(max-width: 660px)" srcset="https://raw.githubusercontent.com/matrix-matrix/cozyting-link/main/docs/assets/playback-mobile.svg">
      <img src="docs/assets/playback.svg" width="100%" alt="窝爱听 Link 播放去向动画，展示双端投送、仅电脑、仅手机和各自本地。点击进入互动演示。">
    </picture>
  </a>
</p>
<p align="center">
  <a href="https://matrix-matrix.github.io/cozyting-link/?mode=both#demo">双端投送</a>　·　<a href="https://matrix-matrix.github.io/cozyting-link/?mode=pc#demo">仅电脑</a>　·　<a href="https://matrix-matrix.github.io/cozyting-link/?mode=phone#demo">仅手机</a>　·　<a href="https://matrix-matrix.github.io/cozyting-link/?mode=local#demo">各自本地</a>
</p>

[![网站检查和发布](https://github.com/matrix-matrix/cozyting-link/actions/workflows/portal.yml/badge.svg)](https://github.com/matrix-matrix/cozyting-link/actions/workflows/portal.yml) [![双端自动测试](https://github.com/matrix-matrix/cozyting/actions/workflows/link-ci.yml/badge.svg?branch=cozyting-link)](https://github.com/matrix-matrix/cozyting/actions/workflows/link-ci.yml)

## 先看看能否使用

- **接收端**需要支持局域网 MiPlay。已用两台小米智能家庭屏 10 验证。原版窝爱听有 Xiaomi Sound Pro 单台投送记录，小爱音箱 Pro 存在限制。查阅[妙播设备清单与实测范围](COMPATIBILITY.md)可按型号核对。小爱音箱 Play 增强版不支持本项目的妙播投送。蓝牙配对或米家可见不能证明支持妙播。
- **网络**需要手机、电脑和音箱可以互相访问。访客网络或无线隔离可能阻止发现。无需将家庭网络端口暴露到互联网。
- **多房间**让选中的房间播放同一份立体声节目，不拆分左右声道或环绕声。混合组网需各台设备支持局域网妙播，具体组合与固件请以实测为准。

| 平台 | 获取软件 | 运行条件 |
| --- | --- | --- |
| Windows | [Windows x64 安装指南](INSTALL.md#windows) | Windows 10 2004 或 Windows 11，.NET 8 桌面运行时 x64 |
| Android | [Android ARM64 安装指南](INSTALL.md#android) | 安卓 10 及以上，单 App 隔离建议使用 Android 13 及以上 |

**[下载最新正式版、对应源码和 SHA256SUMS.txt](https://github.com/matrix-matrix/cozyting/releases/latest)**　两个平台独立更新，请按安装包文件名确认平台版本。Windows 安装程序没有商业代码签名。请从上面的发布页下载，并在安装前核对哈希。

## 用哪种方式听

| 选择 | 手机声音 | 电脑声音 |
| --- | --- | --- |
| 双端投送 | 参与混音 | 混合后发往音箱 |
| 仅电脑投送 | 在手机本地播放 | 发往音箱 |
| 仅手机投送 | 手机直投音箱 | 在电脑本地播放 |
| 各自本地 | 在手机本地播放 | 在电脑本地播放 |

Windows 支持全局音频、虚拟声卡、系统回环和系统音量联动。Android 支持全局媒体或单应用投送，适配国内版及 Google Play 版番茄小说。双向遥控开启后，房间选择、分房间音量和当前投送的延迟可以从两端调节。

<table><tr>
<td width="74%"><img src="docs/assets/windows-rooms.png" alt="Windows 端双栏控制示意图"></td>
<td width="26%"><img src="docs/assets/home-day.png" alt="手机投送首页示意图"></td>
</tr></table>

*图为测试环境生成的界面示例。实际可用功能与音箱、系统、应用和网络有关。*

## 使用与反馈

- [从安装到第一次播放](INSTALL.md) · [采集和授权说明](https://github.com/matrix-matrix/cozyting/blob/cozyting-link/docs/link/android.md) · [常见问题](https://github.com/matrix-matrix/cozyting#常见问题)
- [已测设备与限制](COMPATIBILITY.md) · [提交设备实测](https://github.com/matrix-matrix/cozyting-link/issues/new?template=04-device.yml) · [已有问题](https://github.com/matrix-matrix/cozyting-link/issues)
- [故障和建议](https://github.com/matrix-matrix/cozyting-link/issues/new/choose) · [讨论区](https://github.com/matrix-matrix/cozyting-link/discussions) · [私密报告安全问题](https://github.com/matrix-matrix/cozyting-link/security/advisories/new)

## 项目分工

这里维护项目介绍、安装说明、设备兼容记录和用户反馈。[应用源码仓库](https://github.com/matrix-matrix/cozyting) 保留 GitHub Fork 关系，维护 Windows、Android 与 Rust 核心、正式安装包和更新清单。

[参与贡献](CONTRIBUTING.md) · [安全说明](SECURITY.md) · [构建与测试](https://github.com/matrix-matrix/cozyting/blob/cozyting-link/docs/link/build.md) · [版本记录](https://github.com/matrix-matrix/cozyting/blob/cozyting-link/docs/link/changes.md) · [Link CI](https://github.com/matrix-matrix/cozyting/actions/workflows/link-ci.yml)

窝爱听 Link 由 [matrix-matrix](https://github.com/matrix-matrix) 独立维护，基于 [JasirVoriya/cozyting](https://github.com/JasirVoriya/cozyting) v0.9.14 及后续修复（[a0e3357](https://github.com/JasirVoriya/cozyting/tree/a0e3357e9baa71d9eb1594a17f46366be7857fbb)）。感谢原作者和贡献者。项目与小米官方无隶属关系。2026-12-23 建立此门户，沿用 [AGPL-3.0-only](LICENSE)。界面图、应用图标及投送示意图来自 Link 源码仓库，相关标识归各自权利人所有。

English · CozyTing Link is an unofficial Windows and Android MiPlay sender. Cast to compatible Xiaomi speakers and displays, mix phone and PC audio and adjust each room separately. [English guide](https://github.com/matrix-matrix/cozyting/blob/cozyting-link/README_EN.md) · [日本語ガイド](https://github.com/matrix-matrix/cozyting/blob/cozyting-link/README_JA.md)
