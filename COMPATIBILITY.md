# 设备兼容性与实测记录

[安装指南](INSTALL.md) · [提交设备实测](https://github.com/matrix-matrix/cozyting-link/issues/new?template=04-device.yml) · [查看社区记录](https://github.com/matrix-matrix/cozyting-link/issues?q=is%3Aissue+label%3Acompatibility)

只有在接收端支持局域网 MiPlay 的情况下才能使用 Link 投音。以下按证据范围分列。相近的型号、不同固件及不同地区版本可能表现不同。

## Link 接收端

| 设备 | 结论 | 已覆盖范围和已知限制 |
| --- | --- | --- |
| 小米智能家庭屏 10 | 已实测 | 两台同时使用，手机直投、仅电脑、双端混音、房间选择、分音量和延迟调节。两台可单独补偿，未使用麦克风测量实际出声时间 |
| 小米智能家庭屏 11 | 待实测 | 暂无本项目实机结论。欢迎提交单台或与 10 混用的结果 |
| 小爱音箱 Play 增强版（L05C） | 当前不支持 | 不支持本项目使用的 MiPlay 接收方式。蓝牙、米家控制和其他协议不在此表内 |

## 发送端与音源

| 类型 | 结论 | 范围 |
| --- | --- | --- |
| Windows x64 | 已实测 | 使用 VB-CABLE 的全局投送、系统音量接管和恢复、双端协同。系统回环可能同时在本机出声 |
| Android ARM64 | 已实测 | 无感模式、全局媒体、锁屏、单应用和直投交接。兼容模式仅支持全局媒体，具体可用性取决于系统 |
| Google Play 版番茄小说、Poweramp | 已实测 | 单应用音源切换和投送。播放器更新或采集策略变化可能影响结果 |
| 其他支持妙播的智能音箱 | 按型号核对 | 请先确认设备能被发现并正常播放，再测多房间。仅凭产品名称无法判断兼容性 |

[Link 版本与测试范围](https://github.com/matrix-matrix/cozyting/blob/cozyting-link/docs/link/build.md) · [上游硬件资料，仅作参考](https://github.com/JasirVoriya/cozyting/blob/main/docs/MIPLAY_SPEAKERS.md)

上游在部分小米音箱上有独立测试记录。小爱音箱 Pro（LX06）等机型存在上游记录的限制，[可查看原始兼容表](https://github.com/JasirVoriya/cozyting/blob/main/docs/COMPATIBILITY.md)。这些记录不计入 Link 的通过列表。

## 如何补充记录

1. 记录设备型号代码、固件、发送端系统与 Link 版本。不要上传设备序列号、账号、地址或配对信息。
2. 依次确认发现、连接、实际出声、分音量控制。测试多房间时再补充房间数量、全组缓冲、单台补偿和运行时长。
3. 分开记录正常、受限、失败和未测项目。提交[兼容性表单](https://github.com/matrix-matrix/cozyting-link/issues/new?template=04-device.yml)。未复核的报告保留在社区记录里，确认后将相关 Issue 和版本补入表格。
