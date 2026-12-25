# CozyTing Link · Windows x64

[代码签名政策](https://matrix-matrix.github.io/cozyting-link/signing.html) · [Code signing policy](https://matrix-matrix.github.io/cozyting-link/en/signing.html) · [コード署名ポリシー](https://matrix-matrix.github.io/cozyting-link/ja/signing.html)

| 项目 / Component / 項目 | 来源与许可 / Origin and license / 提供元とライセンス | 拟签名 / Proposed / 署名候補 |
| --- | --- | --- |
| `CozyTing.exe` · `CozyTing.dll` | [Link desktop code](App/) · [AGPL-3.0-only](../LICENSE) · [.NET apphost](https://github.com/dotnet/runtime/blob/main/LICENSE.TXT) | Yes |
| `CozyTing-Windows-*-x64-Setup.exe` | [Link installer script](Setup.iss) · AGPL-3.0-only · [Inno Setup 6.7.4 license](https://github.com/jrsoftware/issrc/blob/is-6_7_4/license.txt) | Yes |
| `cozyting_core.dll` | [Modified Rust core](../core/) · [upstream baseline](https://github.com/JasirVoriya/cozyting/tree/a0e3357e9baa71d9eb1594a17f46366be7857fbb/core) · AGPL-3.0-only | No |
| `en/CozyTing.resources.dll` · [Network.ps1](Network.ps1) | Link · AGPL-3.0-only | No |
| `NAudio.*.dll` · `QRCoder.dll` · `System.Drawing.Common.dll` | NuGet · MIT · [NAudio](NAudio-LICENSE.txt) · [QRCoder](QRCoder-LICENSE.txt) | No |
| [.NET 8 Desktop Runtime](https://dotnet.microsoft.com/download/dotnet/8.0) | Microsoft · [runtime license](https://github.com/dotnet/runtime/blob/main/LICENSE.TXT) · installed separately | No |
| [VB-CABLE](https://vb-audio.com/Cable/) | VB-Audio · Donationware · optional vendor download | No |

**简体中文**　上表仅列出拟申请范围。当前没有 SignPath 签名。Direct 和 Transitive 分别表示直接和间接 NuGet 依赖，Core 表示 Windows Rust 核心的运行和编译依赖。包不一定形成单独的 DLL。VB-CABLE 由用户选择后从厂商下载，安装包不含驱动。构建时生成的 `THIRD-PARTY-NOTICES.txt` 收录下列依赖的许可文本。

**English**　The proposed scope is subject to review. No SignPath signatures have been issued. Direct and Transitive identify NuGet dependencies. Core includes runtime and build dependencies of the Windows Rust library. Some packages do not produce individual DLLs. VB-CABLE is an optional vendor download outside the installer. The build collects the license texts listed below in `THIRD-PARTY-NOTICES.txt`.

**日本語**　署名候補は審査前のものです。現時点で SignPath の署名はありません。Direct と Transitive は NuGet の直接依存と間接依存、Core は Windows 用 Rust ライブラリの実行時とビルド時の依存関係です。個別の DLL を生成しないパッケージも含みます。VB-CABLE は同梱せず、希望者が提供元から取得します。ビルド時に以下のライセンス文を `THIRD-PARTY-NOTICES.txt` にまとめます。

[NuGet lock](App/packages.lock.json) · [Cargo lock](../Cargo.lock) · [Inventory tool](tools/components.py) · [Build](BUILD.md)

<!-- locked-dependencies -->

| Package / 包 / パッケージ | Version / 版本 / 版 | License / 许可证 / ライセンス | Scope / 范围 / 区分 |
| --- | --- | --- | --- |
| [Microsoft.Win32.SystemEvents](https://www.nuget.org/packages/Microsoft.Win32.SystemEvents/8.0.0) | 8.0.0 | MIT | Transitive |
| [NAudio.Core](https://www.nuget.org/packages/NAudio.Core/2.2.1) | 2.2.1 | MIT | Transitive |
| [NAudio.Wasapi](https://www.nuget.org/packages/NAudio.Wasapi/2.2.1) | 2.2.1 | MIT | Direct |
| [QRCoder](https://www.nuget.org/packages/QRCoder/1.10.0) | 1.10.0 | MIT | Direct |
| [System.Drawing.Common](https://www.nuget.org/packages/System.Drawing.Common/8.0.34) | 8.0.34 | MIT | Transitive |
| [aes](https://crates.io/crates/aes/0.8.4) | 0.8.4 | MIT OR Apache-2.0 | Core |
| [block-buffer](https://crates.io/crates/block-buffer/0.10.4) | 0.10.4 | MIT OR Apache-2.0 | Core |
| [block-padding](https://crates.io/crates/block-padding/0.3.3) | 0.3.3 | MIT OR Apache-2.0 | Core |
| [cbc](https://crates.io/crates/cbc/0.1.2) | 0.1.2 | MIT OR Apache-2.0 | Core |
| [cfg-if](https://crates.io/crates/cfg-if/1.0.5) | 1.0.5 | MIT OR Apache-2.0 | Core |
| [cipher](https://crates.io/crates/cipher/0.4.4) | 0.4.4 | MIT OR Apache-2.0 | Core |
| [cpufeatures](https://crates.io/crates/cpufeatures/0.2.17) | 0.2.17 | MIT OR Apache-2.0 | Core |
| [crypto-common](https://crates.io/crates/crypto-common/0.1.7) | 0.1.7 | MIT OR Apache-2.0 | Core |
| [digest](https://crates.io/crates/digest/0.10.7) | 0.10.7 | MIT OR Apache-2.0 | Core |
| [generic-array](https://crates.io/crates/generic-array/0.14.7) | 0.14.7 | MIT | Core |
| [getrandom](https://crates.io/crates/getrandom/0.2.17) | 0.2.17 | MIT OR Apache-2.0 | Core |
| [hex](https://crates.io/crates/hex/0.4.3) | 0.4.3 | MIT OR Apache-2.0 | Core |
| [hmac](https://crates.io/crates/hmac/0.12.1) | 0.12.1 | MIT OR Apache-2.0 | Core |
| [inout](https://crates.io/crates/inout/0.1.4) | 0.1.4 | MIT OR Apache-2.0 | Core |
| [log](https://crates.io/crates/log/0.4.35) | 0.4.35 | MIT OR Apache-2.0 | Core |
| [md-5](https://crates.io/crates/md-5/0.10.6) | 0.10.6 | MIT OR Apache-2.0 | Core |
| [ppv-lite86](https://crates.io/crates/ppv-lite86/0.2.21) | 0.2.21 | MIT OR Apache-2.0 | Core |
| [proc-macro2](https://crates.io/crates/proc-macro2/1.0.107) | 1.0.107 | MIT OR Apache-2.0 | Core |
| [quote](https://crates.io/crates/quote/1.0.47) | 1.0.47 | MIT OR Apache-2.0 | Core |
| [rand](https://crates.io/crates/rand/0.8.8) | 0.8.8 | MIT OR Apache-2.0 | Core |
| [rand_chacha](https://crates.io/crates/rand_chacha/0.3.1) | 0.3.1 | MIT OR Apache-2.0 | Core |
| [rand_core](https://crates.io/crates/rand_core/0.6.4) | 0.6.4 | MIT OR Apache-2.0 | Core |
| [sha1](https://crates.io/crates/sha1/0.10.7) | 0.10.7 | MIT OR Apache-2.0 | Core |
| [sha2](https://crates.io/crates/sha2/0.10.9) | 0.10.9 | MIT OR Apache-2.0 | Core |
| [subtle](https://crates.io/crates/subtle/2.6.1) | 2.6.1 | BSD-3-Clause | Core |
| [syn](https://crates.io/crates/syn/2.0.119) | 2.0.119 | MIT OR Apache-2.0 | Core |
| [thiserror](https://crates.io/crates/thiserror/1.0.69) | 1.0.69 | MIT OR Apache-2.0 | Core |
| [thiserror-impl](https://crates.io/crates/thiserror-impl/1.0.69) | 1.0.69 | MIT OR Apache-2.0 | Core |
| [typenum](https://crates.io/crates/typenum/1.20.1) | 1.20.1 | MIT OR Apache-2.0 | Core |
| [unicode-ident](https://crates.io/crates/unicode-ident/1.0.27) | 1.0.27 | (MIT OR Apache-2.0) AND Unicode-3.0 | Core |
| [version_check](https://crates.io/crates/version_check/0.9.5) | 0.9.5 | MIT OR Apache-2.0 | Core |
| [zerocopy](https://crates.io/crates/zerocopy/0.8.63) | 0.8.63 | BSD-2-Clause OR Apache-2.0 OR MIT | Core |
