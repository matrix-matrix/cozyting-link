# 安全报告与隐私

[隐私政策](https://matrix-matrix.github.io/cozyting-link/privacy.html) · [Privacy policy](https://matrix-matrix.github.io/cozyting-link/en/privacy.html) · [プライバシーポリシー](https://matrix-matrix.github.io/cozyting-link/ja/privacy.html)

## 反馈入口

发现未授权播放、权限恢复异常、配对凭据泄露或安装包真实性问题时，请通过 [GitHub 私密漏洞报告](https://github.com/matrix-matrix/cozyting-link/security/advisories/new) 联系 Link 维护者 [@matrix-matrix](https://github.com/matrix-matrix)。请勿在公开 Issue、讨论、提交或截图中披露漏洞细节和个人信息。

请说明受影响的平台、客户端版本、系统版本、复现条件、预期权限与实际影响。使用测试数据，移除配对码、登录链接、IP 地址、设备序列号、用户名、播放记录和完整日志。普通故障请用[公开表单](https://github.com/matrix-matrix/cozyting-link/issues/new/choose)。

## 维护范围

优先核对 Android 和 Windows 各自的[最新正式版](https://github.com/matrix-matrix/cozyting-link/releases/latest)，版本号可能不同。该渠道由 Link 维护者管理，不代表上游项目、小米或第三方驱动厂商。

- 只在可信局域网配对。认准自己电脑上的配对窗口，再把六位码输入手机。只允许可信设备互相遥控。无感模式准备好后，已获授权的电脑可能在手机锁屏时发起投送。全局媒体可能包含其他应用的声音。
- 在共享网络使用之前，请了解[授权范围与撤销](https://github.com/matrix-matrix/cozyting-link/blob/main/docs/link/android.md)。只启用需要的功能。不要公开调试端口或把临时配对码提交到仓库。
- 从 [GitHub Releases](https://github.com/matrix-matrix/cozyting-link/releases) 或[腾讯 CNB 镜像](https://cnb.cool/matrix-matrix-link/cozyting-link/-/releases)获取正式文件。Windows 安装程序没有 Authenticode 签名。应用内更新核验的是版本清单签名和安装文件的完整性。查看[安装包哈希与 Android 签名核对方法](https://github.com/matrix-matrix/cozyting-link/blob/main/docs/link/build.md)。
- 手机和电脑在局域网内建立经过身份验证的连接时，会交换客户端版本及所支持的功能。版本号用于显示，远程静音等操作仍需相应的遥控权限。
- Windows 默认每 24 小时最多自动检查一次本平台更新，发现新版只提醒，不自动下载安装包。可在「设置 → 关于」关闭自动检查，仍可手动检查。Android 保留启动时检查和手动检查。两端优先通过 HTTPS 访问 GitHub，连接失败时可切换到腾讯 CNB。
- 主动打开配套下载窗口后，两端会查询 GitHub 和 CNB 的公开版本清单，验证配套版本记录的签名，再用 HEAD 请求确认地址可用。必要时 Android 还会请求文件的首字节。电脑本地生成的二维码和分享的公开链接不含配对码。请在接收设备上核对来源和文件后再安装。
- 项目介绍网站提供静态文档和本地交互示意，不连接家庭设备，不采集或上传音频。打开中文首页时，浏览器会读取源码仓库公开的 update.json 来刷新两端下载链接。此请求不携带 Cookie 或来源网址，失败时保留静态版本链接。GitHub Pages 和访问的外部站点按各自的隐私政策处理网络请求。
