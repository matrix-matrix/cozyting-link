# 设备兼容性与实测记录

[安装指南](INSTALL.md) · [提交设备实测](https://github.com/matrix-matrix/cozyting-link/issues/new?template=04-device.yml) · [查看社区记录](https://github.com/matrix-matrix/cozyting-link/issues?q=is%3Aissue+label%3Acompatibility)

只有在接收端支持局域网 MiPlay 的情况下才能使用 Link 投音。以下按证据范围分列。不同型号可以一起勾选，同步播放同一份音频。Link 的多设备实测使用两台家庭屏 10，跨型号的实际同步效果还需按机型和固件验证。
## 蓝牙双端的实测范围

1.0.15 已实测魅族 22 播放 Spotify，经 Windows 蓝牙音频接收与电脑声音混合，再由电脑向两台小米智能家庭屏 10 投送。切换时可能短暂停播，旧会话失效时可能重连。不同曲目、系统和蓝牙适配器的结果可能不同。Android 13 及以上支持核对指定蓝牙输出。

蓝牙只连接手机和电脑。下表说的接收能力仍是音箱的 MiPlay 能力，单纯支持蓝牙的设备仍不能加入。详见[使用方法](README.md#蓝牙双端投送)。


## Link 接收端

| 设备 | 型号 | 结论 | 测试范围和已知限制 |
| --- | --- | --- | --- |
| 小米智能家庭屏 10 | `X10A` | Link 已实测 | 两台同时使用，已验证手机直投、仅电脑、双端混音、设备选择、分音量和延迟调节。可单独补偿，未使用麦克风测量实际出声时间 |
| 小米智能家庭屏 11 | 待核对 | 待实测 | 欢迎提交单台或与家庭屏 10 混用的结果 |
| 小爱音箱 Play 增强版 | `L05C` | 当前不支持 | 缺少 Link 使用的局域网妙播接收能力。蓝牙、米家控制和其他协议不在此表内 |

## 原版窝爱听的测试记录

以下结果来自 [JasirVoriya/cozyting 设备兼容矩阵](https://github.com/JasirVoriya/cozyting/blob/main/docs/COMPATIBILITY.md)。原版的单台测试无法确认 Link 的双端混音或多设备同步效果。

| 设备 | 型号 | 原版测试结果 | 使用限制 |
| --- | --- | --- | --- |
| Xiaomi Sound Pro | `L17A` | 单台投送通过 | 原版 0.9.4 确认设备可发现、能建立投送并停止。多台实际听感待测 |
| 小爱音箱 Pro | `LX06` | 部分可用 | 可发现，单台投送受限。播放中途加入音箱组可能失败，详见[原版问题记录](https://github.com/JasirVoriya/cozyting/blob/main/docs/LX06_V8_POSTMORTEM.md) |
| 部分支持局域网妙播的小米电视 | 按实际机型核对 | 可发现 | 选择和显示设备已有记录，实际播放、声道及音画同步仍待验证 |

## 其他支持妙播的机型

[原版窝爱听的妙播硬件清单](https://github.com/JasirVoriya/cozyting/blob/main/docs/MIPLAY_SPEAKERS.md)共列出 15 款明确支持妙播的机型。上表已单列家庭屏 10、Sound Pro 和小爱音箱 Pro。以下 12 款尚无 Link 真机结论，请先用单台设备低音量试播，再尝试双端混音，并用多个音箱或家庭屏同步播放。

| 系列 | 设备 | 型号 |
| --- | --- | --- |
| 家庭屏与触屏音箱 | 小米智能家庭屏 6 | `X6A` |
| 家庭屏与触屏音箱 | 小米智能家庭屏 Pro 8 | `X8F` |
| 家庭屏与触屏音箱 | 小米小爱触屏音箱 Pro 8 | `X08A` |
| 家庭屏与触屏音箱 | Redmi 小爱触屏音箱 8 | `X08C` |
| 家庭屏与触屏音箱 | Redmi 小爱触屏音箱 Pro 8 | `X08E` |
| 小爱音箱与智能音箱 | 小爱音箱 | `L06A` |
| 小爱音箱与智能音箱 | 小米 AI 音箱（第二代） | `L15A` |
| 小爱音箱与智能音箱 | Xiaomi 智能音箱 | `OH2` |
| 小爱音箱与智能音箱 | Xiaomi 智能音箱 Pro | `OH2P` |
| Xiaomi Sound 系列 | Xiaomi Sound | `L16A` |
| Xiaomi Sound 系列 | Xiaomi Sound（2023） | `16B` |
| Xiaomi Sound 系列 | Xiaomi Sound Move | `M03A` |

### 容易混淆的型号

| 妙播状态 | 设备与型号 |
| --- | --- |
| 原版推定支持，待确认 | Xiaomi Sound 2 Max（`OH1M`）、Sound 2 Pro（`OH1P`） |
| 原版资料未确认 | 小爱音箱 Art（`L09A`）、Art 电池版（`L09B`）、万能遥控版（`LX5A`）、小米智能家庭屏 Mini（`X4B`、`ASX4B`） |

## 不支持妙播的机型

根据[原版硬件资料](https://github.com/JasirVoriya/cozyting/blob/main/docs/MIPLAY_SPEAKERS.md)，以下 7 款缺少局域网妙播接收能力。支持蓝牙或米家控制的设备也可能出现在这里。

| 设备 | 型号 |
| --- | --- |
| 小爱音箱 Play | `L05B` |
| 小爱音箱 Play 增强版 | `L05C` |
| 小爱音箱 Play（2019） | `LX05` |
| Redmi 小爱音箱 Play | `L07A`、`L7A` |
| 小米 AI 音箱（第一代） | `S12`、`S12A` |
| 小爱音箱 mini | `LX01` |
| 小爱触屏音箱（约 4 英寸） | `LX04`、`L04M` |

纯蓝牙设备不适用。相近名称的型号请分别核对，尤其注意型号中的数字和字母。

## 发送端与音源

| 类型 | 结论 | 范围 |
| --- | --- | --- |
| Windows x64 | 已实测 | 使用 VB-CABLE 的全局投送、系统音量接管和恢复、双端协同。系统回环可能同时在本机出声 |
| Android ARM64 | 已实测 | 无感模式、全局媒体、锁屏、单应用和直投交接。兼容模式仅支持全局媒体，具体可用性取决于系统 |
| Google Play 版番茄小说、Poweramp | 已实测 | 单应用音源切换和投送。播放器更新或采集策略变化可能影响结果 |

[查看 Link 版本与测试范围](https://github.com/matrix-matrix/cozyting-link/blob/main/docs/link/build.md)

## 如何补充记录

1. 记录设备型号代码、固件、发送端系统与 Link 版本。不要上传设备序列号、账号、地址或配对信息。
2. 依次确认发现、连接、实际出声、分音量控制。测试多设备时再补充设备数量、全组缓冲、单台补偿和运行时长。
3. 分开记录正常、受限、失败和未测项目。提交[兼容性表单](https://github.com/matrix-matrix/cozyting-link/issues/new?template=04-device.yml)。未复核的报告保留在社区记录里，确认后将相关 Issue 和版本补入表格。
