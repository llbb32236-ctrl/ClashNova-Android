# 第三方组件声明

Clash Nova（星云）是独立的 Windows x64 桌面应用，基于 [llbb32236-ctrl/magpie-flclash 1.2.0](https://github.com/llbb32236-ctrl/magpie-flclash/tree/2b94425f8225f04bd8229220fbe33da72142e37c) 开发。
桌面适配代码与原插件采用 GPL-3.0-only，见 `LICENSE`。本软件不隶属于 Magpie、FlClash 或 MetaCubeX。

## mihomo（Android 自编译核心）

- 项目：MetaCubeX/mihomo — https://github.com/MetaCubeX/mihomo
- 版本：v1.19.33（本地版本标识 `v1.19.33-nova`）
- 许可：GPL-3.0
- Android 包内的 `libmihomo.so`（arm64-v8a / armeabi-v7a / x86_64）由上述 v1.19.33 源码自编译，仅应用了
  `patches/mihomo-v1.19.33-android-skip-package-rules.patch` 一处修改：`listener/sing_tun/server_android.go` 的
  `buildAndroidRules` 在读取 `/data/system/packages.xml` 失败时记录警告并跳过 Android 包规则（本工程的
  `VpnService` 不使用包级路由规则），而不是让 TUN 创建失败。
- 构建标签 `with_gvisor`、`CGO_ENABLED=1`（NDK clang）、Go 1.25.4；复现方法见 `README.md` 的「核心 `libmihomo.so` 自编译」。
- SHA-256：
  - `arm64-v8a/libmihomo.so`：`5c79eb41f6db1545e26206c43bc8ccf8c61004e288703da8656d0f9273693141`
  - `armeabi-v7a/libmihomo.so`：`c9c374ccf84d7aab49cbb3ae9203506491b49b50209d313548536cb45d91d1f3`
  - `x86_64/libmihomo.so`：`a1cc6527d49213fdbe952ba051086bacd7a5d60f43a9d1e6c6ad2fe5247f82e6`

## Electron

Electron 45.8.3，MIT。运行时来自 [Electron 官方发布](https://github.com/electron/electron/releases/tag/v45.8.3)。
安装目录提供 Electron 及 Chromium 的许可说明。两种 EXE 均由 electron-builder 和 NSIS 构建。

## mihomo

- 项目：MetaCubeX/mihomo — https://github.com/MetaCubeX/mihomo
- 版本：v1.19.33
- 许可：GPL-3.0
- 已随包放置官方 Windows AMD64 compatible 版可执行文件，未经修改。
- 可执行文件 SHA-256 为 `926bfea2ce48a247d6a7ce4cf641980e416202d5e40fe4ee5c949089ace0e197`。
- Windows 版使用 mihomo 的 TUN 功能。Wintun 信息见 https://www.wintun.net/ 。
- 源码：https://github.com/MetaCubeX/mihomo/tree/v1.19.33

## js-yaml

- 项目：nodeca/js-yaml — https://github.com/nodeca/js-yaml
- 许可：MIT
- 版本：4.3.3，取自 npm 官方包 `js-yaml@4.3.3` 的 `dist/js-yaml.mjs`，未修改。
- 用法：解析导入的 Clash / mihomo YAML 配置，随包文件为 `lib/js-yaml.mjs`。
- 单文件 SHA-256：`1b05350b86cc631f5f6329311ea5b1222b0da672dbc769076762782e01e91952`
- npm 完整性：`sha512-Ba8qCsNXxvfnGJyExbqwstn5IFwq8XC2HkzWmJasttDy0B+wDPhZ6CfwcSpSUcgjChic8VBPQG0yumFhofT0rQ==`

```text
(The MIT License)

Copyright (C) 2011-2015 by Vitaly Puzrin

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
THE SOFTWARE.
```

## 地理数据库（GeoSite.dat / geoip.metadb）

- 文件：`data/GeoSite.dat`、`data/geoip.metadb`
- 来源：MetaCubeX/meta-rules-dat 的 release 构建 — https://github.com/MetaCubeX/meta-rules-dat
  （文件取自 `mojinhai/magpie-flclash` 随包的 `data/` 目录，内容与上游 release 一致）。
- 上游数据项目包括 MetaCubeX/meta-rules-dat、Loyalsoldier/v2ray-rules-dat 以及 MaxMind 等；
  再分发请遵循其各自许可。
- 用法：客户端首次启动时把这两个文件复制到 mihomo 的工作目录，使默认规则
  （`GEOSITE,private,DIRECT`、`GEOSITE,cn,DIRECT`，以及订阅里的 `GEOIP` / `GEOSITE` 规则）
  无需联网下载即可生效。`GeoIP.dat`、`ASN.mmdb` 未随包携带：如果订阅用到 ASN 规则，
  mihomo 会按其默认 `geox-url` 自行下载，或可把它们放进 `data/`（或 mihomo 工作目录）。

## 全量许可文本

GPL-3.0 全文见 `LICENSE`。
