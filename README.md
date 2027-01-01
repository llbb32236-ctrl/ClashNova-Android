# Clash Nova · Android

Clash Nova 桌面版（`D:\ClashNova`）的 Android 原生姊妹项目：独立工程、独立包名
`io.github.llbb32236ctrl.clashnova`，桌面版不做任何改动。

界面层直接复用桌面版的 `app/page/*`（HTML/CSS/JS 仅做 Android 适配），
核心使用基于 mihomo v1.19.33 源码自编译的 Android 二进制（只打了一个跳过 Android 包规则读取失败的补丁，
见 `patches/`），流量接管由 Android 自己的 `VpnService` 完成，用来替代 Windows 版的系统代理 / TUN（`native/Network.cs`）。

## 下载安装

- 发布页：[Releases · v1.0.15-debug](https://github.com/llbb32236-ctrl/ClashNova-Android/releases/tag/v1.0.15-debug)
- 直接下载 APK：[ClashNova-Android-1.0.15-debug.apk](https://github.com/llbb32236-ctrl/ClashNova-Android/releases/download/v1.0.15-debug/ClashNova-Android-1.0.15-debug.apk)（77.8 MB，debug 签名）
- SHA-256：`c152e3e10ef4376d2c7c8d644ce56c6ead0181b8034cff2ca975035ab3104475`

### 更新记录

- `v1.0.15`（versionCode 16）：通知栏只显示总网速。
  - 收起通知只显示总上行 / 下行速度。
  - 移除直连和代理速度明细显示，通知不再使用展开详情内容。
  - 验证：Java 编译、DNS / 更新逻辑检查、页面回归和 VPN 开关回归通过。
- `v1.0.14`（versionCode 15）：调整通知栏默认收起布局。
  - 使用标准 `InboxStyle`，收起状态只显示总速度。直连和代理两行放到系统展开视图。
  - 移除 `setSubText` 和 `setContentInfo` 造成的多行收起显示。
  - Android 没有公开接口强制系统记忆的通知展开状态，首次安装或系统保留旧状态时可能需要手动收起一次。
  - 验证：Java 编译、DNS / 更新逻辑检查、页面回归和 VPN 开关回归通过。通知栏最终样式需要 Android 真机确认。
- `v1.0.13`（versionCode 14）：优化通知栏网速布局和健康检查地址。
  - 移除 BigText 大卡片样式，通知默认使用系统收起布局。通知内容区显示直连速度，附加信息显示代理速度，右侧显示总速度。下拉通知后再查看完整信息。
  - 健康检查和策略组测速中使用 `http://www.gstatic.com/generate_204` 时自动升级为 HTTPS，减少 HTTP HEAD 超时和 mihomo 警告。其他用户自定义 HTTP 地址保持原配置。
  - 验证：Java 编译、DNS / 更新逻辑检查、页面回归和 VPN 开关回归通过。通知栏最终样式需要 Android 真机确认。
- `v1.0.12`（versionCode 13）：修复 GitHub 检查更新遇到 HTTP 403 / 429 后直接失败。
  - mihomo 代理访问 GitHub API 或 APK 下载收到 HTTP 403 / 429 时，自动释放当前连接并改走直连重试。
  - API 请求补充 `X-GitHub-Api-Version: 2022-11-28`，降低 GitHub API 兼容和限流误判。
  - 直连仍失败时保留明确的 GitHub 限流提示。应用不上传订阅、节点或日志。
  - 验证：Java 编译、DNS / 更新逻辑检查、页面回归通过。GitHub API 当前通过代理实测返回 HTTP 200，剩余行为需要手机当前网络确认。
- `v1.0.11`（versionCode 12）：通知栏显示实时网速。
  - 通知收起状态显示总上行 / 下行速度。
  - 展开通知后显示直连上行 / 下行和代理上行 / 下行速度。
  - 速度来自 mihomo `/connections` 的连接累计字节数，每秒采样一次并按连接链路分类。`DIRECT`、`PASS`、`COMPATIBLE` 归入直连，其余链路归入代理。
  - VPN 停止、核心退出或服务销毁时停止采样线程，不影响原来的断开 VPN 通知动作。
  - 验证：Java 编译、页面回归、DNS / 更新逻辑检查通过。通知栏的最终观感需要 Android 真机确认。
- `v1.0.10`（versionCode 11）：安全审计修复。
  - 页面令牌不再写入 Android 本地 HTTP 服务返回的 `ui.html`。WebView 通过受限的 `NovaSystem.getSessionToken()` JS bridge 获取令牌，本地其他应用读取 `127.0.0.1` 页面时无法拿到 RPC 授权令牌。
  - 本地 HTTP 服务改用 8 个工作线程并限制最多 32 个活动连接，降低本地应用打开大量慢连接造成页面和 RPC 不可用的风险。
  - mihomo REST 响应增加 8 MiB 上限，避免连接列表或异常核心响应无限增长造成内存压力。
  - 清单挂载 Android 12+ 数据提取规则，云备份和设备迁移都排除应用私有数据。应用仍保持禁止备份策略。
  - 更新器改为校验失败即停止安装。APK 无法解析、包名 / 版本名 / versionCode 不一致或签名证书与当前应用不一致时都会拒绝安装。
  - VPN 服务销毁时覆盖启动中、核心已启动和 Future 等所有活动状态，取消旧启动并停止残留核心。底层网络优先选择单个已验证物理网络，IPv6 探测排除 ULA 和文档地址，全部节点测速限制为 100 个并支持重复调用保护。
  - 已通过 `lintDebug`、Java 编译、页面回归与 DNS / 更新逻辑检查。JavaScript lint 提示属于本地 UI 必需能力，页面使用严格 CSP、禁止外部跳转和令牌隔离。
- `v1.0.9`（versionCode 10）：修复 Android VPN 下 DIRECT 出站连接全部 `i/o timeout` 的问题，并补齐底层网络探测权限。
  - 日志中 `dial DIRECT ... i/o timeout` 表示域名已经解析到 IPv4 地址，但 mihomo 的直连 TCP 没有从当前真实的 Wi-Fi / 移动网络出去。多组国内地址同时超时，说明问题集中在 VPN 与物理网络的绑定路径，不是单个域名或节点故障。随后出现的 `mihomo --> 114.114.114.114:53 ... operation was canceled` 属于 DNS 请求在连接被取消或核心重载时的次级日志。
  - `AndroidManifest.xml` 新增 `ACCESS_NETWORK_STATE`。此前 `VpnIpv6` 调用 `ConnectivityManager` 可能因缺少权限直接回退，IPv6 探测结果不可靠。
  - `NovaService` 在建立 TUN 前通过 `VpnService.Builder.setUnderlyingNetworks` 指定真实的非 VPN 网络，建立后继续监听网络可用性、能力和链路属性变化，并调用 `VpnService.setUnderlyingNetworks` 更新底层网络。网络切换时 mihomo 的 DIRECT、DNS 和代理服务器连接会跟随新的物理网络，日志会记录 `underlying networks reason=... applied=true`。
  - `default-nameserver` 固定为 `223.5.5.5`、`223.6.6.6`，避免旧订阅残留 `114.114.114.114` / `119.29.29.29` 后继续产生明文 DNS 超时。默认 `direct-nameserver` 仍使用 IP 直连的阿里 DNS DoH。
  - 验证：Java 编译、APK 构建、48 项 DNS 配置检查、23 项更新逻辑检查、更新弹窗、页面布局、节点和 VPN 开关回归脚本全部通过。开发机没有 Android 真机，底层网络绑定需要在安装后结合日志确认。
- `v1.0.8`（versionCode 9）：进一步修复 DIRECT 域名解析 `dns resolve failed: couldn't find ip`。
  - 现象：`app-poi-cn.heytapmobi.com`、`dcc-recsys-cn.heytapmobi.com` 等命中 `DomainKeyword/-cn` 的 DIRECT 域名仍偶尔解析失败；`nlp-restapi.amap.com` 则是解析成功但 TCP 连接超时（`dial tcp 111.208.52.x:443: i/o timeout`），属于 CDN 节点可达性问题。
  - 原因：`v1.0.7` 默认的 `223.5.5.5`、`119.29.29.29` 仍是明文 UDP 53，可能被网络劫持；同时订阅自带的 DNS（如 `https://doh.pub/dns-query`）对个别域名会返回 NOERROR 但没有 A 记录，mihomo 批量解析时会把先到的空答案当作最终结果，导致 `couldn't find ip`。
  - 修复：默认 `nameserver` 改为 IP 直连的加密阿里 DNS DoH：`https://223.5.5.5/dns-query`、`https://223.6.6.6/dns-query`；`default-nameserver` 改为 `223.5.5.5`、`223.6.6.6`。当订阅未配置 `direct-nameserver`（或仅含 IPv6 / `system`）时，自动设置 `direct-nameserver` 为上述 AliDNS DoH，使 DIRECT 出站解析不再受订阅 DNS 空答案或 UDP 53 劫持影响；用户自定义的 IPv4 `direct-nameserver` 仍保留。
  - 验证：JVM 配置检查 48 项 + 更新逻辑 23 项通过；用 App 实际生成的运行配置（保留 `nameserver: ["https://doh.pub/dns-query"]`）启动 mihomo v1.19.33，实测两个 HeyTap 域名均由 `223.5.5.5` / `223.6.6.6` DoH 解析成功并 DIRECT 连接（`dcc` HTTP 200、`app-poi` HTTP 404）；`assembleDebug` 构建通过。
- `v1.0.7`（versionCode 8）：修复 DIRECT 域名解析 `dns resolve failed: couldn't find ip`。
  - 现象与原因：形如 `[TCP] dial DIRECT (match DomainKeyword/-cn) ... --> dcc-recsys-cn.heytapmobi.com:443 error: dns resolve failed: couldn't find ip` 的日志，表示规则正确命中直连，但 mihomo 没拿到该域名的 IPv4 地址；该域名本身有正常 A 记录（`36.110.185.113`、`106.3.16.105`）。`v1.0.6` 关闭 IPv6 后只查 A 记录，而自编译核心未启用 CMFA 的 `UpdateSystemDNS` 补丁，`nameserver: ["system"]` 在 Android 上会读取不存在的 `/etc/resolv.conf`，随后退回 `114.114.114.114 + 8.8.8.8`；8.8.8.8 在国内网络常被劫持或返回空结果，与 114 抢答时 mihomo 可能拿到空答案并报 `couldn't find ip`。
  - 修复：`applyTunDns` 不再生成或保留 `system`。默认 `nameserver` 与 `default-nameserver` 改为显式 `223.5.5.5`、`119.29.29.29`；配置中 `nameserver` / `default-nameserver` / `fallback` / `proxy-server-nameserver` / `direct-nameserver` 以及 `nameserver-policy` / `proxy-server-nameserver-policy` 里的 `system` 统一替换为这两个 IPv4 DNS；过滤 IPv6 字面地址后为空的 `nameserver` / `default-nameserver` 回退默认 DNS，其它列表为空则删除该键；支持 YAML 标量写法、去重，并保留用户自定义的 IPv4 DNS 与内网 DNS。
  - 验证：JVM 配置检查 42 项 + 更新逻辑 23 项通过；使用同版本 mihomo v1.19.33 加载新 DNS 配置实测 `dcc-recsys-cn.heytapmobi.com` 解析为 `36.110.185.113` / `106.3.16.105`，DIRECT 请求返回 HTTP 200；`assembleDebug` 构建通过。
- `v1.0.6`（versionCode 7）：修复 IPv6 直连 `network is unreachable` + 应用内检查更新。
  - 日志 `[TCP] dial DIRECT (match GeoIP/cn) ... connect: network is unreachable` 的原因：VPN 接管后国内 IPv6 流量命中 `GeoIP/cn` 并走 `DIRECT`，但手机当前底层网络没有可用的 IPv6 出口。`v1.0.6` 建立 VPN 前先探测底层网络是否同时具备全局 IPv6 地址与 IPv6 默认路由：没有时只建立 IPv4-only TUN（不添加 IPv6 地址、`::/0` 路由与 IPv6 DNS），同时关闭 mihomo 的 IPv6 开关、`dns.ipv6` 与 `fake-ip-range6`，并从 `nameserver` / `default-nameserver` / `fallback` / `proxy-server-nameserver` / `direct-nameserver` 中过滤 IPv6 字面地址（过滤后为空则回退 `system`）；存在可用 IPv6 时仍启用 IPv6 TUN，建立失败会自动回退 IPv4-only。启动日志会打印 `vpn tun ipv6=enabled/disabled`。
  - 顶栏右侧新增圆形「检查更新」按钮（隐藏了原自动刷新按钮，页面本身每 2 秒自动刷新）：点击后从 GitHub Releases 读取最新版本，发现新版可应用内下载 APK（mihomo 运行时优先经本机混合代理下载，失败自动回退直连），下载后校验文件大小、SHA-256 与包名 / 版本，安装前再次完整校验；会申请「安装未知应用」权限、断开核心与 VPN，然后调起系统安装器。支持取消下载、下载进度、「已是最新」与错误提示。
  - 更新下载域名限定为 `github.com` / `api.github.com` / `objects.githubusercontent.com` / `release-assets.githubusercontent.com` / `github-releases.githubusercontent.com` 的 HTTPS，APK 通过只读 `UpdateProvider`（`exported=false`，`grantUriPermissions=true`）临时授权给系统安装器。
  - 已通过 `assembleDebug`、JVM 逻辑检查（更新版本解析 / GitHub Releases 解析 / 摘要校验 / IPv4-only DNS 过滤等）与移动视口更新弹窗交互脚本（393 / 360 / 320 无横向溢出、深浅主题、available → downloading → ready → installer → 取消 / 权限 / 已是最新 / 错误分支）。
- `v1.0.5`（versionCode 6）：节点页改为 FlClash 风格三列排版 + VPN 接管开关可直接启动。
  - 节点列表从单列横向长条改为 3 列竖版紧凑卡片：卡片顶部为小国旗 + 最多两行节点名，底部左侧为协议 / 当前状态，底部右侧为延迟测速或子策略组箭头；手机卡片高 78px、间距 6px，平板 / 宽屏卡片高 88px、间距 8px。
  - 延迟 / 测速与子策略组箭头保持至少 40×40px 点击区（宽屏 48×44px），窄卡片下延迟省略信号格，保留绿色 / 橙色 / 红色延迟文字；已选节点使用主题色边框、浅色底与勾选标记。
  - 节点页工具栏继续压缩：搜索框铺满第一列，排序 / 本组测速与搜索同排（320px 下本组测速收为 42px 图标按钮）；模拟首屏完整可见节点 393×852 为全部 15 个、360×640 为 12 个（4 行）、320×568 为 9 个（3 行），较 `v1.0.4` 的 9 / 5 / 4 个明显增加。
  - 修复「VPN 接管只能关闭、不能在核心停止时开启」：停止状态下只要已有当前配置，概览页和网络页的 VPN 开关都保持可点击，点击后直接走 `desktop.tun {enabled:true}` → `ensureRunning()` → 系统 VPN 授权 → 启动 mihomo；处理中 / 启动中禁用防重复，无当前配置时禁用并提示先在「配置」启用配置。概览中的状态文案会显示「点击开启 / 正在启动… / VPN 已接管 / 正在断开…」。
  - 已通过模拟断言：3 列网格（393 / 360 / 350 / 341 / 320 / 768）、无横向溢出、卡片文字与测速按钮不重叠、控件高度 ≥40px、单节点测速、子策略组箭头跳转、自建策略组新建 / 使用 / 编辑 / 删除、深浅色主题，以及概览 / 网络页 VPN 开关「停止 → 重新启动」和无配置禁用路径。
- `v1.0.4`（versionCode 5）：节点页紧凑化（参考 FlClash 安卓版）+ 自建策略组显示适配。
  - 手机端节点页改为两行工具栏：第一行「策略组 + 新建策略组 + 本组测速」，第二行「搜索 + 默认排序」，不再让搜索和排序各占一整行。
  - 节点行高度从 64px 降到 52px、行间距从 9px 降到 6px、头像从 34px 降到 28px；节点名称与协议单行省略，延迟 / 测速按钮 42px 高并靠右对齐，视觉对齐 FlClash 的紧凑代理卡片。
  - 策略组 Tab 高度 44→40px、间距收紧；节点信息行（「手动选择 · N 项 / 当前选择 …」）字号 12px 并压缩上下留白；搜索框提示改为「搜索节点」；320px 小屏下「本组测速」收为 42px 图标按钮（保留 `aria-label` 与 `title`）。
  - 首屏完整可见节点数（模拟）：393×852 从约 5 个增至 9 个，360×640 为 5 个，320×568 为 4 个；仍保持 40px+ 触控目标、底栏固定、内容不被遮挡、横向溢出为 0。
  - 自建策略组详情条同步压缩：手机上「编辑 / 使用中（使用此组）」等宽整行、42px 高。新建「美国优选」→ 节点页 Tab 出现闪电图标与节点数 → 「使用此组」→ 编辑改名 → 删除，以及父组「主线路」列表里的子策略组行、概览策略组摘要与深色模式，均已通过模拟交互验证（自建组业务逻辑沿用桌面版，未改动）。
- `v1.0.3`（versionCode 4）：Android 手机界面改版。
  - 导航栏从顶部迁移为固定底部导航（5 个 Tab 等分、图标在上文字在下、选中态胶囊高亮），顶栏压缩为 58px 紧凑 App Bar，外观入口改为圆形图标按钮。
  - 外观面板改为底部弹层（遮罩 + 拖动条 + 主题模式 / 主题色 / 完成按钮），关闭时解锁页面滚动；`Escape` / 返回键 / 点遮罩均可关闭。
  - 全页面手机布局修正：概览 hero 卡与各信息卡按屏宽重排、修复 VPN 卡片空白与核心版本号截断；配置页主按钮全宽；节点页搜索/排序/测速与节点行放大到 44px+ 触控目标；网络页开关整行可点、「仅本机应用」改为「本应用直连」；日志页改为视口内固定卡片、日志区独立滚动，筛选与操作栏始终可见。
  - 手机宽度下所有弹窗（策略组编辑器、更新弹窗等）改为底部弹层，编辑器选项 44px、内部编辑区可滚动，并移除策略组名称输入框的 `autofocus`（避免一打开就弹键盘）。
  - 系统栏（状态栏、导航栏、WebView 背景）随网页主题与深浅模式实时同步（`NovaSystem.setBars` JS bridge + `values-night` 夜间主题），`viewport-fit=cover` + 安全区适配刘海屏 / 手势条。
  - Android 返回键分层处理：先关闭已打开弹窗 / 外观弹层，再返回概览页，最后才退到后台。
  - 适配 320px 小屏、360×640、393×852 与平板宽度；输入框 16px 防聚焦缩放，禁用 textarea 拖拽。
  - 已通过移动视口（393×852 / 360×640）自动化布局审计与交互断言，横向溢出为 0、底栏固定且内容不被遮挡、触控目标无过小项；开发机无真机 / 模拟器，界面改版待真机确认。
- `v1.0.2`（versionCode 3）：修复「核心未启用 VPN 接管」。
  - 改用自编译的 mihomo v1.19.33 Android 核心（`v1.19.33-nova`）。官方非 CMFA 的 Android 二进制创建 TUN 时会读取 `/data/system/packages.xml` 生成分应用规则，普通应用无权访问，导致 TUN 创建失败并被 mihomo 关闭（`tun.enable=false`）。补丁在读取失败时记录警告并跳过包规则，路由由 `VpnService` 接管。
  - VPN DNS 服务器从网关地址 `172.19.0.1` 改为同网段门户地址 `172.19.0.2`（IPv6 为 `fdfe:dcba:9876::2`，并添加 `/32`、`/128` 路由）。网关地址会被内核本地路由消化，原设置会让 DNS 查询进不了 tun。
  - TUN 模式对齐桌版 `app/desktop/network.mjs` 的 `createNetworkConfig`：强制 `dns.enable=true`，缺省 `enhanced-mode: fake-ip`、`fake-ip-range: 198.18.0.1/16`、`nameserver: ["system"]`，保留订阅自定义 DNS 并去掉 `listen`。
  - 启动时轮询 `/configs` 等待 `tun.enable=true`（控制 API 在 `applyRoute` 阶段先于 `updateTun` 就绪，避免竞态误报），失败时把 mihomo 的 `error`/`fatal` 原因附在错误提示里。
- `v1.0.1`（versionCode 2，已废弃）：修复 Android `org.json.toString()` 把 `/` 转义为 `\/`、导致 mihomo 的 YAML 解析器报 `yaml: found unknown escape character` 并退出（code=1）的问题；运行配置与 `/configs` 热重载载荷改用 `Json.stringify` 序列化。该版本的官方核心仍会因 `packages.xml` 权限问题报「核心未启用 VPN 接管」，请改用 `v1.0.2`。
- `v1.0.0`：首个测试版，存在上述启动问题，请勿使用。

## 当前状态

- `assembleDebug` 编译通过，产出 `app/build/outputs/apk/debug/app-debug.apk`（`versionCode 16` / `v1.0.15`，77,768,328 字节，含 arm64-v8a / armeabi-v7a / x86_64）。
- APK 已核对包含三个 ABI 的 `libmihomo.so`（自编译 `v1.19.33-nova`，含 `skip android package rules` 补丁）、`GeoSite.dat`、`geoip.metadb` 与全部页面资源。
- APK 内 `assets/page/android.css`、`assets/page/ui.html`、`assets/page/update.js` 与 `assets/page/app.js` 的 SHA-256 与仓库源文件一致；AndroidManifest 已核对包含 `REQUEST_INSTALL_PACKAGES` 权限与 `UpdateProvider`（`exported=false`、`grantUriPermissions=true`）。
- 核心二进制已确认带 `FileDescriptor json:"file-descriptor"` 字段，支持从继承的 fd 接管 tun。
- 真机反馈：`v1.0.0` 复现 `yaml: found unknown escape character`，已在 `v1.0.1` 修复；`v1.0.1` 复现「核心未启用 VPN 接管」，已在 `v1.0.2` 修复（自编译核心 + DNS 修正）。
- `v1.0.3` 为界面改版，核心与 VPN 逻辑同 `v1.0.2`；底部导航、顶部栏、底部弹层、各页布局、系统栏同步与返回键已通过 393×852 / 360×640 移动视口模拟与交互脚本验证，并重新编译 APK。
- `v1.0.4` 在 `v1.0.3` 基础上压缩节点页（参考 FlClash 安卓版）：节点行 64→52px、行间距 9→6px、头像 34→28px、工具栏两行布局、策略组 Tab 44→40px；393×852 首屏完整可见节点由 5 个增至 9 个，360×640 为 5 个，320×568 为 4 个；自建策略组的新建 / 使用 / 编辑 / 删除与深浅色显示已通过模拟交互验证，布局审计（393 / 360 / 320 / 768 / 横屏 852×393）横向溢出为 0、无小于 40px 的控件、内容不被底栏遮挡。
- `v1.0.5` 已将节点页改为 3 列卡片，并修复核心停止时 VPN 开关无法点击启动的问题；模拟环境验证通过：393 / 360 / 350 / 341 / 320 / 768 与横屏 852×393 均无横向溢出、无小于 40px 控件、卡片内容不重叠；自建策略组、深色主题、VPN 停止后从概览 / 网络页重新开启、无配置时禁用逻辑均已断言通过。
- `v1.0.6` 新增底层 IPv6 能力探测与 IPv4-only 回退、应用内检查更新（GitHub Releases → 下载 APK → 校验 → 系统安装器）；JVM 逻辑检查 45 项与更新弹窗模拟断言通过，`update.mjs` 覆盖 393 / 360 / 320 顶栏无溢出与更新弹窗全状态。
- `v1.0.7` 修复 DIRECT 域名解析 `couldn't find ip`（`system` 解析器改为显式 `223.5.5.5` / `119.29.29.29`，含所有 DNS 列表与策略）；JVM 配置检查 42 项 + 更新逻辑 23 项通过，mihomo v1.19.33 实测该域名解析与 DIRECT 200，UI 回归脚本（`update.mjs` / `final-verify.mjs` / `vpn-switch.mjs`）通过。
- `v1.0.8` 将默认 DNS 升级为阿里 DNS DoH（`223.5.5.5` / `223.6.6.6`），并为 DIRECT 出站默认配置同源 `direct-nameserver`；JVM 配置检查 48 项 + 更新逻辑 23 项通过，使用 App 实际生成的运行配置启动 mihomo v1.19.33 实测 `app-poi-cn.heytapmobi.com` / `dcc-recsys-cn.heytapmobi.com` 均解析并 DIRECT 连接成功。
- `v1.0.9` 新增 `ACCESS_NETWORK_STATE`、VPN 物理网络绑定和网络切换更新。日志中可看到 `underlying networks reason=established networks=... applied=true`，用于确认系统已把 VPN 绑定到真实网络。
- `v1.0.10` 完成安全审计修复，`lintDebug` 通过，确认页面令牌不在本地 HTTP HTML 响应中，核心 API 响应有大小上限，备份规则已挂载。
- `v1.0.11` 新增通知栏总网速、直连网速和代理网速采样，后台线程只在 VPN 服务活动时运行。
- `v1.0.12` 修复 GitHub 403 / 429 的代理到直连回退，更新检查和 APK 下载共用回退策略。
- `v1.0.13` 调整通知栏为默认收起布局，并将默认 gstatic 健康检查升级为 HTTPS。
- `v1.0.14` 使用标准通知展开视图，收起状态只保留总速度。
- `v1.0.15` 简化通知为单个总速度。
- **`v1.0.15`（含 `v1.0.2` 的 VPN 修复）尚未在真机上确认端到端可用**（开发机没有 Android 真机、CPU 虚拟化未开启），系统 VPN 授权、实际代理转发、底层网络切换、IPv6 / DNS 修复、通知栏网速显示、应用内下载与系统安装器流程需要安装后确认。

## 与桌面版对照

| 能力 | 桌面版（Windows） | Android 版 |
| --- | --- | --- |
| 界面 | Electron 加载 `app/page`，`clashnova://` 协议 | WebView 加载 `http://127.0.0.1:<随机端口>`，同一套页面 + `android.css` |
| 核心 | `mihomo.exe` + YAML 配置 | `nativeLibraryDir/libmihomo.so` 独立子进程 + JSON 运行配置（YAML 的超集） |
| 流量接管 | 系统代理 / TUN（`Network.cs`） | `NovaService`（`VpnService`）建立 tun，fd 交给 mihomo `tun.file-descriptor` |
| 订阅 / 配置 / 用量 | 支持 | 支持（`Subscription`、`Quota`、`YamlConfig` 移植自桌版） |
| 策略组 / 测速 / 节点选择 | 支持 | 支持（`Groups`、`MihomoApi`） |
| 日志 / 外观 / 模式 / 端口 | 支持 | 支持 |
| 系统代理开关 | 支持 | 不适用：Android 端全部由 VPN 接管，`desktop.proxy` 返回提示 |
| 局域网共享 | 支持 | 不支持，界面已隐藏，`desktop.share/copy` 返回提示 |
| 应用内更新 | 支持 | 支持：顶栏更新按钮检查 GitHub Releases，应用内下载 APK、SHA-256 / 包名校验并调起系统安装器（`UpdateManager` + `UpdateProvider`） |
| 供应商路由 `providerRoutes.*` | 支持 | 返回空列表 |

## 目录结构

```text
D:\ClashNova-Android
├─ app
│  ├─ build.gradle                     AGP 应用模块（minSdk 26 / target 34 / Java 17）
│  ├─ libs/snakeyaml-2.2.jar           YAML 安全解析
│  └─ src/main
│     ├─ AndroidManifest.xml
│     ├─ java/.../clashnova
│     │  ├─ NovaApp.java               Application，持有 NovaController 单例
│     │  ├─ MainActivity.java          WebView 外壳 + VPN 授权回调 + 系统栏 JS bridge
│     │  ├─ LocalServer.java           仅监听 127.0.0.1 的页面 / RPC 服务
│     │  ├─ NovaController.java        配置、核心生命周期、RPC 分发（对应 app.mjs / host.mjs）
│     │  ├─ NovaService.java           VpnService + 前台通知 + 条件 IPv6 tun 建立
│     │  ├─ VpnIpv6.java               底层网络 IPv6 地址 / 默认路由探测
│     │  ├─ UpdateManager.java         GitHub Releases 检查、APK 下载校验与安装调度
│     │  ├─ UpdateProvider.java        只读 ContentProvider，向系统安装器授权 APK URI
│     │  ├─ YamlConfig / Json / Groups / MihomoApi / Quota / Subscription / Targets / NovaError
│     ├─ jniLibs/{arm64-v8a,armeabi-v7a,x86_64}/libmihomo.so   自编译 mihomo v1.19.33-nova（补丁见 patches/）
│     ├─ assets/data/{GeoSite.dat,geoip.metadb}
│     ├─ assets/page/*                 复用桌版界面资源 + android.css
│     └─ res/*                         strings / styles / values-night 夜间主题 / 图标 / 通知图标 / backup_rules
├─ patches/mihomo-v1.19.33-android-skip-package-rules.patch   核心补丁（跳过 Android 包规则读取失败）
├─ gradle/wrapper/*                    Gradle 8.2.1 wrapper
├─ build.gradle / settings.gradle / gradle.properties
├─ local.properties                    本机 SDK 路径（不入库）
├─ LICENSE / THIRD-PARTY-NOTICES.md
└─ README.md
```

## 工作原理

1. `NovaApp.onCreate()` 创建 `NovaController`，数据落在应用私有目录 `filesDir/data/`（`state.json`、`profiles/`、`runtime/config.json`、`runtime/core.log`）。
2. `MainActivity` 启动 `LocalServer`（`ServerSocket(0, …, 127.0.0.1)`），WebView 加载首页。`ui.html` 里的 `%%PC_SESSION%%` 被替换为 48 位十六进制随机 token，页面所有 `POST /api/state`、`POST /api/cmd` 都必须带 `X-PC-Token`，响应带严格 CSP。
3. 点击连接（`core.start` / `desktop.tun`）→ `VpnService.prepare()` 申请授权（结果经 `MainActivity.onActivityResult` 回传）→ 启动 `NovaService` 前台服务（`foregroundServiceType="specialUse"`，通知带「断开 VPN」动作）。
4. `establish()` 先由 `VpnIpv6` 探测活跃底层网络（跳过 VPN 自身）是否具备全局 IPv6 地址和 IPv6 默认路由，并收集非 VPN 的真实网络。`VpnService.Builder` 在 TUN 建立前通过 `setUnderlyingNetworks` 绑定这些网络，总是配置 `172.19.0.1/30`、路由 `0.0.0.0/0`、DNS 门户 `172.19.0.2` 与 `/32` 路由；仅在 IPv6 可用时追加 `fdfe:dcba:9876::1/126`、路由 `::/0`、DNS `fdfe:dcba:9876::2` 与 `/128` 路由。MTU 9000，并 `addDisallowedApplication(本应用)` 让核心自身的出站流量绕过 tun，避免回环。IPv6 建隧道失败会自动回退为 IPv4-only。
5. `establish()` 得到 `ParcelFileDescriptor` 后，控制器写入运行配置 `tun: { enable: true, stack: "gvisor", file-descriptor: 2, auto-route: false, auto-detect-interface: false, mtu: 9000, dns-hijack: ["any:53", "tcp://any:53"] }`：IPv6 可用时带 `inet6-address: ["fdfe:dcba:9876::1/126"]` 与 IPv6 DNS；IPv4-only 时写顶层 `ipv6: false`、`dns.ipv6: false`、移除 `fake-ip-range6` 并过滤所有 IPv6 DNS 字面地址。随后按桌版 TUN 语义合并 `dns`（`enable: true`，缺省 `enhanced-mode: fake-ip` / `fake-ip-range: 198.18.0.1/16`），把缺省或配置里的 `system` 解析器替换为 IP 直连的阿里 DNS DoH（`https://223.5.5.5/dns-query` / `https://223.6.6.6/dns-query`），`default-nameserver` 固定使用 `223.5.5.5` / `223.6.6.6`，并为 DIRECT 出站缺省配置同源 `direct-nameserver`（用户自定义 IPv4 `direct-nameserver` 时保留原值），去掉 `listen`，再以 `libmihomo.so -d filesDir/data -f runtime/config.json` 启动核心子进程。网络发生切换时，VPN 服务会重新调用 `setUnderlyingNetworks`。
6. 由于 Android 的 `ProcessBuilder` 只能让子进程继承 0/1/2 号描述符，启动前会把父进程 stderr `Os.dup` 备份，再把 tun fd `Os.dup2(..., 2)`，以 `redirectError(INHERIT)` 启动后立刻恢复父进程 stderr；所以配置里的 `file-descriptor` 固定是 **2**（`CHILD_TUN_FD`），而不是父进程里的原始 fd 编号。
7. 核心 stdout 由 `pumpCoreOutput` 收集到内存环形日志（500 行）与 `core.log`；就绪后通过随机 controller 端口的 mihomo REST API 轮询版本与 `tun.enable`（最长 15 秒，因为控制 API 先于 TUN 创建开始监听），失败时把核心 `error`/`fatal` 行附在错误里；成功后再回放保存的节点选择。
8. 停止 / 核心异常退出 / 系统或其他 VPN 收回权限（`onRevoke`）都会销毁核心进程、关闭 VPN、移除前台通知并更新状态。
9. 应用内更新：`UpdateManager` 请求 GitHub Releases API，按数字版本选择最新非 draft 版本（含 prerelease，当前发布均为 `-debug`），校验 APK 文件名、大小（≤200 MiB）、下载 URL 与 SHA-256（优先 asset `digest`，否则 release 正文中的 SHA-256）后下载到 `filesDir/updates/`；安装前停止核心 / VPN、申请「安装未知应用」权限，再通过 `UpdateProvider` 的临时读取授权把 APK 交给系统安装器。

## 构建

| 组件 | 版本 / 路径 |
| --- | --- |
| JDK | Amazon Corretto 17.0.20.1：`D:\claw_space\quant\appdas\android-toolchain\jdk` |
| Android SDK | Platform `android-34`、Build-Tools `34.0.0`、Platform-Tools：`D:\claw_space\quant\appdas\android-toolchain\sdk` |
| Gradle | 8.2.1（项目内 wrapper） |
| Android Gradle Plugin | 8.2.1 |
| compileSdk / targetSdk / minSdk | 34 / 34 / 26（Android 8.0+） |
| Java 源码 / 目标 | 17 |

PowerShell（路径按本机工具链实际位置调整）：

```powershell
cd D:\ClashNova-Android
$env:JAVA_HOME      = 'D:\claw_space\quant\appdas\android-toolchain\jdk'
$env:ANDROID_HOME   = 'D:\claw_space\quant\appdas\android-toolchain\sdk'
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
$env:GRADLE_USER_HOME = 'D:\ClashNova-Android\.gradle-home'   # 见下方说明
.\gradlew.bat assembleDebug --console=plain
```

- 产物：`app\build\outputs\apk\debug\app-debug.apk`（debug 签名，可直接安装测试）。
- 本机全局 Gradle 缓存 `C:\Users\ZTAKF\.gradle\caches\jars-9` 已损坏（缺 `bcprov-jdk15on-1.67.jar`），因此本工程把 `GRADLE_USER_HOME` 指向项目内独立缓存 `.gradle-home`（已备好 wrapper 分发包与 AGP 依赖，已 `.gitignore`）。在缓存正常的机器上可以去掉这一行。
- `local.properties` 里的 `sdk.dir` 指向本机 Android SDK，不入库。

### 核心 `libmihomo.so` 自编译

官方 mihomo release 只提供非 CMFA 的 Android 二进制，普通应用创建 TUN 时会因读取 `/data/system/packages.xml` 无权限而失败（日志 `Start TUN listening error: ... read packages list ...`，随后 `tun.enable=false`）。因此本工程用官方 v1.19.33 源码加 `patches/` 里的补丁自编译核心：

1. 下载源码 <https://github.com/MetaCubeX/mihomo/archive/refs/tags/v1.19.33.zip> 并解压，在源码根目录执行 `git apply patches/mihomo-v1.19.33-android-skip-package-rules.patch`（或 `patch -p1 < ...`）。
2. 准备 Go（本机 1.25.4）与 Android NDK（本机 `ndk;29.0.14206865`，clang 位于 `toolchains/llvm/prebuilt/windows-x86_64/bin`）。
3. 按 ABI 编译并复制到 `app/src/main/jniLibs/<abi>/libmihomo.so`：

```powershell
$ndkBin = '<NDK>\toolchains\llvm\prebuilt\windows-x86_64\bin'
$ld = "-s -w -X 'github.com/metacubex/mihomo/constant.Version=v1.19.33-nova' -buildid="
$env:GOOS = 'android'; $env:CGO_ENABLED = '1'; $env:GOTOOLCHAIN = 'local'; $env:GOFLAGS = '-mod=mod'

# arm64-v8a
$env:GOARCH = 'arm64'; $env:GOARM = ''; $env:CC = "$ndkBin\aarch64-linux-android34-clang.cmd"
go build -tags "with_gvisor" -trimpath -ldflags $ld -o ..\libmihomo.so .
# armeabi-v7a：GOARCH=arm、GOARM=7、CC="$ndkBin\armv7a-linux-androideabi34-clang.cmd"
# x86_64：GOARCH=amd64、GOARM=''、CC="$ndkBin\x86_64-linux-android34-clang.cmd"
```

构建标签与官方一致（`with_gvisor`、`CGO_ENABLED=1`），动态依赖只有 `liblog.so`、`libdl.so`、`libc.so`。

## 安装与真机验证清单

```powershell
adb install -r D:\ClashNova-Android\app\build\outputs\apk\debug\app-debug.apk
adb logcat -s NovaController NovaService NovaHttp NovaWeb
```

1. 首次打开：界面布局、深色/浅色主题、添加订阅或粘贴 YAML、用量解析。
2. 点击连接：出现系统 VPN 授权弹窗；同意后状态变为已连接，通知栏常驻通知带「断开 VPN」。
3. 实际代理：浏览器查询出口 IP 应为所选节点；切换节点、切换规则/全局/直连模式后生效。
4. 节点测速、自建策略组（`groups.*`）、日志页滚动刷新。
5. 从应用内、通知栏动作、系统设置三种方式断开：核心进程退出、VPN 关闭、状态复原。
6. 重启核心（`core.restart`）与修改设置触发的自动重载：应能重新申请并建立 VPN（这里专门修过旧服务未销毁就被复用的竞态）。
7. 开启自动连接后杀掉应用再打开：应自动连接。
8. 若连接失败，界面会显示错误（如「核心未启用 VPN 接管：<核心错误原因>」「等待 mihomo 核心就绪超时」），结合 `adb logcat` 与 `filesDir/data/runtime/core.log` 排查。

## 已知限制

- 仅有 debug 构建；正式发布需要自己的 keystore、release 签名与（可选的）R8 规则。
- 桌面版功能里系统代理、局域网共享在 Android 上不可用，已在界面隐藏或返回明确提示；应用内更新自 `v1.0.6` 起支持，但 `v1.0.5` 及更早版本需要手动安装一次 `v1.0.6`（或直接安装 `v1.0.7`）后才能使用应用内更新。
- 首次启动在 Android 13+ 会请求通知权限（用于显示 VPN 状态通知）。
- 三种 ABI 的 `libmihomo.so` 全部打在一个 APK 里所以体积较大，如需可分 ABI 拆包。
- 端到端代理转发、物理网络绑定、IPv6 / DNS 回退、通知栏网速显示、应用内更新的系统安装器流程与 `v1.0.3`-`v1.0.11` 界面改版的真机观感尚未由开发者真机验证（`v1.0.0` / `v1.0.1` 的问题来自真机反馈，`v1.0.2` 的核心修复与后续界面 / 开关改版待真机确认）。fd 继承式 tun 交接依赖 Android `ProcessBuilder` 对 `Redirect.INHERIT` 的实现（AOSP 源码中 `std_fds[2] = 2`，子进程沿用父进程当时的 fd 2，即被 `dup2` 成 tun 的 fd）。
- 订阅 YAML 中的代理提供方、健康检查和策略组测速 URL 会按用户配置发起网络请求。当前实现限制协议和明显的本地地址，但域名解析后的私网地址仍依赖系统网络解析结果。请只导入可信订阅，内网订阅需要额外审查。
- `v1.0.8` 默认的 `direct-nameserver` 不跟随订阅的 `nameserver-policy`；如果依赖 `nameserver-policy` 解析内网域名，可在订阅 `dns` 中设置 `direct-nameserver-follow-policy: true` 或自定义 `direct-nameserver`。

## 依赖与许可

- mihomo（Clash.Meta）v1.19.33 源码自编译 Android 二进制（含 `patches/` 中的一处补丁），GPL-3.0。
- SnakeYAML 2.2，Apache-2.0。
- 界面与文档资源来自同仓库的桌面版；许可与第三方声明见 `LICENSE`、`THIRD-PARTY-NOTICES.md`。
