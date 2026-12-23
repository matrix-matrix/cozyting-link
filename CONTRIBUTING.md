# 参与窝爱听 Link 开发

这里是 [matrix-matrix/cozyting-link](https://github.com/matrix-matrix/cozyting-link) 的主分支 **main**。基于 [JasirVoriya/cozyting](https://github.com/JasirVoriya/cozyting) 的 [a0e3357](https://github.com/JasirVoriya/cozyting/tree/a0e3357e9baa71d9eb1594a17f46366be7857fbb)。感谢上游贡献者。Link 的用户支持和代码评审由本项目自行管理。

## 先找到对应入口

- [故障报告和功能建议](https://github.com/matrix-matrix/cozyting-link/issues/new/choose) · [设备实测](https://github.com/matrix-matrix/cozyting-link/issues/new?template=04-device.yml) · [使用咨询](https://github.com/matrix-matrix/cozyting-link/discussions)
- 需要保密的问题请查看 [SECURITY.md](SECURITY.md)，不要在公开记录里发送地址、配对信息、私人音频或完整日志。
- 产品介绍网站与兼容表与客户端在本仓库一起维护。

## 提交代码

1. 从 `matrix-matrix/cozyting-link` 的 `main` 分支创建功能分支。
2. 一次提交聚焦一个问题。为改动添加或更新回归测试，给出验证命令和未覆盖的范围。涉及权限、音源或配对的变动，请说明用户可见提示和撤销路径。
3. 创建 Pull Request 时核对 **base repository 为 matrix-matrix/cozyting-link，base branch 为 main**。GitHub 可能默认选择上游。界面变动请附去除私人信息的截图。
4. 查看 [Link CI](https://github.com/matrix-matrix/cozyting-link/actions/workflows/link-ci.yml) 和评审意见。模拟测试不代表具体音箱实测。没有硬件时可以明确写出未测项目。

## 在本机验证

- 共享代码使用 Rust stable，运行 `cargo test --locked --workspace -- --test-threads=1`。多项诊断测试共用进程状态，串行运行便于复现。
- Android 使用 JDK 17、API 36 与 arm64-v8a JNI。按[构建指南](docs/link/build.md)准备原生库，在 `android/` 执行 `./gradlew :app:testStandardDebugUnitTest :app:lintStandardDebug :app:assembleStandardDebug`。
- Windows 使用 .NET 8 SDK 和 Rust。按 [Windows 构建说明](windows/BUILD.md)运行更新、驱动选项、音源混音、配对、布局及模拟接收端检查。
- 用 `python scripts/check_link_feed.py` 核对两个平台独立的版本、包名和下载地址。另可传入一个含正式安装包的目录核对大小和 SHA-256。该脚本不能替代安装包签名验证。
- 跨端改动建议核对手机直投、电脑投送、双端混音以及切回本地。检查选择设备、分音量、锁屏恢复和停止后的系统音量、权限状态。

## 发布边界

Link CI 仅做检查，没有发布或签名权限。正式版由维护者从已测试的提交生成，核对两个平台各自的版本、源码、签名及校验清单。不要提交密钥、签名配置、真实设备标识或用户日志。保留 [AGPL-3.0-only](LICENSE) 和第三方许可。上游自己的贡献规范见[上游历史版本](https://github.com/JasirVoriya/cozyting/blob/a0e3357e9baa71d9eb1594a17f46366be7857fbb/CONTRIBUTING.md)。

## 网站与演示

- 网站位于 `docs/`。从本仓库根目录运行 `python3 -m http.server 8000 --bind 127.0.0.1 --directory docs`，在本机预览。提交前运行 `python3 tests/check_portal.py`。站内资源使用相对路径，保证 GitHub Pages 的项目子目录也能访问。
- README 的桌面和窄屏动画复用网站的房间与设备图形。修改演示后，请用 Node.js 运行 `node scripts/build-demo.cjs` 并提交生成的两份 SVG。用 `node scripts/build-demo.cjs --check` 核对生成结果。
