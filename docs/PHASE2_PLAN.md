# AirBoard-Collab Phase 2 计划（PC 发起端）

> 定位：本文档是 Phase 2 的任务拆分与实施记录（批次 1 起逐步落地 desktopMain 实现，UI/托盘/打包在后续批次补齐；协议与浏览器端保持零改动）。
> 架构决策与复用边界见 `docs/ARCHITECTURE.md` 第 9 节；验收标准见 `README.md` 第 10 节（P2-1..P2-4）与 `docs/DEVICE_TEST_CHECKLIST.md` 第 6.1 节。
> 技术路线已定：继续使用现有 Compose Multiplatform Desktop，**不引入 Electron / Tauri**；协议与浏览器端**零改动**。

---

## 1. 范围与原则

- 复用 `composeApp` 的 `desktop` target 与 `commonMain` 全量业务代码；只补齐桌面平台差异（多屏、DPI、权限提示、托盘、打包）。
- 不修改 `protocol/PROTOCOL.md` 的现有消息/错误码/关闭码/页面令牌语义，不提升 `protocolVersion`。
- 不修改 `web/www/index.html` 的 PC 专属逻辑；浏览器端不感知发起端是 Android 还是 PC。
- 不引入公网服务、遥测、新 SDK；采集必须由用户主动点击「开始共享」触发（桌面端无系统授权弹窗，需在 UI 文案说明）。
- 不创建 `local.properties`、不生成签名文件、不引入 Release 签名配置、不上传安装包。

---

## 2. 验收项与实现任务清单

> 每一项一行；“依赖的 Phase 1 组件”列出的均为当前仓库已存在并可编译运行的实现。

| 验收项 | 实现任务（每项一行） | 依赖的 Phase 1 组件 | 备注 / 验收方式 |
| --- | --- | --- | --- |
| **P2-1** PC 发起端启动后展示局域网 IP、端口与配对码 | P2-1.1 Desktop 窗口接入 `App()` 与 `AirBoardRuntime`，确认首页真实状态绑定（IP/实际端口/6 位配对码/在线数/服务状态） | `commonMain/App.kt`、`host/AirBoardController.kt`、`host/AirBoardRuntime.kt`、`platform/LocalNetworkInfo.desktop.kt`、`server/ServerContract.kt` | 对照 README 第 10 节第 1 条；桌面直接运行验证 |
| | P2-1.2 桌面端“开始共享/停止共享”交互与平台说明（无系统授权弹窗，点击即采集；失败提示可执行） | `host/SharingHost.kt`、`desktopMain/host/SharingHost.desktop.kt`、`App.kt` 提示条、`capture/ScreenCapture.desktop.kt` | 文案与提示条复用现有 `notice` 通道 |
| | P2-1.3 打包配置对齐（`packageVersion` 与 `APP_VERSION` 一致、应用名/图标/窗口标题），验证本机可运行产物；不签名不上传 | `composeApp/build.gradle.kts`（`compose.desktop.application`）、`desktopMain/Main.kt`、`core/AppConfig.kt` | 仅本机校验；不建 Release 配置；批次 4 已完成（见 2.5 节） |
| **P2-2** 同 Wi-Fi 浏览器访问 PC 端并看到 PC 桌面实时画面 | P2-2.1 多屏枚举与目标屏选择（屏幕列表、默认主屏、记住选择并注入采集宿主） | `desktopMain/capture/ScreenCapture.desktop.kt`、`desktopMain/host/SharingHost.desktop.kt`（多屏注释占位）、`platform/LocalNetworkInfo.desktop.kt` | 依赖 Phase 1 的 `DesktopScreenCapture` / `DesktopSharingHost` 骨架 |
| | P2-2.2 DPI / 缩放适配与采集矩形计算（目标屏逻辑/物理边界、缩放比），编码仍保持最长边 ≤ 960 与原始宽高比 | `capture/ScreenCapture.desktop.kt`、`capture/FrameEncoder.desktop.kt`、`core/AppConfig.kt`（`MAX_FRAME_LONG_EDGE`/`JPEG_QUALITY`）、`App.kt` 预览比例 | 对应检查清单 5 节与 3.3 节 |
| | P2-2.3 macOS 屏幕录制权限检测/引导与 Windows 防火墙“允许专用网络”提示 | `desktopMain/host/SharingHost.desktop.kt`、`host/AirBoardController.kt`（`notice`）、`App.kt` | 未授权/被拒绝时明确失败，不静默采集；策略见 2.1（不主动检测权限，仅失败文案引导） |
| | P2-2.4 托盘常驻（关闭到托盘、托盘菜单开始/停止共享/显示窗口/退出），共享中保持服务与窗口最小化 | `desktopMain/Main.kt`、`desktopMain/tray/DesktopTray.kt`、`AirBoardController.stopSharing` | 仅桌面入口与宿主桥接，不改 `commonMain` 协议逻辑；批次 3 已完成（见 2.4 节） |
| | P2-2.5 画面链路验收：真实服务 `/`、`/frame.jpg?token=…`、`/status` 与页面令牌 403/503/200 行为在 Desktop target 下保持一致 | `server/KtorAirBoardServer.kt`、`server/FrameTokenStore.kt`、`composeApp/build.gradle.kts`（`generateWebAssets`）、`web/www/index.html` | 复用现有 `desktopTest` 集成断言思路 |
| **P2-3** 浏览器标注能回传到 PC 发起端并渲染 | P2-3.1 校验桌面端 `AnnotationPreviewCard` 的坐标归一化、线宽缩放、箭头与橡皮擦语义与浏览器一致 | `commonMain/App.kt`（`AnnotationPreviewCard`/`drawBoardStroke`）、`core/StrokeStore.kt`、`server/KtorAirBoardServer.kt` | 与 Android 共用同一 Canvas 代码，无需协议改动 |
| | P2-3.2 托盘/最小化/窗口隐藏期间保持 WS 服务与标注状态流订阅，恢复窗口后画布一致 | `host/AirBoardRuntime.kt`（进程级作用域）、`host/AirBoardController.kt`、`server/KtorAirBoardServer.kt`（`strokes` 状态流） | 注意窗口隐藏不销毁 `AirBoardRuntime` |
| | P2-3.3 标注回传回归：基础 8 项 + `--edges` 6 项在 PC 端直跑通过，保留门控自动化用例 | `server/KtorAirBoardServer.kt`、`server/FrameTokenStore.kt`、`desktopTest/server/*`、`protocol/relay-regression.js`（`--edges`） | 运行方式见 `docs/DEVICE_TEST_CHECKLIST.md` 顶部 |
| | P2-3.4 桌面全屏透明置顶批注层评估（可选，明确延后 Phase 3，不作为 Phase 2 验收阻塞项） | `commonMain/App.kt` 现有应用内 Canvas 语义 | 不在 Phase 2 写悬浮层实现 |
| **P2-4** Android 与 PC 发起端切换时，浏览器接收端协议与页面无需改动 | P2-4.1 零改动检查：`protocol/PROTOCOL.md`、`web/www/index.html`、`protocol/relay-regression.js` 无 PC 专属分支/协议字段 | `protocol/PROTOCOL.md`、`web/www/index.html`、`protocol/relay-regression.js`、`composeApp/build.gradle.kts`（`generateWebAssets`） | 代码评审 + `node --check` 构建期校验 |
| | P2-4.2 双端交叉验证：同一浏览器页面、同一配对流程、同一回归脚本分别连接 Android 与 Desktop 端 | `server/KtorAirBoardServer.kt`、`server/FrameTokenStore.kt`、`protocol/relay-regression.js`、`docs/DEVICE_TEST_CHECKLIST.md` 第 3、4、6 节 | 对应清单 6.1 的 P2-1..P2-4 记录表 |
| | P2-4.3 端到端人工回归：PC 端 + 同 Wi-Fi 任意浏览器看到桌面、浏览器绘制回传 PC 端渲染、旋转/缩放窗口后标注对齐 | `commonMain/App.kt`、`desktopMain/capture/*`、`desktopMain/host/SharingHost.desktop.kt` | 需人工按清单第 6 节记录 |

### 2.1 批次 1 完成情况：Desktop 采集宿主能力（P2-2.1 / P2-2.2 / P2-2.3 的宿主部分）

> 本批只改 `desktopMain`、`desktopTest` 与本计划文档；UI 入口（屏幕选择下拉、平台文案展示）在批次 2 接入。

- [x] 多屏枚举：`DesktopScreenInfo(id / bounds / scaleX / scaleY / isPrimary)` + `DesktopSharingHost.listScreens()`；headless 返回空列表
- [x] 多屏选择：`chooseScreen(screenId)`，默认主屏；非法 id 返回 `ScreenChoiceResult.Failure("未找到屏幕：…")`；共享中调用返回 `Failure("共享中不能切换屏幕，请先停止共享")` 且不改变当前选择
- [x] DPI 读取：屏幕枚举读取目标屏 `GraphicsConfiguration.defaultTransform.scaleX / scaleY`（desktopTest 断言 > 0）
- [x] DPI 采集：`DesktopScreenCapture.startForScreen(screenId)` 按目标屏 `bounds × scale` 计算期望物理像素尺寸，使用 `Robot.createMultiResolutionScreenCapture` 取原生分辨率变体（Retina 2x 得到物理像素而非逻辑像素）
- [x] 编码约束复核（已有，无需修改）：`DesktopFrameEncoder` 已按 `min(1.0, maxLongEdge / 最长边)` 缩放，最长边 ≤ 960、质量 65，Retina 帧不会被放大到 1920×1080 以上
- [x] headless 失败路径：`listScreens()` 返回空；`requestScreenCapture()` 返回 `CaptureStartResult.Failure("headless environment：…")`，不抛未捕获异常
- [x] macOS 权限引导（仅文案）：**不主动检测权限**（纯 JDK 无法调用 `CGPreflightScreenCaptureAccess`）；采集失败信息附加 `DesktopGuidance.MACOS_SCREEN_RECORDING_HINT`（“macOS 需在 系统设置 > 隐私与安全性 > 屏幕录制 中为本应用授权后重启应用”）；不做系统设置自动跳转；首页展示该文案在批次 2 接入
- [x] Windows 防火墙提示（仅文案常量）：`DesktopGuidance.WINDOWS_FIREWALL_HINT`（“如浏览器无法访问，请允许 Windows 防火墙的专用网络访问”）；首次共享成功后展示一次在批次 2 接入
- [x] Linux：不额外处理（headless 或无托盘环境按失败/降级路径处理）
- [x] 屏幕选择下拉 UI（批次 2）：`desktopMain/host/PlatformSharingControls.desktop.kt` 的 `PlatformScreenSelector`，位于状态卡片上方（“开始共享”按钮之前）；文案格式 `屏幕 N（主屏 / 1920×1080 @2x）`；共享中禁用并显示“共享中不能切换屏幕，请先停止共享”；选择失败在控件下方以提示条展示 Failure 文案（可关闭）；Android 为空实现（`commonMain` 仅新增 expect 声明，无平台判断）
- [x] macOS 引导文案展示（批次 2）：`PlatformSharingHints` 在 macOS 未共享时于状态卡片下方展示 `DesktopGuidance.MACOS_SCREEN_RECORDING_HINT`（仅文案，不阻塞按钮，不做自动跳转）；共享失败时控制器提示条原样展示批次 1 已附带的引导
- [x] Windows 首次共享提示条（批次 2）：首次共享成功后展示一次 `DesktopGuidance.WINDOWS_FIREWALL_HINT`，带“知道了”关闭按钮；一次性状态由进程内 `DesktopHintMemory` + `FirewallHintState` 维护，不持久化
- [x] 停止共享入口（复用现有绑定，批次 2）：共享中显示“停止共享”，与“开始共享”互斥；实际端口、IP、配对码、在线客户端数沿用现有 `ServerStatus` 绑定
- [x] 共享中关闭窗口确认（批次 2）：`desktopMain/Main.kt` 的 `Window.onCloseRequest` 在共享中弹出“关闭窗口将停止共享，确定退出？”，确认后先停止共享再退出，取消保持窗口
- [x] 托盘常驻与最小化到托盘（批次 3）：JDK `SystemTray` 托盘图标与菜单（显示主窗口 / 停止共享 / 退出）、双击图标显示窗口、共享中关窗三选项（最小化到托盘 / 停止共享并退出 / 取消），托盘不可用时降级为两选项；详见 2.4 节
- [x] 打包分发（批次 4）：版本号统一为 `AppConfig.APP_VERSION = 0.1.0` 单一来源；Compose `nativeDistributions` 配置应用名/标识/图标/模块；新增 `packageDistribution`（当前 OS 安装包）与 `packagePortable`（免安装 zip）；详见 2.5 节

### 2.2 P2-2 验收清单（人工 / 现场）

- [ ] PC 端点击「开始共享」后，同 Wi-Fi 浏览器访问 `http://<PC-IP>:<端口>` 可看到所选屏幕的实时画面
- [ ] 多屏：选择第二块屏幕后重新开始共享，浏览器画面切换到该屏幕；共享中切换被拒绝且提示明确
- [ ] HiDPI：Retina / 125%–200% 缩放下画面比例正确、无裁切/拉伸；`/status` 的 `frameWidth × frameHeight` 最长边 ≤ 960
- [ ] **如浏览器无法访问，检查 Windows 防火墙是否允许专用网络访问**（对应 `DesktopGuidance.WINDOWS_FIREWALL_HINT` 提示文案）
- [ ] macOS 未授权屏幕录制时，开始共享返回失败并显示“系统设置 > 隐私与安全性 > 屏幕录制”引导；授权并重启应用后正常
- [ ] 无图形环境（headless）启动共享返回明确失败原因（`headless environment`），不崩溃
- [ ] 共享中点击窗口关闭按钮弹出三选项对话框（最小化到托盘 / 停止共享并退出 / 取消）；选择最小化后任务栏不显示窗口，托盘图标仍在、服务与采集继续；托盘“显示主窗口”可恢复窗口；选“取消”保持共享；托盘不可用时仅显示两选项
- [ ] 托盘菜单“显示主窗口 / 停止共享 / 退出”可用；双击托盘图标恢复窗口；托盘“停止共享”后若窗口隐藏会自动显示主窗口并提示“已停止共享”；托盘“退出”在共享中先停止共享再退出
- [ ] 画面链路：`/`、`/frame.jpg?token=…`、`/status` 行为与 Android 发起端一致（403/503/200）

### 2.3 批次 2 完成情况：桌面 UI 接入（屏幕选择 + 权限文案 + 停止入口）

- [x] 平台 UI 隔离：`commonMain/host/PlatformSharingControls.kt` 定义 `PlatformScreenSelector` / `PlatformSharingHints` 两个 expect composable；`desktopMain/.../PlatformSharingControls.desktop.kt` 实现，`androidMain/.../PlatformSharingControls.android.kt` 为空实现；commonMain 无平台名判断、无 JDK/AWT 类型
- [x] 桌面宿主单例：`DesktopSharingHost.shared` 作为 `rememberSharingHost()` 的返回实例，保证首页“开始共享”、屏幕选择与关闭确认操作同一宿主
- [x] 屏幕选择下拉：显示逻辑宽高与 `@scale`；共享中/启动停止中禁用并显示提示；选择失败显示 Failure 文案提示条；无屏幕（headless）时不显示
- [x] 平台文案：macOS 未共享时显示屏幕录制引导；Windows 首次共享成功后显示防火墙提示一次并可“知道了”关闭；Linux/其他不显示
- [x] 停止共享与关闭确认：复用 `AirBoardController.stopSharing`、现有状态卡片；窗口关闭仅在共享中（Running/Starting/busy）弹确认框
- [x] 测试（desktopTest）：`DesktopUiStateTest` 4 项（屏幕文案映射、共享中禁用与提示、Windows 提示一次性状态机、非 Windows 不触发）

### 2.4 批次 3 完成情况：托盘与最小化策略（P2-2.4）

> 只改 `desktopMain`、`desktopTest` 与文档；不修改 `commonMain`、协议、页面、回归脚本、`KtorAirBoardServer`、`AirBoardController`；不引入新依赖（`SystemTray`/`BufferedImage` 均为 JDK 自带）。

- [x] 托盘图标：`desktopMain/tray/DesktopTray.kt` 的 `createTrayIconImage()` 用 `BufferedImage` + `Graphics2D` 绘制 32×32 图标（深色圆角底 + 品牌橙圆角内块 + 白色“A”），不新增二进制资源文件
- [x] 托盘菜单：`DesktopTrayController.install()` 通过 JDK `SystemTray` 注册 `TrayIcon` 与 `PopupMenu`，菜单项为“显示主窗口 / 停止共享 / 退出”；“停止共享”仅在共享中可用（`updateSharing` 随共享状态更新）；双击托盘图标等同“显示主窗口”
- [x] 托盘行为：`显示主窗口` 恢复并置前窗口（已显示则仅置前，不重复创建窗口）；`停止共享` 停止采集与本地服务，若窗口隐藏则自动显示主窗口并展示“已停止共享”临时提示；`退出` 共享中先停止共享再退出，未共享直接退出
- [x] 共享中关窗三选项：`Main.kt` 的 `CloseChoice` / `CloseAction` / `decideCloseAction()` / `closeDialogChoices()`：托盘可用时“最小化到托盘（默认主按钮）/ 停止共享并退出 / 取消”，托盘不可用时退化为“停止共享并退出 / 取消”
- [x] 最小化到托盘：`ComposeWindow.isVisible = false` 隐藏窗口（任务栏不显示），Composition 与 `AirBoardRuntime` 不销毁，本地服务与采集继续运行
- [x] 托盘不可用降级：`SystemTray.isSupported() == false`、headless 或注册抛异常时不注册托盘、记录一条日志并返回 false；关窗行为退回批次 2 的两选项逻辑
- [x] 测试（desktopTest）：`DesktopTrayTest` 5 项（关窗决策四种组合、托盘菜单可用性随共享状态变化、托盘不可用降级、注册异常降级、图标绘制尺寸/不透明）
- [x] 已知差异（仍待人工确认）：macOS 会把托盘图标自适应为单色模板图标，且部分版本上点击图标显示菜单、双击事件不保证触发；Windows/Linux 显示原色图标，双击恢复窗口；GNOME 等无 AppIndicator 扩展的 Linux 桌面可能不支持托盘，此时自动降级为两选项关窗
- [x] 使用约束说明：最小化到托盘后服务与采集继续运行；应用退出需通过托盘菜单“退出”或关窗选“停止共享并退出”；直接结束进程不会执行停止逻辑

### 2.5 批次 4 完成情况：打包分发（P2-1.3）

> 只改 `composeApp/build.gradle.kts`、文档；不修改 `commonMain`、协议、页面、回归脚本、`KtorAirBoardServer`、`AirBoardController`、桌面托盘逻辑；不引入新依赖（jpackage / ImageIO / Graphics2D 均为 JDK 自带）；不签名、不公证、不创建 Release、不上传产物。

**版本号统一（单一来源：`commonMain/core/AppConfig.kt` 的 `APP_VERSION`）**

| 位置 | 修正前 | 修正后 |
| --- | --- | --- |
| `commonMain/core/AppConfig.kt` `APP_VERSION` | `0.1.0` | `0.1.0`（未改，作为唯一来源） |
| `composeApp/build.gradle.kts` `nativeDistributions.packageVersion` | `1.0.0`（硬编码） | 构建期读取 `APP_VERSION` → `0.1.0`；并校验 `MAJOR.MINOR.PATCH` 纯数字格式（不符合则构建配置失败） |
| `composeApp/build.gradle.kts` Android `defaultConfig.versionName` | `0.1.0`（硬编码） | `appVersion`（同源，避免双写） |
| Compose `macOS.packageVersion` / `packageBuildVersion` | 继承 `1.0.0` | `APP_VERSION` 主版本 ≥ 1 时同源；当前 `0.1.0` 主版本为 0，因 Compose 1.7.3 `MacVersionChecker` 要求 `MAJOR > 0`，macOS 包版本固定使用 `1.0.0`（仅在 macOS 产物生效，见已知限制） |

**打包配置（Compose `nativeDistributions` 原生方案）**

- [x] 应用名 `AirBoard`（`description` 含“AirBoard 同屏批注”）；包标识与 Android 一致：`macOS.bundleID = com.hpu.airboard`、`linux.packageName = com.hpu.airboard`；Windows 使用 `upgradeUuid` 固定升级标识
- [x] 图标：新增 Gradle 任务 `generatePackagingIcons`，用 JDK `BufferedImage` + `Graphics2D` + `ImageIO` 生成 512×512 PNG（Linux）、多尺寸 32 位 BGRA DIB ICO（Windows，16/32/48/256）、PNG 载荷 ICNS（macOS，16/32/128/256/512），输出 `composeApp/build/generated/packaging/icons/`，由 `windows/macOS/linux.iconFile` 引用；不引入新依赖、不新增二进制资源文件
- [x] 运行时模块：保留 Compose 默认模块，按 `suggestRuntimeModules` 结果补充 `java.instrument`、`java.management`、`jdk.unsupported`，并补充 Ktor CIO 网络解析可能用到的 `java.naming`
- [x] 任务：
  - `packageDistribution`：按当前 OS 自动依赖 `packageMsi`（Windows）/ `packageDmg`（macOS）/ `packageDeb`（Linux）；其他平台不执行并报错说明；`packageMsi`/`packageDmg`/`packageDeb` 由 Compose 插件按 OS 兼容性禁用非当前平台格式
  - `packagePortable`：依赖 `createDistributable`（jpackage `app-image`），压缩为 Gradle `Zip` 便携包，不依赖 WiX；输出目录 `composeApp/build/compose/binaries/main/portable/`
  - 所有 jpackage 任务依赖 `generatePackagingIcons` 并在执行前校验 JDK 21 + `jpackage`；Windows `packageMsi`/`packageExe` 额外检查 `WIX_PATH` / 离线 WiX 缓存，缺失时给出清晰错误（可用 `-Pairboard.allowWixDownload=true` 允许 Compose 联网下载 WiX 3.11）
  - 默认设置 `compose.desktop.application.downloadWix=false` 避免离线/无法访问 GitHub 时在配置阶段卡住；Compose 1.7.3 在 Windows 上对 `app-image` 也会读取 `wixToolsetDir`，已指向空目录（仅拼 PATH），不伪造 MSI/EXE 能力
- [x] 打包产物不入库：`.gitignore` 已忽略 `*.zip`、`*.msi`、`*.exe`、`*.dmg`、`*.deb`、`*.rpm` 与 `**/build/`
- [x] Web 资源确认：`WebAssets.kt` 已编译进 `composeApp-desktop-*.jar`；对打包后的 jar 校验存在 `com/hpu/airboard/server/WebAssets.class` 且包含 `__AIRBOARD_FRAME_TOKEN__` 与 `<!DOCTYPE html>` 字符串，运行时无需外部 `web/www/index.html`
- [x] 托盘图标确认：图标由 `DesktopTray.createTrayIconImage()` 在代码中绘制，不依赖打包资源路径

**本机（Windows 11 + JDK 21.0.6 + 无 WiX + 无法访问 GitHub）实测结果**

- `packagePortable`：**成功**。产物 `composeApp/build/compose/binaries/main/portable/AirBoard-0.1.0-windows-x64.zip`（67,055,210 字节）；app-image 目录 `composeApp/build/compose/binaries/main/app/AirBoard/`（约 133 MB，含 `AirBoard.exe`、`app/` 63 个 jar、`runtime/` JDK 21 精简运行时，`runtime/release` 含 `java.instrument/java.management/jdk.unsupported/java.naming` 等模块）
- `packageDistribution`（Windows → `packageMsi`）：**失败但给出清晰前置错误**。原因：本机未安装 WiX Toolset 3.x 且无法访问 GitHub 自动下载；错误信息提示安装 WiX 并设置 `WIX_PATH`、离线放置 `wix311-binaries.zip` 到 `D:/Android/GradleUserHome/compose-jb/wix311.zip`、或改用 `packagePortable`。未生成 `.msi/.exe` 安装包
- 安装/运行方式（便携包）：解压 `AirBoard-0.1.0-windows-x64.zip`，运行 `AirBoard/AirBoard.exe`；如自行生成 MSI：`AirBoard-0.1.0.msi` 双击安装
- 已知限制：所有产物均**未签名、未公证**；Windows 首次运行可能出现 SmartScreen“未知发布者”提示；macOS 未公证需在“隐私与安全性”中允许打开；Linux 需要桌面环境（托盘在 GNOME 上需 AppIndicator 扩展）；便携包仅对当前 OS/架构有效（非交叉编译）；macOS 包版本当前为 1.0.0（见上表 Compose 校验限制）；WiX 需自行安装或允许联网下载；不提供预编译安装包下载；本机未在打包后的 GUI 中人工点击验证屏幕选择/浏览器画面（待按检查清单人工验收）

---

## 3. 建议实施顺序

1. **P2-1**：先确认 Desktop 窗口/首页/启动共享全链路可运行（当前 `Main.kt` 已调用 `App()`，重点是桌面端交互与打包配置）；
2. **P2-2**：补齐多屏、DPI、权限提示、托盘与打包分发（主要改动集中在 `desktopMain` 与 `Main.kt`）；
3. **P2-3**：验证标注回传与托盘/最小化保活，跑基础回归 + `--edges`；
4. **P2-4**：按 `docs/DEVICE_TEST_CHECKLIST.md` 第 6 节 P2-1..P2-4 做 Android/PC 交叉人工验收。

---

## 4. Phase 2 启动前置条件

| 类型 | 条件 | 说明 |
| --- | --- | --- |
| **可直接开始（不依赖真机人工验收）** | P2-1 / P2-2 中所有 `desktopMain` 改动、多屏与 DPI 采集、托盘与打包配置、`desktopTest` 补充 | Phase 1 的共享协议、服务、控制器、页面嵌入、Desktop 采集/编码骨架均已就绪；`desktopTest` 43 项与回归脚本（基础 8 项 + `--edges` 6 项）已通过，可直接在此基础上迭代 |
| **需 Phase 1 真机验收通过后再作为发布门槛** | Android 端录屏授权/前台服务通知（A1、A2、A5）、多浏览器互看与重连（A3、A4、A6、A7） | 不影响 Desktop 开发与本地自测；但 P2-4“Android/PC 切换零改动”需要 Android 端真机行为稳定后，才能在真机上做双端交叉确认 |
| **需真机/真实浏览器环境（现场人工）** | PC 端 + 同 Wi-Fi 浏览器画面验收（P2-2）、标注回传 PC 渲染（P2-3）、macOS 权限弹窗/Windows 防火墙实际弹窗（P2-2.3） | 本机无真机/无多浏览器环境；按 `docs/DEVICE_TEST_CHECKLIST.md` 第 6 节记录结果 |
| **需明确的非功能前置** | 不新增权限（桌面端无 Manifest 权限）、不加新 SDK、不引入 Electron/Tauri、不修改协议与浏览器页面、不上传安装包 | 任何偏离需先更新 `docs/ARCHITECTURE.md` 第 9 节与 `protocol/PROTOCOL.md` 并评审 |

---

## 5. 风险与待确认项（启动前）

| 风险/待确认 | 影响 | 建议 |
| --- | --- | --- |
| macOS 屏幕录制权限无法在应用内静默申请 | 首次采集可能返回黑屏/空帧 | 策略：**不主动检测权限**（纯 JDK 无法调用 `CGPreflightScreenCaptureAccess`）；采集失败信息附带“macOS 需在 系统设置 > 隐私与安全性 > 屏幕录制 中为本应用授权后重启应用”（`DesktopGuidance.MACOS_SCREEN_RECORDING_HINT`）；首页在 macOS 展示同一文案（批次 2）；不做系统设置自动跳转 |
| Windows 防火墙首次监听弹窗因系统/网络配置而异 | 浏览器无法访问实际端口 | 首页在未监听到可达地址或提示条中说明“允许专用网络”；沿用 8080..8099 端口避让 |
| 多屏 + HiDPI 组合下 `Robot` 采集坐标/缩放差异 | 画面裁切或拉伸 | 以目标屏 `GraphicsConfiguration` 边界为准，编码前校验宽高比与最长边 ≤ 960 |
| ~~`packageVersion = "1.0.0"` 与 `APP_VERSION = "0.1.0"` 不一致~~（批次 4 已修正） | 分发包版本号与 `/status` 不一致 | 已统一：`build.gradle.kts` 读取 `AppConfig.APP_VERSION` 作为 `packageVersion` 与 Android `versionName` 唯一来源（当前 0.1.0）；macOS 因 Compose 1.7.3 `MacVersionChecker` 要求主版本 > 0，暂用 1.0.0（详见 2.5 节） |
| 托盘实现依赖桌面系统能力（AWT `SystemTray`/Compose Desktop 托盘） | 部分 Linux 桌面环境无托盘 | 批次 3 已用 JDK `SystemTray` 实现并优雅降级：托盘不可用时关闭窗口退化为“停止共享并退出 / 取消”两选项，核心共享流程不阻塞；macOS 模板图标与双击差异、GNOME 需扩展见 2.4 节 |
