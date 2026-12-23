# 参与窝爱听 Link

| 想做什么 | 去哪里 |
| --- | --- |
| 反馈错误或提出功能建议 | [选择问题表单](https://github.com/matrix-matrix/cozyting-link/issues/new/choose) |
| 报告可用或不兼容的设备 | [兼容性实测表单](https://github.com/matrix-matrix/cozyting-link/issues/new?template=04-device.yml) |
| 讨论设置方法和使用经验 | [Discussions](https://github.com/matrix-matrix/cozyting-link/discussions) |
| 私密报告安全问题 | [安全说明](SECURITY.md) |
| 修改门户、网站或兼容表 | 向本仓库的 `main` 提交 Pull Request |
| 修改手机端、电脑端或共用核心 | [开发指南](https://github.com/matrix-matrix/cozyting/blob/cozyting-link/CONTRIBUTING.md)，目标分支为 `matrix-matrix/cozyting:cozyting-link` |

## 提交之前

- 先搜索已有问题。报告问题时说明设备型号、固件、系统、版本、复现步骤和实际结果。不要上传私人日志、家庭网络信息或配对凭据。
- 兼容表中请区分单机与多房间、发现设备与实际出声。引用脱敏的表单记录或测试说明。
- 网站位于 `docs/`。从本仓库根目录运行 `python3 -m http.server 8000 --bind 127.0.0.1 --directory docs`，在本机预览。提交前运行 `python3 tests/check_portal.py`。站内资源使用相对路径，保证 GitHub Pages 的项目子目录也能访问。
- README 的桌面和窄屏动画复用网站的房间与设备图形。修改演示后，请用 Node.js 运行 `node scripts/build-demo.cjs` 并提交生成的两份 SVG。用 `node scripts/build-demo.cjs --check` 核对生成结果。
- 网站只引导到原 Fork 的正式发布页，不在门户重复上传二进制，不接收配对凭据。请保持网页支持键盘操作、窄屏和减少动画偏好。
- 贡献遵循本仓库的 [AGPL-3.0-only](LICENSE)。请保留原始许可和素材来源。
