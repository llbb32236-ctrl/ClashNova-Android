# Clash Nova · Android

Clash Nova 桌面版（`D:\ClashNova`）的 Android 原生姊妹项目：独立工程、独立包名
`io.github.llbb32236ctrl.clashnova`，桌面版不做任何改动。

界面层直接复用桌面版的 `app/page/*`（HTML/CSS/JS 仅做 Android 适配），
核心使用 mihomo 官方 Android 二进制，流量接管由 Android 自己的 `VpnService` 完成，
用来替代 Windows 版的系统代理 / TUN（`native/Network.cs`）。

## 下载安装

- 发布页：[Releases · v1.0.1-debug](https://github.com/llbb32236-ctrl/ClashNova-Android/releases/tag/v1.0.1-debug)
- 直接下载 APK：[ClashNova-Android-1.0.1-debug.apk](https://github.com/llbb32236-ctrl/ClashNova-Android/releases/download/v1.0.1-debug/ClashNova-Android-1.0.1-debug.apk)（77 MB，debug 签名）
- SHA-256：`99c970084cf6bb975cb524da722d729e7fd606ce886ac0cffff0f39bfdd04aa0`

### 更新记录

- `v1.0.1`（versionCode 2）：修复 Android `org.json.toString()` 把 `/` 转义为 `\/`、导致 mihomo 的 YAML 解析器报 `yaml: found unknown escape character` 并退出（code=1）的问题；运行配置与 `/configs` 热重载载荷改用 `Json.stringify` 序列化。
- `v1.0.0`：首个测试版，存在上述启动问题，请勿使用。

## 当前状态

- `assembleDebug` 编译通过，产出 `app/build/outputs/apk/debug/app-debug.apk`（约 77 MB，含 arm64-v8a / armeabi-v7a / x86_64）。
- APK 已核对包含三个 ABI 的 `libmihomo.so`、`GeoSite.dat`、`geoip.metadb` 与全部页面资源。
- 核心二进制已确认带 `FileDescriptor json:"file-descriptor"` 字段，支持从继承的 fd 接管 tun。
- **尚未在真机或模拟器上运行验证**（开发机没有可用 Android 设备、CPU 虚拟化未开启），VPN 建立、实际代理转发与 WebView 交互需要装到真机确认。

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
| 应用内更新 | 支持 | 不支持，`updates.*` 返回「请通过 APK 安装更新」，更新按钮已隐藏 |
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
│     │  ├─ MainActivity.java          WebView 外壳 + VPN 授权回调
│     │  ├─ LocalServer.java           仅监听 127.0.0.1 的页面 / RPC 服务
│     │  ├─ NovaController.java        配置、核心生命周期、RPC 分发（对应 app.mjs / host.mjs）
│     │  ├─ NovaService.java           VpnService + 前台通知 + tun 建立
│     │  ├─ YamlConfig / Json / Groups / MihomoApi / Quota / Subscription / Targets / NovaError
│     ├─ jniLibs/{arm64-v8a,armeabi-v7a,x86_64}/libmihomo.so   mihomo v1.19.33 官方 Android 二进制
│     ├─ assets/data/{GeoSite.dat,geoip.metadb}
│     ├─ assets/page/*                 复用桌版界面资源 + android.css
│     └─ res/*                         strings / styles / 图标 / 通知图标 / backup_rules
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
4. `VpnService.Builder` 配置 `172.19.0.1/30`、`fdfe:dcba:9876::1/126`、路由 `0.0.0.0/0` 与 `::/0`、DNS `172.19.0.1`、MTU 9000，并 `addDisallowedApplication(本应用)` 让核心自身的出站流量绕过 tun，避免回环。
5. `establish()` 得到 `ParcelFileDescriptor` 后，控制器写入运行配置 `tun: { enable: true, stack: "gvisor", file-descriptor: 2, auto-route: false, dns-hijack: ["any:53", "tcp://any:53"] }`，再以 `libmihomo.so -d filesDir/data -f runtime/config.json` 启动核心子进程。
6. 由于 Android 的 `ProcessBuilder` 只能让子进程继承 0/1/2 号描述符，启动前会把父进程 stderr `Os.dup` 备份，再把 tun fd `Os.dup2(..., 2)`，以 `redirectError(INHERIT)` 启动后立刻恢复父进程 stderr；所以配置里的 `file-descriptor` 固定是 **2**（`CHILD_TUN_FD`），而不是父进程里的原始 fd 编号。
7. 核心 stdout 由 `pumpCoreOutput` 收集到内存环形日志（500 行）与 `core.log`；就绪后通过随机 controller 端口的 mihomo REST API 校验版本与 `tun.enable`，再回放保存的节点选择。
8. 停止 / 核心异常退出 / 系统或其他 VPN 收回权限（`onRevoke`）都会销毁核心进程、关闭 VPN、移除前台通知并更新状态。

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
8. 若连接失败，界面会显示错误（如「核心未启用 VPN 接管」「等待 mihomo 核心就绪超时」），结合 `adb logcat` 与 `filesDir/data/runtime/core.log` 排查。

## 已知限制

- 仅有 debug 构建；正式发布需要自己的 keystore、release 签名与（可选的）R8 规则。
- 桌面版功能里系统代理、局域网共享、应用内更新在 Android 上不可用，已在界面隐藏或返回明确提示。
- 首次启动在 Android 13+ 会请求通知权限（用于显示 VPN 状态通知）。
- 三种 ABI 的 `libmihomo.so` 全部打在一个 APK 里所以体积较大，如需可分 ABI 拆包。
- 目前没有在真实 Android 设备上跑过端到端流量；特别是 fd 继承式 tun 交接依赖 Android `ProcessBuilder` 对 `Redirect.INHERIT` 的行为，需要在至少一台 Android 8+ 真机上确认。

## 依赖与许可

- mihomo（Clash.Meta）v1.19.33 官方 Android 二进制，GPL-3.0。
- SnakeYAML 2.2，Apache-2.0。
- 界面与文档资源来自同仓库的桌面版；许可与第三方声明见 `LICENSE`、`THIRD-PARTY-NOTICES.md`。
