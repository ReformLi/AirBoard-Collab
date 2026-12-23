# AirBoard-Collab 架构设计

> 本文档描述目标架构与当前仓库的落地边界。Phase 1 收尾后，屏幕采集/编码、Ktor CIO 服务与 WS 会话、首页状态绑定与发起端标注 Canvas 均已接入真实实现（详见第 8 节与 `docs/PHASE1_ACCEPTANCE.md`）；涉及真机录屏授权与多浏览器联调的条目仍待人工验收。

---

## 1. 端角色与部署拓扑

```text
                      同一局域网（Wi-Fi / 热点），无需互联网
┌─────────────────────────────────────────────────────────────────────┐
│                         发起端 Host                                   │
│  ┌────────────────────────── composeApp/commonMain ───────────────┐  │
│  │ App(Compose UI) · AppConfig · PairingCode · StrokeStore        │  │
│  │ ProtocolModels · ScreenCapture/FrameEncoder/LocalNetworkInfo  │  │
│  │ 期望接口 · AirBoardServer 接口                                 │  │
│  └───────────────▲───────────────────────────────▲───────────────┘  │
│                  │ expect/actual                 │                   │
│  ┌───────────────┴───────────────┐  ┌────────────┴───────────────┐  │
│  │ Android 入口/采集/编码（Phase 1）│  │ Desktop JVM 入口/采集（Phase 2）│  │
│  └───────────────────────────────┘  └────────────────────────────┘  │
│                                                                      │
│  MediaProjection/桌面采集 → JPEG 编码 → 最新帧缓存 → HTTP /frame.jpg  │
│  Ktor Server(CIO)：HTTP / , /index.html , /frame.jpg , /status , /ws  │
│  StrokeStore 状态机 → WS 广播 → 本地 Canvas 标注渲染                  │
└───────────────────────────────┬─────────────────────────────────────┘
                                │ http://<Host-IP>:8080（默认，冲突自动避让）
          ┌─────────────────────┼─────────────────────┐
          ▼                     ▼                     ▼
   ┌─────────────┐       ┌─────────────┐       ┌─────────────┐
   │ 浏览器 A     │       │ 浏览器 B     │       │ 浏览器 C     │
   │ 观看 + 标注  │       │ 观看 + 标注  │       │ 观看 + 标注  │
   └─────────────┘       └─────────────┘       └─────────────┘
```

- **发起端**：唯一的数据源与状态权威。负责屏幕采集、JPEG 编码、HTTP/WS 服务、配对码校验、内存状态机与本地标注渲染。
- **浏览器接收端**：零安装，不区分发起端是 Android 还是 Desktop。仅通过同源 HTTP/WS 与发起端交互，不直接连接其他浏览器。
- **无公网组件**：没有信令服务器、TURN/STUN、CDN、统计或崩溃上报 SDK。数据只在局域网内流动。
- **部署形态**：单个发起端进程/App 内置所有服务与静态资源；手机开热点或与接收设备连接同一 Wi-Fi 均可。

---

## 2. Compose Multiplatform 模块划分

仓库采用单 Gradle 模块 `composeApp` + 单代码库双 target（`androidTarget` 与 `jvm("desktop")`）。浏览器页面与回归脚本不参与 Gradle 构建，由发起端在打包时内置/开发时直接读取。

```text
composeApp/src/
├─ commonMain/kotlin/com/hpu/airboard/
│  ├─ App.kt                     # Compose 首页：状态卡片/复制/标注开关/Canvas 标注预览
│  ├─ core/{AppConfig,PairingCode,StrokeStore}.kt
│  ├─ protocol/ProtocolModels.kt # kotlinx.serialization 消息模型、Stroke、ServerStatus、错误码
│  ├─ capture/{ScreenCapture,FrameEncoder}.kt  # expect 采集/编码接口与工厂
│  ├─ platform/{LocalNetworkInfo,PortProbe,PlatformClock}.kt  # expect 平台能力
│  ├─ server/{ServerContract,FrameTokenStore,KtorAirBoardServer}.kt  # 契约/令牌与限流/CIO 服务
│  └─ host/{SharingHost,AirBoardController,AirBoardRuntime}.kt  # 授权桥接口/共享编排/进程级组合根
├─ androidMain/
│  ├─ AndroidManifest.xml        # 权限、Application、MainActivity、mediaProjection 前台服务、图标
│  ├─ res/{drawable,values,mipmap-anydpi-v26}/  # 通知小图标、自适应图标、颜色与字符串
│  └─ kotlin/com/hpu/airboard/
│     ├─ MainActivity.kt / AirBoardApplication.kt
│     ├─ capture/{ScreenCapture.android,FrameEncoder.android}.kt  # MediaProjection+ImageReader / Bitmap JPEG
│     ├─ host/SharingHost.android.kt          # ActivityResult 授权桥 + 前台服务启动
│     ├─ service/ScreenCaptureService.kt      # mediaProjection 前台服务
│     ├─ platform/{LocalNetworkInfo,PortProbe,PlatformClock}.android.kt
│     └─ core/SecureRandom.android.kt
├─ desktopMain/kotlin/com/hpu/airboard/
│  ├─ Main.kt                    # application { Window { App() } }
│  ├─ capture/{ScreenCapture.desktop,FrameEncoder.desktop}.kt  # AWT Robot / ImageIO JPEG
│  ├─ host/{SharingHost,PlatformSharingControls,DesktopOverlayUi}.desktop.kt  # 共享宿主 / 置顶层入口与纯逻辑
│  ├─ overlay/{DesktopFloatingOverlay,DesktopOverlayView,DesktopOverlayToolbarView}.kt  # AWT 置顶层与工具栏
│  ├─ platform/{LocalNetworkInfo,PortProbe,PlatformClock}.desktop.kt
│  └─ core/SecureRandom.desktop.kt
├─ commonTest/kotlin/com/hpu/airboard/         # 协议编解码、PairingCode、StrokeStore、服务契约（33 项）
└─ desktopTest/kotlin/com/hpu/airboard/        # 集成/协议边界/悬浮层/置顶层测试（含共用 TestWsClient）
```

### 2.1 各 source set 职责

| Source set | 职责 | 禁止事项 |
| --- | --- | --- |
| `commonMain` | 协议模型与 JSON 配置、全局常量、配对码逻辑、`StrokeStore` 状态机、服务接口与帧缓存、Compose UI（`App`）、所有 `expect` 声明。只依赖 KMP 兼容库（Compose、Ktor Server 通用 API、serialization、coroutines）。 | 不引用 `android.*`、`java.*`、`javax.*` 或特定平台 GUI API。 |
| `androidMain` | `MainActivity`、`Application`、`AndroidManifest`、MediaProjection/ImageReader/Bitmap 实现、Android 网络安全信息、Android 专属权限与前台服务。 | 不复制协议/状态机逻辑；只实现 `actual` 与 Android 入口。 |
| `desktopMain` | 桌面 `main` 入口与窗口、桌面屏幕采集/JPEG 编码（Phase 1 已预实现，Phase 2 完善多屏/DPI/托盘）、JVM 网络信息与加密随机、PC 桌面置顶批注层（AWT `JWindow` + 自绘工具栏，Phase 3-3）。 | 不改动浏览器协议；PC 端必须复用同一 `web/www/index.html`。 |
| `commonTest` | 对纯 Kotlin 逻辑做无平台依赖测试；通过 `:composeApp:desktopTest` 在 JVM 上执行。 | 不依赖 Android 框架或真实网络。 |
| `desktopTest` | 真实监听本地端口的 Ktor 服务集成测试、协议边界测试、共用 WebSocket 测试客户端，以及按 `AIRBOARD_RUN_REGRESSION=1` 门控的回归脚本用例。 | 不依赖 Android 真机；默认不要求 Node（门控用例跳过）。 |

### 2.2 expect/actual 清单

| 能力 | commonMain 声明 | Android actual | Desktop actual | 当前状态 |
| --- | --- | --- | --- | --- |
| 屏幕采集 | `interface ScreenCapture`（`state: StateFlow<CaptureState>`、`suspend start()`、`suspend stop()`、`latestFrame()`）+ `expect fun createScreenCapture(): ScreenCapture` | `AndroidScreenCapture`：MediaProjection + VirtualDisplay + ImageReader(RGBA_8888)，由前台服务 `ScreenCaptureService` 持有；含系统停止回调与尺寸变化重建 | `DesktopScreenCapture`：AWT `Robot` 定时抓取主屏（headless 返回 Failure） | **已实现** |
| 平台图像 | `expect class PlatformImage` | 包装 `android.graphics.Bitmap` | 包装 `java.awt.image.BufferedImage` | **已实现** |
| JPEG 编码 | `interface FrameEncoder { fun encodeJpeg(image, quality = 80, maxLongEdge = 1280): EncodedJpeg? }` + `expect fun createFrameEncoder(): FrameEncoder` | `AndroidFrameEncoder`：最长边 ≤ 1280 等比缩放 + `Bitmap.compress(JPEG, quality)` | `DesktopFrameEncoder`：`Graphics2D` 双线性缩放 + `ImageIO` JPEG 写入（显式质量） | **已实现** |
| 变化检测 | `interface FrameChangeDetector { fun hasSignificantChange(previous: PlatformImage, current: PlatformImage): Boolean }` + `expect fun createFrameChangeDetector()`（`capture/FrameChangeDetector.kt`）；网格采样纯逻辑 `GridFrameChangeDetector`（commonMain） | `AndroidFrameChangeDetector`：`Bitmap.getPixel` 32×32 网格采样 | `DesktopFrameChangeDetector`：`BufferedImage.getRGB` 32×32 网格采样 | **已实现（Phase 3-2）** |
| 网络端口探测 | `expect fun probeTcpPortAvailable(host, port)` / `probeTcpConnect(host, port, timeoutMs)`（`platform/PortProbe.kt`） | `ServerSocket.bind` 预探测 + `Socket.connect` 确认监听 | 同构 JVM 实现 | **已实现** |
| 共享宿主 | `interface SharingHost` + `@Composable expect fun rememberSharingHost()`（`host/SharingHost.kt`） | `SharingHost.android.kt`：`RequestPermission`（POST_NOTIFICATIONS）+ `StartActivityForResult`（MediaProjection 授权）+ 启动前台服务 | `SharingHost.desktop.kt`：直接调用桌面采集 | **已实现** |
| 悬浮批注层入口 | `@Composable expect fun PlatformFloatingOverlayEntry(isSharing, enabled)`（`host/PlatformSharingControls.kt`）；状态/文案纯函数 `floatingOverlayEntryUi`、版本判断 `isFloatingOverlaySupported(apiLevel)` 与窗口类型 `floatingOverlayWindowType(apiLevel)`（`host/FloatingOverlayUi.kt`） | `host/PlatformFloatingOverlayEntry.android.kt`：悬浮批注层卡片（不支持 / 权限引导 / 开启 / 隐藏 / 关闭）+ `overlay/AndroidFloatingOverlay.kt` 窗口控制器（Android 8.0 / API 26+ 启用，低于 API 26 安全拒绝兜底） | `host/PlatformSharingControls.desktop.kt`：置顶批注层卡片（不支持 / 未开启 / 显示中 / 已隐藏）+ `overlay/DesktopFloatingOverlay.kt`（AWT 全屏透明置顶 + 自绘工具栏，Phase 3-3） | **已实现（Phase 3-1/3-2 Android；Phase 3-3 Desktop）** |
| 平台时钟 | `expect fun currentEpochMs(): Long`（`platform/PlatformClock.kt`） | `System.currentTimeMillis()` | `System.currentTimeMillis()` | **已实现** |
| 局域网信息 | `expect interface LocalNetworkInfo`（`localIpv4Addresses()`、`primaryIpv4Address()`、`deviceName()`）+ `expect fun createLocalNetworkInfo()` | 枚举 `NetworkInterface` 的非回环 IPv4；`deviceName()` 返回 `Build.MODEL` | 同样的 IPv4 枚举；`deviceName()` 返回主机名/`COMPUTERNAME` | **已实现** |
| 平台名称 | `expect val platformName: String` | `"Android"` | `"Desktop JVM"` | **已实现** |
| 安全随机数 | `expect fun secureRandomInt(bound: Int): Int`（声明在 `core/PairingCode.kt`） | `java.security.SecureRandom` | `java.security.SecureRandom` | **已实现** |

> 说明：`PlatformName` 以顶层 `expect val platformName` 的形式声明在 `LocalNetworkInfo.kt`；`secureRandomInt` 额外增加了两个极小的 actual 文件 `core/SecureRandom.*.kt`，用于保证配对码使用密码学安全随机源，而非 `kotlin.random.Random`。

### 2.3 服务层接口与实现

`server/ServerContract.kt` 固定 `AirBoardServer` 的生命周期与状态契约（启动/停止/状态查询/标注权限切换、`strokes` 状态流），并提供 `PlaceholderAirBoardServer` 供契约单测使用；Phase 1 已新增 `KtorAirBoardServer` 作为真实实现，由 `host/AirBoardController` 作为组合根装配，UI 只依赖接口与控制器。`LatestFrameCache` 作为采集与 HTTP 之间的唯一交接点，保证“只保留最新帧”。

---

## 3. 数据流

### 3.1 画面链路（发起端 → 浏览器）

```text
平台采集 (MediaProjection/ImageReader 或 Desktop)
   │  仅保留最新 PlatformImage，不排队
   ▼
FrameEncoder.encodeJpeg(image, quality = 80, maxLongEdge = 1280): EncodedJpeg?
   │  缩放 + JPEG 压缩为 EncodedJpeg(bytes, width, height)
   ▼
LatestFrameCache.update(jpeg, capturedAtEpochMs)
   │  分配单调递增 seq，包装为 EncodedFrame(bytes, width, height, seq, capturedAtEpochMs)
   ▼
LatestFrameCache（单槽位，Mutex 保护，覆盖式 update）
   │
   ├─ HTTP GET /frame.jpg  → 读取当前帧；有帧 200 image/jpeg，无帧 503
   └─ HTTP GET /status     → 帧序号/尺寸/客户端数/开关状态等
   ▼
浏览器 fetch('/frame.jpg') → Blob → ObjectURL → <img> → Canvas 覆盖层重绘
```

- Phase 1 已把采集（Android MediaProjection / Desktop Robot）、编码、`LatestFrameCache` 与 `KtorAirBoardServer` 的 `/frame.jpg?token=…` 串联；`AirBoardController` 以约 120ms 周期检查最新帧并在引用变化时编码。
- “无客户端时暂停采集”“变化检测”等策略属于 Phase 3 性能优化，当前共享期间恒定约 8fps 轮询编码。

### 3.2 标注链路（浏览器 ↔ 发起端 ↔ 其他浏览器）

```text
浏览器 A 指针事件
   │ 归一化坐标 + 乐观渲染
   ▼
WS /ws: draw_start / draw_move / draw_end
   │
   ▼
Ktor WS 会话（认证 clientId、校验消息）
   │ 串行调用（Mutex）
   ▼
StrokeStore：校验归属/幂等/上限 → 修改 → revision + 1 → 生成 relay 快照
   │
   ├─ 广播 draw_relay 给其他浏览器（强制结束时含本人）
   ├─ 广播 undo_ack / clear_ack / permission_update
   └─ 通知发起端本地渲染层（收集当前 strokes，Canvas 重绘）
```

- 发起端渲染层与浏览器渲染层共用同一份 `Stroke` 语义：按顺序重放全部笔画，每笔按自身 `color`（`#RRGGBB`，缺省 accent `#FF6B35`）着色，`eraser` 使用 `BlendMode.Clear`（Compose）或 `destination-out`（Canvas）。
- 发起端应用内画布只负责“显示 + 渲染”，不把标注画进被采集的屏幕帧（否则会递归采集）；全屏悬浮层在 Phase 3 接入时同理。
- Phase 1 已实现 Ktor 路由、WS 会话管理、`permission_update` 强制结束，以及 `App.kt` 内的 `AnnotationPreviewCard` 渲染；`strokes` 通过 `AirBoardServer.strokes` 状态流驱动发起端画布。

---

## 4. 线程模型与背压策略

### 4.1 目标模型

| 执行单元 | 职责 | 约束 |
| --- | --- | --- |
| 采集回调/线程（Android ImageReader listener / Desktop 定时器） | 产出最新 `PlatformImage`，覆盖 `latestImage` 引用 | 不做 JPEG 编码、不阻塞等待网络；旧帧直接丢弃。 |
| 编码协程（单 worker，`Dispatchers.Default` 限定并发 1） | 取最新图像编码 JPEG，更新 `LatestFrameCache` | 同一时刻最多编码 1 帧；编码期间新帧只覆盖待处理槽，不排队。 |
| Ktor CIO 引擎线程/协程 | 处理 HTTP 请求与 WS 会话 | HTTP 只读取 `LatestFrameCache` 当前快照，不等待下一帧；WS 读循环只做解析转发，不执行重计算。 |
| 会话状态协程/锁（`StrokeStore` Mutex） | 串行化状态修改与 `revision` 分配 | 临界区只做内存操作与不可变快照复制；广播在提交后执行。 |
| Compose 主线程 / 浏览器主线程 | UI 与 Canvas 渲染 | 只消费消息与状态快照；浏览器用 `requestAnimationFrame` 合并重绘。 |

Android 屏幕采集已运行在 `ScreenCaptureService`（`foregroundServiceType="mediaProjection"`）中，避免切后台被系统挂起；服务与 UI 通过 `AndroidScreenCapture` 进程内单例、`AirBoardRuntime` 与 `AirBoardController` 的状态流通信。

### 4.2 背压策略

1. **画面只保留最新帧**：采集侧与编码侧各只有一个槽位；新帧覆盖旧帧，不积压历史帧。`LatestFrameCache` 仅保存当前 `EncodedFrame?`，旧帧由 GC 回收。
2. **HTTP 拉取天然背压**：浏览器使用递归 `setTimeout`，上一轮 `/frame.jpg` 完成后才安排下一轮（约 200ms），不重叠请求；`503`/网络错误降速到约 500–1000ms，避免空转。
3. **无客户端时暂停采集**：当已认证客户端数为 0 且（可选）发起端本地不需要预览时，采集协程暂停/降低频率；有新客户端首次拉帧或加入时恢复。此优化在 Phase 3 落地，不改变 HTTP/WS 契约。
4. **消息大小与频率**：单条 WS 消息 ≤ 64 KiB；单笔画点数 ≤ 4096；超限点丢弃不再广播；超限消息直接 `MESSAGE_TOO_LARGE` 断连。
5. **慢客户端隔离**：广播必须在独立发送协程/有界队列中执行，某客户端发送阻塞不得阻塞 `StrokeStore` 临界区或其他客户端；队列溢出时关闭该客户端连接（如 `1011`/`1001`），由其重连后通过快照恢复。
6. **状态上限**：笔画数上限 `MAX_STROKES = 2000`，达到上限拒绝新笔画而不是淘汰旧笔画，保证所有端状态一致且内存有界。

---

## 5. 内存状态机 `StrokeStore`

`core/StrokeStore.kt` 只依赖 `ProtocolModels.kt` 的 `Point`、`Stroke`、`Tool` 与 `kotlinx.coroutines.sync.Mutex`，可在 Android/Desktop/JVM 测试中复用。

| 项 | 设计 |
| --- | --- |
| 存储结构 | `LinkedHashMap<String, Stroke>`（保持插入/绘制顺序）+ `revision: Long`；所有公开方法 `suspend` 且由 `Mutex` 保护。 |
| 上限 | `maxStrokes = 2000`、`maxPointsPerStroke = 4096`（可注入，便于测试）。 |
| 新增笔画 `startStroke` | 校验 `strokeId` 格式、`lineWidth ∈ {2,4,8}`、`tool` 枚举、点有限性；`color` 可选（`#RRGGBB`，缺省/非法回退 accent `#FF6B35`，大小写规范化为大写，每笔独立保存）；`strokeId` 已存在时同属主 → 幂等 `Duplicate`，他人 → `IdConflict`；达上限 → `LimitReached`；否则裁剪坐标并写入，`revision + 1`。 |
| 追加 `appendPoint` | 仅笔画所有者可修改；未知/已完成 → `NoOp`；`pen`/`eraser` 追加（去重连续相同点、受点数上限约束，超出则 `NoOp`）；`rect`/`arrow` 将第二点替换为最新点（若只有一点则追加）；成功 `revision + 1`。 |
| 结束 `finishStroke` | 仅所有者；未知/已完成 → `NoOp`；`pen`/`eraser` 补入终点（不重复）；`rect`/`arrow` 用终点确定第二点；标记 `finished=true`，`revision + 1`。 |
| 撤销 `undo` | 仅针对该 `clientId` 的**已完成**笔画；带 `targetStrokeId` 时必须存在且属于请求者；成功删除并 `revision + 1`；否则 `Nothing(revision)`。 |
| 清空 `clearAll` | 清空全部笔画（含进行中）；仅当此前非空时 `revision + 1`；返回清理数量与当前版本。清空不进入撤销历史。 |
| 强制结束 `finishActiveStrokes` | 将全部 `finished=false` 的笔画标记完成（必要时按工具补齐终点），每完成一条 `revision + 1`，返回已完成笔画列表；供 `permission_update(false)` 广播强制结束事件。 |
| 快照 `snapshot()` | 在锁内复制当前全部 `Stroke`（`points` 列表复制为只读快照），返回 `StateSnapshot(strokes, revision)`；调用方不需要持有锁。 |
| 辅助查询 | `strokeCount()`、`activeStrokeCount()`、`lastOwnedStroke(clientId)`（测试/诊断用）。 |
| 线程安全 | `Mutex` 保证同一时刻只有一次状态转移；所有返回值均为不可变副本，广播层可安全地并发序列化。 |

与协议的一致性：`state_snapshot.strokes`、`draw_relay`、`undo_ack`、`clear_ack` 的所有语义都以本状态机为准（详见 `protocol/PROTOCOL.md` 第 5、7 节）。

---

## 6. 安全边界

| 边界 | 措施 |
| --- | --- |
| 网络范围 | 仅局域网直连；不引入公网服务器、STUN/TURN、UPnP 端口映射、云同步或遥测。防火墙需由用户允许专用网络入站。 |
| 访问控制 | 6 位配对码由 `SecureRandom` 生成、常量时间比较；只显示在发起端屏幕；不写入 `/status`、URL、日志或浏览器本地长期存储（`sessionStorage` 仅当前标签页）；每次共享会话重新生成，不持久化。 |
| 暴力尝试 | 同一 IP 60 秒内认证失败超过 10 次触发 `RATE_LIMITED`；认证超时 5 秒。 |
| 标注写入 | 仅已认证 WS 会话可修改；`clientId` 由服务端会话绑定；只能追加/结束/撤销自己的笔画；`allowAnnotation=false` 时拒绝所有写操作。 |
| 资源滥用 | 消息 ≤ 64 KiB、笔画 ≤ 2000、单笔画点数 ≤ 4096、坐标裁剪；超限断连或拒绝。 |
| 数据持久化 | **零持久化**：不写磁盘、不建数据库、不保存截图/视频/标注/配对码；退出进程即全部丢失。 |
| 隐私 | 不申请通讯录/存储/位置等无关权限；`allowBackup=false`；不集成广告、统计、崩溃收集 SDK；无外部字体/CDN/脚本请求。 |
| 屏幕采集 | 必须由用户点击「开始共享」并确认系统录屏授权；采集期间系统状态栏/前台服务通知保持可见（Android 强制要求）；不提供静默采集路径。 |
| 帧接口 | `/frame.jpg` 同源提供且 `Cache-Control: no-store`；Phase 1 已启用页面级令牌（`GET /`、`/index.html` 内联下发，`/frame.jpg?token=…` 校验，缺失/失效返回 403 `INVALID_TOKEN`），详见 `protocol/PROTOCOL.md` 2.1；页面无外链资源。 |
| WebView/浏览器 | 浏览器页面仅连接同源 `/ws`；不加载任何远程资源。建议后续服务端校验 WS `Origin`（若存在须与 Host 同源），防止恶意网页跨站发起 WS 暴力尝试。 |

---

## 7. 跨平台复用策略与浏览器接收端独立性

### 7.1 复用层次

| 层次 | 复用方式 |
| --- | --- |
| 协议与数据模型 | `protocol/PROTOCOL.md` + `ProtocolModels.kt` 同时被 Android、Desktop、浏览器 JS 和 Node 回归脚本遵循。 |
| 业务状态机 | `StrokeStore`、`PairingCode`、`AppConfig` 位于 `commonMain`，两个 target 编译同一份代码。 |
| UI | `App.kt` 使用 Compose Multiplatform 在 Android 与 Desktop 共享；平台差异仅通过 `expect/actual`（采集、编码、网络信息、平台名）注入。 |
| 服务端 | Ktor 服务代码位于 `commonMain`（`KtorAirBoardServer`，CIO engine 同时支持 JVM 与 Android）；平台只提供采集/编码 actual。 |
| 静态页面 | `web/www/index.html` 单文件同时服务 Android 与 PC 发起端；打包为应用资源的方式因平台而异，但内容完全一致。 |
| 回归脚本 | `protocol/relay-regression.js` 只依赖 `ws` 与标准 Node API，面向 `/ws` 黑盒运行，可用于任一发起端实现。 |

### 7.2 浏览器接收端独立性

- 浏览器端不感知发起端平台，也不使用任何构建工具、框架、CDN 或 npm 运行时依赖；`index.html` 可直接双击打开查看静态界面（无后端时显示未连接/等待画面）。
- 它只依赖 `PROTOCOL.md` 定义的 HTTP 接口与 WS 消息；任何符合协议的发起端（Android、Desktop 或未来其他实现）都可直接复用，无需修改页面。
- 发起端也不依赖浏览器端内部实现：只要协议兼容，其他客户端（包括回归脚本）可并存。

---

## 8. 实现状态与后续接入点（Phase 1 收尾后）

| 能力 | 当前状态 | 备注 |
| --- | --- | --- |
| 协议模型/JSON | 已实现并有单测（9 项） | — |
| 配对码/配置 | 已实现并有单测（6 项） | — |
| `StrokeStore` | 已实现并有单测（14 项） | 由 Ktor WS 会话调用 |
| 局域网 IP/设备名 | 已实现（Android/Desktop actual） | `App` 状态卡片与会话 `hostName` |
| Compose 首页 | 已实现：绑定 `AirBoardController` 聚合状态（IP/实际端口/配对码/在线数/服务状态），一键复制地址与配对码，标注开关经 `permission_update` 广播，提示条与按钮状态机 | `commonMain/App.kt` |
| 共享编排 | 已实现：`AirBoardController`（授权→启动服务→帧管线→停止/系统中断回收）+ `AirBoardRuntime` 进程级单例 | `commonMain/host/` |
| 屏幕采集/编码 | Android：前台服务 `ScreenCaptureService`（`mediaProjection` 类型，先 `startForeground` 再创建 MediaProjection）+ `AndroidScreenCapture` + `AndroidFrameEncoder`；Desktop：`java.awt.Robot` + `ImageIO`（Phase 2 预实现） | 无客户端暂停采集尚未实现，帧管线恒定约 8fps 轮询编码 |
| Ktor 服务与路由 | 已实现：`commonMain/server/KtorAirBoardServer.kt`（CIO），端口 8080..8099 顺序探测避让、HTTP `/`、`/index.html`、`/frame.jpg?token=…`、`/status`、WS `/ws` 会话闭环、同 IP 认证限流、单条消息 ≤ 64 KiB | 页面内嵌与校验 | 页面内嵌由 Gradle 任务 `generateWebAssets` 从 `web/www/index.html` 生成 `WebAssets.kt`；构建期对页面内联 `<script>` 执行 `node --check` 语法校验（无 node 时仅警告跳过） |
| `/frame.jpg` 鉴权 | 页面级一次性令牌（`FrameTokenStore`）：`GET /` 签发 48 位 hex 并内联进页面；缺失/错误令牌 403；无帧 503 | 已在 `protocol/PROTOCOL.md` 第 2.1 节登记为“新增约定” |
| 发起端标注 Canvas | 已实现：`AnnotationPreviewCard` 订阅 `StrokeSnapshot`，按浏览器同款归一化坐标/线宽规则绘制 pen/rect/arrow/eraser；`CompositingStrategy.Offscreen` + `BlendMode.Clear` 实现橡皮擦 | 仅应用内预览，不进入被采集帧；几何规划已抽到 `core/BoardStrokeRenderer.kt` 与 Android 悬浮批注层共用；悬浮层见第 10 节 |
| 浏览器接收端 | 已实现单文件页面，适配页面令牌（403 提示令牌失效需刷新） | 待真机/多浏览器联调 |
| 回归脚本 | `protocol/relay-regression.js` 在真实 `KtorAirBoardServer` 上基础 8 项 + `--edges` 6 项边界全部通过（经 `desktopTest` 门控用例或独立 `npm run regression`） | 依赖 `ws`（`protocol/node_modules` 不入库；`protocol/package-lock.json` 已入库锁定版本） |
| 自动化测试 | `:composeApp:desktopTest` 共 43 项（6+14+9+4+4+6）全绿，`:composeApp:assembleDebug` 成功 | 证据见 `docs/PHASE1_ACCEPTANCE.md`（含补充边界记录）；回归脚本含基础 8 项与 `--edges` 6 项 |
| 尚未实现/已知限制 | 无客户端暂停采集；Android 13+ 拒绝通知权限时前台服务通知不可见但共享继续；认证限流按 IP 计数未区分连接频率；真机与多浏览器联调待人工执行 | 详见 `docs/PHASE1_ACCEPTANCE.md` 第 4 节 |

---

## 9. Phase 2：PC 发起端

> 本节为 Phase 2 的设计约定与复用边界（只做设计与脚手架，不在 Phase 1 收尾批次写业务逻辑）。任务拆分与验收项见 `docs/PHASE2_PLAN.md`。

### 9.1 技术路线（已定）

- **继续使用现有 Compose Multiplatform Desktop（`composeApp` 的 `jvm("desktop")` target），不引入 Electron / Tauri**。
- 理由：协议模型、`StrokeStore`、`KtorAirBoardServer`、`App` 首页与标注 Canvas、`AirBoardController` / `AirBoardRuntime`、页面内嵌（`generateWebAssets`）以及 `DesktopScreenCapture` / `DesktopFrameEncoder` / `DesktopSharingHost` 已在 Phase 1 共用同一套代码；引入新的桌面运行时只会产生第二套采集、打包与升级链路，而浏览器端与协议复用价值不变。
- 边界不变：协议与浏览器端**零改动**（`protocol/PROTOCOL.md`、`web/www/index.html`、`protocol/relay-regression.js` 不因 PC 端修改）；不引入公网服务、统计/广告 SDK 或新业务依赖；屏幕采集仅在用户点击「开始共享」后启动。

### 9.2 Desktop 复用点（Phase 1 已完成）

| 能力 | Phase 1 组件 | 复用方式 |
| --- | --- | --- |
| 首页与标注渲染 | `commonMain/App.kt`、`host/AirBoardRuntime.kt`、`host/AirBoardController.kt` | Desktop 入口直接 `App()`；首页状态绑定、复制、标注开关与 `AnnotationPreviewCard` 的归一化坐标/线宽/橡皮擦语义与 Android 完全一致 |
| 本地服务与协议 | `server/KtorAirBoardServer.kt`、`server/FrameTokenStore.kt`、`server/ServerContract.kt` | 同一 CIO 服务、8080..8099 端口避让、页面令牌、`/ws` 认证/广播/错误码全部复用 |
| 页面内嵌与校验 | `composeApp/build.gradle.kts` 的 `generateWebAssets` | Desktop 打包时内置同一份 `WebAssets.INDEX_HTML`，构建期 `node --check` 校验内联脚本 |
| 屏幕采集与编码 | `desktopMain/capture/DesktopScreenCapture.kt`、`DesktopFrameEncoder.kt` | `java.awt.Robot` 采集主屏 + 最长边 1280 / 质量 80 JPEG；Phase 2 扩展多屏与 DPI 适配 |
| 共享宿主 | `desktopMain/host/SharingHost.desktop.kt` | 直接驱动采集启动/停止；Phase 2 在注释占位处注入多屏/DPI/托盘回调 |
| 回归与验收 | `protocol/relay-regression.js`（基础 8 项 + `--edges` 6 项）、`docs/DEVICE_TEST_CHECKLIST.md` | 与 Android 共用同一脚本、同一浏览器页面与同一验收清单（P2-1..P2-4） |

### 9.3 需补齐点（Phase 2 实现范围）

| 补齐项 | 现状 | 目标 | 主要落点 |
| --- | --- | --- | --- |
| 多屏选择 | 仅抓取主屏 | 枚举屏幕并在首页/托盘选择采集目标屏幕，记录选中屏幕索引/边界 | `DesktopScreenCapture.desktop.kt`、`SharingHost.desktop.kt`、首页/托盘 UI |
| DPI 缩放 | 未区分逻辑/物理像素与 HiDPI 缩放 | 按目标屏 `GraphicsConfiguration` 的缩放与边界采集；输出帧最长边仍 ≤ 1280、宽高比正确 | `DesktopScreenCapture.desktop.kt`、`DesktopFrameEncoder.desktop.kt` |
| macOS 屏幕录制权限 | 无授权弹窗，需系统设置授予屏幕录制权限 | 开始共享前检测权限并给出引导文案与“打开系统设置”入口；未授权时明确失败不静默采集 | `SharingHost.desktop.kt` + 平台检测 |
| Windows 防火墙 | 首次监听可能弹出入站提示 | 提示用户允许“专用网络”；端口冲突沿用 8080..8099 自动避让 | `App.kt` 提示条 / 文档 |
| 托盘常驻 | 关闭窗口即退出（`exitApplication`） | 最小化/关闭到托盘；托盘菜单提供开始共享/停止共享/显示窗口/退出；共享中关闭窗口保持服务 | `desktopMain/Main.kt`、`SharingHost.desktop.kt` 托盘回调占位 |
| 打包分发 | **已完成（批次 4）**：`nativeDistributions` 配置 `AirBoard` / `com.hpu.airboard`，版本取自 `AppConfig.APP_VERSION = 1.0.0`，图标由 Gradle 任务用 `BufferedImage/ImageIO` 生成 PNG/ICO/ICNS；新增 `packageDistribution` / `packagePortable` | 本机 Windows 已验证 `packagePortable` 产物（zip 约 64 MB）；`packageMsi` 因本机缺少 WiX 未生成，已给出清晰前置提示；不签名、不公证、不创建 Release、不上传产物 | `composeApp/build.gradle.kts`（`compose.desktop.application`） |

### 9.4 不变项（Phase 2 约束）

- 协议、错误码、关闭码、页面令牌语义与 `protocolVersion = 1` 不变；
- `web/www/index.html` 不新增 PC 专属分支，浏览器端不区分发起端平台；
- Android 侧采集、前台服务与 UI 行为不因 Phase 2 改动而回归；
- 桌面端“点击「开始共享」即开始采集”（无系统录屏授权弹窗的差异需在 UI 文案说明，不得静默采集）。

---

## 10. Phase 3-1：Android 全屏悬浮批注层（观看模式）

> 目标：共享期间在当前屏幕上叠加一层**完全透明、无 chrome** 的悬浮批注层，实时显示浏览器回传的标注；本批只做基础架构 + 观看模式，悬浮层触摸绘制与回传留待下一批。

### 10.1 模块与职责

| 组件 | 位置 | 职责 |
| --- | --- | --- |
| `BoardStrokeRenderer` | `commonMain/core/BoardStrokeRenderer.kt` | 纯 Kotlin 几何规划：归一化坐标/线宽 → 像素图元（Polyline/Dot/Rect），统一 pen/rect/arrow/eraser 语义与 0.5px 阈值；Compose 与 Android 共用同一份输出 |
| `BoardStrokeDrawing.kt` | `commonMain/BoardStrokeDrawing.kt` | Compose `DrawScope` 适配层：把规划图元落到应用内 Canvas（`BlendMode.Clear` 擦除） |
| `FloatingOverlayUi.kt` | `commonMain/host/FloatingOverlayUi.kt` | 纯逻辑：入口卡片状态/文案（`floatingOverlayEntryUi`）、版本支持判断（`FLOATING_OVERLAY_MIN_API=26`、`isFloatingOverlaySupported(apiLevel)`）、窗口类型策略（`floatingOverlayWindowType(apiLevel)`：API 26+ 一律 `APPLICATION_OVERLAY`）、窗口标志策略（`floatingOverlayWindowFlags(apiLevel)`，`secure` 恒为 false）与 30fps 重绘节流（`FloatingOverlayRefresh`） |
| `PlatformFloatingOverlayEntry` | `commonMain/host/PlatformSharingControls.kt`（expect） | 平台差异入口：Android 显示卡片；Desktop 空实现 |
| `PlatformFloatingOverlayEntry.android.kt` | `androidMain/host/` | 卡片渲染与点击转发（去系统设置 / 开启 / 关闭 / 隐藏开关），只读 `AndroidFloatingOverlay.state`；状态为 `UNSUPPORTED` 时只展示“不支持”与说明文案，不渲染开启按钮 |
| `AndroidFloatingOverlay` | `androidMain/overlay/AndroidFloatingOverlay.kt` | 进程级控制器：版本判断（低于 API 26 安全拒绝兜底）、权限检查、`WindowManager.addView/removeView`、布局参数、收集 `strokes` 流并限流刷新、旋转重排、停止共享清理、设置页跳转 `openOverlaySettings` |
| `BoardOverlayView` | `androidMain/overlay/BoardOverlayView.kt` | 透明全屏自绘 `View`：按 `StrokeSnapshot` 用 `android.graphics.Canvas` + `Paint(ROUND)` 绘制；eraser 用 `PorterDuff.Mode.CLEAR` + `saveLayer` 仅擦本层 |
| `ScreenCaptureService` | `androidMain/service/ScreenCaptureService.kt` | 生命周期宿主：`onConfigurationChanged` → `onDisplayChanged()`；`onDestroy`（用户停止共享或系统结束投影）→ `onSharingStopped()` 自动移除悬浮层 |
| `MainActivity` | `androidMain/MainActivity.kt` | `onResume` → `refreshPermission()`：从系统设置页返回后刷新授权状态（不自动跳转、不静默申请） |

### 10.2 窗口类型与布局参数

| 项 | 取值 | 说明 |
| --- | --- | --- |
| 窗口类型 | API 26+ 一律 `TYPE_APPLICATION_OVERLAY`（含 API 26/27）；仅 API < 26（minSdk 26 下不可达）回退 `TYPE_PHONE` | 需 `SYSTEM_ALERT_WINDOW`（`Settings.canDrawOverlays` 为 true 才允许 `addView`）；`TYPE_PHONE` 在 Android 8.0+ 对 targetSdk ≥ 26 的应用会抛 `BadTokenException`，故 API 26/27 也必须用 `TYPE_APPLICATION_OVERLAY`（纯函数 `floatingOverlayWindowType`） |
| 尺寸 | `MATCH_PARENT × MATCH_PARENT`，`gravity = TOP or START` | 覆盖整个显示区，含状态栏/导航栏/挖孔 |
| 全屏标志 | `FLAG_LAYOUT_IN_SCREEN`、`FLAG_LAYOUT_NO_LIMITS`、`PixelFormat.TRANSLUCENT`；API 28+ `layoutInDisplayCutoutMode`（API 30+ `ALWAYS`，28–29 `SHORT_EDGES`）；API 30+ `fitInsetsTypes = 0` | 完全透明、不受系统栏/输入法裁剪 |
| 触摸/焦点 | `FLAG_NOT_FOCUSABLE`（始终）+ `FLAG_NOT_TOUCHABLE`（仅观看模式） | 观看模式触摸穿透到底下应用；绘制模式移除 `FLAG_NOT_TOUCHABLE` 拦截触摸，`FLAG_NOT_FOCUSABLE` 保证不抢焦点、不拦截返回/主页键；工具栏为独立小窗口（见第 12 节） |
| 硬件加速 | `FLAG_HARDWARE_ACCELERATED` | 提升整层重绘性能 |
| 采集隔离 | **不使用 `FLAG_SECURE`**（方案 A：接受悬浮层标注被采集进 `/frame.jpg`，浏览器端二次渲染） | 见 10.3 与 10.7 |

### 10.3 与 MediaProjection 采集的隔离方式（避免采集到自己的标注层）

**已放弃的历史方案：悬浮层 `FLAG_SECURE`（原“方案 A”）。**
- 原设想：带 `FLAG_SECURE` 的窗口不参与截屏/录屏合成，悬浮层上的标注不会被采集进 `/frame.jpg`。
- **实测结论（两个环境均整屏黑屏）**：
  - Android 9 真机 `HUAWEI HWI-AL00`（EMUI 9.1.0.219，Android 9 / API 28，1080×2160）：开启悬浮层后 MediaProjection 采集到的**整个画面变黑**（`/frame.jpg` 约 3 KB，平均像素 ≈ (0.1, 0.1, 0.1)，仅状态栏残留少量像素），`screencap` 报 `SurfaceFlinger: FB is protected: PERMISSION_DENIED` 且输出 0 字节；开启前后/标注前后帧 diff = 0；把视图置 `GONE` 后恢复（约 26 KB），再次显示又变黑。
  - Android 15 模拟器 MuMu（API 35，900×1600）：开启悬浮层后 `/frame.jpg` 仍几乎全黑（5,731 字节，平均像素 ≈ (1.2, 0.6, 0.5)），隐藏后恢复（29,914 字节，平均像素 ≈ (27.0, 26.8, 33.6)）。
- 结论：`FLAG_SECURE` 保护作用于**整屏合成**而非仅排除悬浮层窗口，`FLAG_SECURE` 无法用于“只隔离标注层”，在 Android 10+ 上同样不可用。

**现行方案 A（2026-12-17 用户决策，已实施）：移除 `FLAG_SECURE`，接受二次渲染。**
- 决策：**放弃 `FLAG_SECURE`**，让所有支持悬浮层的版本（Android 8.0 / API 26+，子批次 0 起含 Android 9）恢复正常采集与显示；悬浮层上的标注会被 `MediaProjection` 采进 `/frame.jpg`，浏览器页面中会出现“本地 canvas 立即渲染的标注”与“约 250ms 后随 `/frame.jpg` 到达的同一标注”叠在一起（二次渲染）。
- 协议零改动：不新增 `/status` 字段、HTTP 头或 WS 消息；浏览器绘制流程不变（本地 canvas 立即反馈）。
- 视觉验证（MuMu Android 15 模拟器，在系统桌面下仅悬浮层显示标注，浏览器真实页面绘制矩形 0.2–0.8 × 0.3–0.72，线宽 4）：
  - 归一化包围盒：本地 canvas (0.196, 0.298) – (0.804, 0.723)；`/frame.jpg` (0.193, 0.294) – (0.822, 0.725)（右边界差值为 JPEG/阈值噪声）；
  - 位置重合：本地标注像素 100% 落在采集帧标注 2px 膨胀范围内，采集帧标注 99.7% 落在本地标注 2px 膨胀范围内（原始 IoU 0.73，差异主要为 JPEG 边缘）；
  - 线宽：本地 canvas 竖边 3px（换算到 540×960 画面约 4.6px），采集帧竖边 6px（含 JPEG 光晕，实际笔画约 4px），无可见加粗/重影；
  - 结论：**方案 A 视觉可接受**，未调整浏览器本地 canvas 线宽（无需 0.95 倍补偿）；不再需要进入方案 B。
- 已知副作用：浏览器端标注显示依赖本地 canvas + 采集帧两条路径，若两条路径渲染样式未来出现差异（笔触、lineWidth 缩放、橡皮擦语义），可能出现轻微“跳变”；`/frame.jpg` 上的标注为 540×960 JPEG（放大到页面尺寸），清晰度略低于本地 canvas 矢量绘制，快速绘制时约 250ms 内先看到本地标注、随后画面刷新为含标注帧，位置一致无明显位移。
- 兜底：仍保留“隐藏悬浮层”开关（原方案 C）：用户一键隐藏后 `BoardOverlayView` 置为 `View.GONE`，屏幕上不显示标注，采集画面自然不含标注；不自动启用，隐藏/恢复不销毁窗口与 `strokes` 订阅。

**方案 B（备选，未实施）：协议扩展去重。**
- 若未来需要彻底消除二次渲染（例如视觉验收不可接受），可新增 `/status` 字段或响应头由 web 端识别“标注已在画面中”并跳过本地绘制；候选方案、一致性与风险见 `docs/WEB_DEDUP_DESIGN.md`（**仅文档，未实施**）。

**API 34 备注：**`MediaProjectionConfig` 仅提供“共享整个屏幕 / 共享单个应用”两种范围选择，公开 API 不提供“排除本应用 overlay 窗口”的独立能力。

### 10.4 渲染与性能

- 数据源：`AirBoardRuntime.controller.strokes`（`StateFlow<StrokeSnapshot>`，由 WS 广播/快照驱动），与发起端应用内 Canvas 完全同源；
- 几何：每条笔画经 `BoardStrokeRenderer.plan` 生成像素图元，坐标相对悬浮层视图宽高（= 整个显示区），与 MediaProjection 全屏帧 1:1 对齐；`scale = max(W,H)/960`；
- 重绘策略：**整层重绘 + 限流 30fps**（`FloatingOverlayRefresh.MIN_INTERVAL_MS = 33ms`）：收集到新 `revision` 后若距上次重绘不足 33ms 先 `delay`，等待结束后取最新快照；`revision` 未变化不重绘；相同快照引用不 `invalidate`；
- 资源隔离：绘制只在主线程 `invalidate/onDraw`；采集在 `AirBoardCapture` HandlerThread、编码在 `Dispatchers.Default`，三者无共享锁，不存在与采集线程竞争；
- eraser：存在 eraser 笔画时 `canvas.saveLayer` 隔离离屏层 + `PorterDuff.Mode.CLEAR` 仅擦标注层，不擦穿下方屏幕；无 eraser 时直接绘制。

### 10.5 生命周期与共享状态联动

| 事件 | 行为 |
| --- | --- |
| 共享开始（服务运行） | 首页入口按钮可用（“开启悬浮批注层”），**不自动展示**悬浮层 |
| 用户点击“开启悬浮批注层” | `AndroidFloatingOverlay.show`：校验权限 → `addView` 全屏透明窗口（无 `FLAG_SECURE`）→ 开始收集 `strokes`；失败时在卡片上显示明确原因，不崩溃 |
| 应用退到后台 / Activity 销毁 | 窗口使用 `applicationContext` 附加到 `WindowManager`，与服务同生命周期，悬浮层保留，浏览器可继续标注并实时显示 |
| 停止共享（首页/通知）或系统结束投影 | `ScreenCaptureService.onDestroy` → `AndroidFloatingOverlay.onSharingStopped()` 移除悬浮层并重置状态；系统结束投影时首页同时显示既有提示“屏幕共享已停止” |
| 低于 Android 8.0（API ≤ 25） | `isFloatingOverlaySupported(apiLevel)` 返回 false（minSdk 26 下实际不可达，仅保留安全兜底）：状态 `supported=false`，入口卡片展示 `UNSUPPORTED`（“不支持”+ 说明文案，不显示开启按钮）；`show()` 直接返回 false 并写入提示“当前系统版本不支持…”，不 `addView`、不抛异常、不崩溃；权限/共享/隐藏状态均被版本判断覆盖 |
| 屏幕旋转 / 分辨率变化 | 窗口为 `MATCH_PARENT`；`ScreenCaptureService.onConfigurationChanged` → `onDisplayChanged()` 重新 `updateViewLayout` 并 `invalidate`；视图尺寸变化后在 `onDraw` 按新尺寸重新规划归一化坐标（自动适配横竖屏） |
| 悬浮窗权限被收回 | `MainActivity.onResume` → `refreshPermission()` 检测到未授权时自动清理已附加窗口并刷新入口为“未授权” |
| 进程被杀 | 系统自动移除悬浮窗；MediaProjection 授权同时失效，需用户重新开始共享 |

### 10.6 权限与合规

- `SYSTEM_ALERT_WINDOW` 为特殊权限，**只在用户点击“去系统设置开启”后**通过 `Settings.ACTION_MANAGE_OVERLAY_PERMISSION`（带 `package:<applicationId>` 包名，失败时依次回退不带包名设置页、应用详情页）跳转；
- 不静默申请、不自动跳转、不在启动时引导；返回前台由 `MainActivity.onResume` 重新检查权限；
- 悬浮层不新增任何网络/存储权限；标注数据仍只走既有本地 HTTP/WS（协议零改动）。

### 10.7 Android 版本支持策略（Phase 3-2 子批次 0 恢复 Android 8.0+）

| 系统版本 | 悬浮批注层 | 采集隔离 / 二次渲染 | 入口卡片 | 说明 |
| --- | --- | --- | --- | --- |
| Android 8.0+（API 26–35，含 Android 9 / API 28） | 启用 | 无 `FLAG_SECURE`（方案 A：标注进入 `/frame.jpg`，浏览器二次渲染） | 未授权 / 未开启 / 显示中 / 已隐藏 | 行为与 10.1–10.6 一致；`/frame.jpg` 正常非黑屏；视觉验证重合、无明显重影（见 10.3）；Android 9 真机实测见 `docs/PHASE3_ACCEPTANCE.md` 7.6 |
| 低于 Android 8.0（API ≤ 25） | 禁用（仅安全兜底；minSdk 26 后不可达） | 不创建悬浮窗，采集不受影响 | `UNSUPPORTED`：“不支持”+ 说明文案，无开启按钮 | 共享、浏览器访问、标注回传与 App 内画布不受影响 |

实现要点：
- 版本阈值收敛在 commonMain 纯函数 `FLOATING_OVERLAY_MIN_API = 26` 与 `isFloatingOverlaySupported(apiLevel) = apiLevel >= 26`（`host/FloatingOverlayUi.kt`，与 manifest `minSdk 26` 一致），desktopTest 覆盖 API 25/26/27/28/29/34；Android 侧仅在 `AndroidFloatingOverlay`（`isSupported`、`FloatingOverlayState.supported`、`show()`/`refreshPermission()` 守卫）与 `PlatformFloatingOverlayEntry.android.kt` 传入 `supported` 时调用它；
- **窗口类型策略**：`floatingOverlayWindowType(apiLevel)` 返回 `FloatingOverlayWindowType.APPLICATION_OVERLAY`（API 26+，含 API 26/27）或 `PHONE`（API < 26 兜底），`buildLayoutParams()` 据此映射为 Android 常量；**不在 API 26/27 使用 `TYPE_PHONE`**（Android 8.0+ 对 targetSdk ≥ 26 会抛 `BadTokenException`）；desktopTest 覆盖 API 25/26/27/28/29/34/35；
- **窗口标志策略**：`floatingOverlayWindowFlags(apiLevel)` 返回 `FloatingOverlayWindowFlags`（`notFocusable / notTouchable / layoutInScreen / layoutNoLimits / hardwareAccelerated = true`，**`secure = false` 恒成立**），`buildLayoutParams()` 据此映射为 Android 常量，**任何 API 都不再添加 `FLAG_SECURE`**；desktopTest 覆盖 API 26/28/29/30/34/35 断言不含 `FLAG_SECURE`；
- **不新增 expect/actual**：悬浮层只在 Android `androidMain` 存在，Desktop 的 `PlatformFloatingOverlayEntry` 本为空实现；把纯判断放在 commonMain 即可被 desktopTest 覆盖，`Build.VERSION.SDK_INT` 只在 Android 控制器读取一次，避免为单一平台引入无意义的 expect/actual；
- 状态模型：`FloatingOverlayEntryStatus.UNSUPPORTED`（优先于 `NEED_PERMISSION` 等所有状态），`FloatingOverlayState.supported` 默认由 `Build.VERSION.SDK_INT` 在进程级单例初始化时计算，`refreshPermission` 在低版本直接重置为不支持；
- 安全降级：低版本 `show()` 返回 `false` 并写入 `FLOATING_OVERLAY_UNSUPPORTED_MESSAGE`，不抛异常、不添加窗口；`setHidden()` 同样直接返回；
- 历史沿革：Phase 3-1 修复曾因全屏 `FLAG_SECURE` 整屏黑屏把阈值临时提高到 API 29；方案 A 移除 `FLAG_SECURE` 后该分流已无依据，子批次 0 恢复为 minSdk 全版本支持（文案改为“Android 8.0+ 支持”）；
- 长期去重（备选方案 B，未实施）：若未来视觉验收不可接受，由 web 端识别“标注已在采集画面中”并跳过本地重复绘制，协议扩展候选与风险见 `docs/WEB_DEDUP_DESIGN.md`；当前方案 A 视觉验证可接受，暂不实施。

---

## 11. 变化检测与按需推帧（Phase 3-2）

> 目标：README 3.2 第二阶段“静态屏幕按需推帧”。在不改变 `/frame.jpg`、`/status`、`/ws` 协议结构的前提下，从采集端、服务端活动判定与浏览器端三层减少静态画面下的编码与网络开销。

### 11.1 三层优化

| 层 | 位置 | 行为 |
| --- | --- | --- |
| 1. 采集端变化检测 | `capture/FrameChangeDetector.kt`（接口 + `GridFrameChangeDetector` 纯逻辑 + expect 工厂）、`FrameChangeDetector.android.kt`（Bitmap `getPixel`）、`FrameChangeDetector.desktop.kt`（BufferedImage `getRGB`）、`host/AirBoardController.kt` 帧管线 | 新帧先与“上一次已编码帧”做 32×32 网格采样对比；仅显著变化才编码 JPEG 并 `frameCache.update`（`seq++`）；无变化跳过编码、不递增 seq |
| 2. 自适应频率 + 无客户端暂停 | `capture/FramePushPolicy.kt`（`AdaptiveFramePacer`、`CaptureIdleGate` 纯状态机）、`AirBoardController.startPipeline`、`ScreenCapture.setCaptureMode(paused, minIntervalMs)`（Android / Desktop actual） | 连续 N 次无变化降频（约 8fps → 1fps / 1000ms），变化后立即恢复高频并保持 5 秒；采集与管线为固定周期节拍（扣除处理耗时）；WS 客户端数为 0 且 15 秒内无 `/status` 或 `/frame.jpg` 请求时暂停采集/编码（保留最后一帧），新客户端或 HTTP 请求到来立即恢复 |
| 3. 浏览器端跳过请求 | `web/www/index.html` `startFramePolling` | 轮询 `/status`（轻量 JSON）自适应：动态 125ms，连续 10 次 `frameSeq` 未变化后降为 500ms，变化立即恢复 125ms 并重置计数；仅当 `frameSeq` 变化或画面尚未就绪时才请求 `/frame.jpg`；保留 503/403 与错误退避逻辑 |

### 11.2 配置常量（`commonMain/core/AppConfig.kt`）

| 常量 | 值 | 说明 |
| --- | --- | --- |
| `FRAME_CHANGE_THRESHOLD_RATIO` | `0.002` | 差异采样点占比 > 0.2% 才视为显著变化（32×32=1024 点：≤2 点无变化，≥3 点变化） |
| `FRAME_CHANGE_SAMPLE_GRID` | `32` | 网格边长，每帧采样 1024 点（按网格单元中心取点，不逐像素对比） |
| `IDLE_PAUSE_TIMEOUT_MS` | `15_000L` | 无 WS 客户端且无 HTTP 请求持续 15 秒后暂停采集与编码 |
| `ADAPTIVE_IDLE_AFTER_N_UNCHANGED` | `10` | 连续 10 次无变化后允许降频 |
| `ADAPTIVE_IDLE_INTERVAL_MS` | `1000L` | 降频档采集间隔（1fps）；高频档沿用 120ms（约 8fps） |
| `ADAPTIVE_RECOVER_MS` | `5_000L` | 检测到变化后保持高频的时间窗口 |

### 11.3 变化检测

- 网格采样坐标：`((index * 2 + 1) * size) / (grid * 2)`（网格单元中心），分辨率变化或采样点长度不一致直接视为变化；
- 差异判定：比较 ARGB 像素值，差异采样点数 / 采样点总数 **严格大于** 阈值才返回 true；
- 首帧无条件编码并写入缓存；比较对象是“上一次成功编码的帧”，因此缓慢累积的变化最终会超过阈值触发更新，不会被永久忽略；
- 检测与编码都在 `Dispatchers.Default` 执行，不阻塞主线程；编码失败不更新缓存（计入无变化计数）；
- 平台采样成本约 1024 次像素读取（Android `Bitmap.getPixel` / Desktop `BufferedImage.getRGB`），远低于整帧 JPEG 编码。

### 11.4 自适应频率状态机（`AdaptiveFramePacer`）

- 初始高频（`HIGH_FREQ_INTERVAL_MS = 120ms`，约 8fps）；
- `onFrameCompared(nowMs, changed=false)`：`unchangedCount++`；当 `unchangedCount >= 10` 且 `nowMs >= highFrequencyUntilMs` 时 `lowFrequency = true`，间隔切到 `LOW_FREQ_INTERVAL_MS = ADAPTIVE_IDLE_INTERVAL_MS = 1000ms`；
- `onFrameCompared(nowMs, changed=true)`：`unchangedCount = 0`、`highFrequencyUntilMs = nowMs + 5000`、`lowFrequency = false`，立即恢复高频；
- 恢复窗口内即使又连续 10 次无变化也不降频，窗口结束后首个无变化帧才允许再次降频；
- `intervalMs()` 同时下发给 `ScreenCapture.setCaptureMode` 与帧管线 `delay`；帧管线与 Desktop 采集均为固定周期节拍（末尾等待扣除本轮检测/编码或抓屏耗时），避免处理耗时叠加导致实际帧率低于目标：
  - Android：`onImageAvailable` 在 `paused` 时直接丢弃并关闭 `Image`（不做位图分配/拷贝），`minIntervalMs` 限制接受新帧的最小间隔；
  - Desktop：`capturePaused` 时跳过 `Robot` 抓屏（仅 100ms 轮询恢复），`minIntervalMs` 作为抓帧周期（扣除抓屏耗时）。

### 11.5 无客户端暂停（`CaptureIdleGate`）

- 服务端：`AirBoardServer.clientCount: StateFlow<Int>`（已认证 WS 连接数；连接/断开/被顶替时更新）；记录最近一次 `/status` 或 `/frame.jpg` 请求时间 `lastHttpActivityEpochMs()`（`KtorAirBoardServer` 中 `@Volatile lastHttpActivityMs`，两个 handler 入口即刷新）；
- 判定：`hasClients || (lastHttpActivity > 0 && now - lastHttpActivity < 15s)` 视为有活动，刷新 `lastActiveAtMs`；无活动持续 ≥15 秒 → `paused = true`；暂停期间任一活动信号到来 → 立即 `paused = false`；
- 控制器：暂停时调用 `capture.setCaptureMode(paused=true, …)` 并进入 250ms 轻量检查循环（不读 `latestFrame`、不检测、不编码）；恢复时 `pacer.reset()`、清空 `lastSeenFrame`、`setCaptureMode(paused=false, 120ms)`；
- 语义保持：暂停**不清空** `LatestFrameCache`，`/frame.jpg` 仍返回最后一帧（200），`/status` 仍返回 200 且 `frameAvailable=true`、`frameSeq` 冻结；仅当共享从未产出首帧时 `/frame.jpg` 才返回 503；
- 边界：`stopSharing` 仍走 `server.stop()` → `frameCache.clear()`，与暂停无关。

### 11.6 `/frame.jpg` 语义与浏览器优化

- **不变**：始终返回最新一帧（无帧 503），服务端不返回 304 / 不新增 `ETag`（可选的 `If-None-Match` 优化仅记录在此，本批不做）；
- 浏览器：`CONFIG.statusPollIntervalMs = 125`、`statusPollIdleIntervalMs = 500`、`statusPollIdleAfterN = 10`；`startFramePolling` 先 `fetch('/status')`，取 `frameSeq` / `frameAvailable`：
  - `frameAvailable === true && lastSeq !== null && seq === lastSeq && frameReady` → 跳过 `/frame.jpg`；连续 10 次未变化后轮询间隔由 125ms 降到 500ms（静态省电/省 CPU），`frameSeq` 变化拉帧成功后立即恢复 125ms 并重置计数；
  - 否则请求 `/frame.jpg`，200 时用响应头 `X-Frame-Seq` 更新 `lastSeq`（缺失则用 status 的 seq），继续沿用 blob 加载与 `frameReady` 状态；
  - 503/403/非 200/网络异常仍按原逻辑提示并退避到 `slowPollMs = 800ms`；`lastSeq` 为 `startFramePolling` 局部变量，重连/重新配对时自然重置为首轮必拉帧；
- 请求成本：动态画面约 8 次/秒轻量 `/status` 与对应拉帧；静态画面稳定后降为约 2 次/秒 `/status`（500ms），`/frame.jpg` 为 0；画面变化时每次变化触发 1 次拉帧；
- 协议偏差：**无**（仅补充 `protocol/PROTOCOL.md` 对 `frameSeq` 递增语义与“不返回 304”的说明）。

### 11.7 验证要点

- 单测：`FrameChangeDetectorTest`（采样阈值、Desktop 实现相同/微小/明显/尺寸变化、常量）、`FramePushPolicyTest`（降频/恢复窗口/暂停与恢复）；总计 81 项单测；
- 回归：`AIRBOARD_RUN_REGRESSION=1` 基础 8 项 + `--edges` 14 项通过；
- 真机/模拟器：静态画面 `frameSeq` 冻结且 CPU 显著低于动态画面；无客户端 15 秒后暂停（冻结），新 HTTP 请求/WS 客户端恢复；浏览器静态 4 秒仅 8 次 `/status`、0 次 `/frame.jpg`，变化后产生 `/frame.jpg` 请求。详见 `docs/DEVICE_TEST_CHECKLIST.md` 第 9 节与 `docs/PHASE3_ACCEPTANCE.md`。

---

## 12. 悬浮层触摸绘制（Phase 3-2 子批次 1）

> 目标：把 Android 全屏悬浮批注层从“观看模式”（只读渲染）升级为“读 + 写”：用户可在悬浮层直接绘制（画笔/矩形/箭头/橡皮 + 撤销 + 清空 + 线宽），提交走与 WS 客户端相同的内部路径（StrokeStore + 广播），与浏览器端语义完全一致。协议无新增消息，只补充 `protocol/PROTOCOL.md` 5.6 / 5.9 的说明。

### 12.1 五个技术选型（T1–T5）

| 编号 | 选择 | 理由 |
| --- | --- | --- |
| T1 工具栏窗口 | **(a) 独立小 `WindowManager` 窗口**，贴屏幕右下角 | 用户可在任意 App 上切换绘制模式；不与主悬浮层 `FLAG_NOT_TOUCHABLE` 冲突；无需在 View 内判断点击区域；工具栏隐藏/移除独立控制 |
| T2 工具栏内容 | 第一行：编辑/完成 + 画笔/矩形/箭头/橡皮；第二行：2/4/8 + 撤销/清空（每键 52dp × 44dp） | 满足最小 44dp 触摸目标；两行 5 键在 360dp 窄屏可完整显示；文案与浏览器工具一致 |
| T3 本地提交 / clientId | `AirBoardServer` 新增 `submitLocalDrawStart/Move/End/Undo/Clear`，`KtorAirBoardServer` 复用 `store` + `stateMutex` + `broadcastLocked`；clientId 固定 `android-overlay` | 不经过 WS 解包，与浏览器标注走同一状态机与广播；controller 用单消费者 `Channel` 顺序执行，保证 start→move→end 不乱序；固定 ID 满足协议规则且不在 `clients` 表中，不触发 `SUPERSEDED` |
| T4 渲染策略 | **(a) 始终从 StrokeStore 快照渲染**（无本地乐观图层） | 提交写入 `StrokeStore` 后 `StateFlow` 更新触发悬浮层重绘（30fps 节流），延迟仅数十毫秒；避免本地/广播去重复杂度；与方案 A 下浏览器“先本地后画面”的体验一致 |
| T5 `permission_update` 语义 | 仅作用于 WS 客户端（浏览器）；发起端本地绘制不受限 | 发起端是共享发起方，开关“允许浏览器标注”用于约束浏览器；已在 `PROTOCOL.md` 5.6 / 5.9 补充说明 |

### 12.2 模式切换（观看 ↔ 绘制）

- 状态机：`commonMain/host/FloatingOverlayDraw.kt` 的 `FloatingOverlayMode` / `FloatingOverlayDrawState`（`mode`、`tool`、`lineWidth`，纯函数 `toggleMode / enterDrawing / exitDrawing / selectTool / selectLineWidth`，desktopTest 覆盖）；
- 用户主动原则：默认 `VIEWING`；**只有用户点击工具栏“编辑”**才进入 `DRAWING`，点击“完成”恢复 `VIEWING`；隐藏、关闭、停止共享、权限收回时自动退出并清理；
- 切换不重建窗口：`AndroidFloatingOverlay.setDrawingMode()` 只更新 `WindowManager.LayoutParams.flags` 并 `updateViewLayout`：
  - 观看模式：`floatingOverlayWindowFlags(api, drawing=false)` → `notTouchable=true` → `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE | ...`（触摸穿透）；
  - 绘制模式：`drawing=true` → `notTouchable=false` → 移除 `FLAG_NOT_TOUCHABLE`（拦截触摸），仍保留 `FLAG_NOT_FOCUSABLE`（不抢焦点、不拦截返回/主页键）；
  - 两种模式均 `secure=false`（方案 A，不使用 `FLAG_SECURE`）；
- 退出绘制模式时，`BoardOverlayView.finishActiveGesture()` 以最后采样点发送 `draw_end` 收尾，避免悬挂未完成笔画。

### 12.3 工具栏窗口设计（T1-a / T2）

- 位置与尺寸：独立 `TYPE_APPLICATION_OVERLAY` 窗口，`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL | FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS | FLAG_HARDWARE_ACCELERATED`（**不带 `FLAG_NOT_TOUCHABLE`**），`Gravity.TOP or Gravity.START`，按 `WindowManager.currentWindowMetrics`（API 30+）/ `DisplayMetrics`（旧版）计算 `x = 屏宽 - 宽 - 12dp`、`y = 屏高 - 高 - 72dp`，固定在右下角；内容约 292dp × 108dp；
- 内容视图：`androidMain/overlay/OverlayToolbarView.kt` 纯 Android View 构建（不引入 Compose/新依赖）；面板 `#0E1014` 90% alpha、描边 `#2A2F3A`、圆角 14dp；按钮 `#1F232C` 底、`#F5F7FA` 文字；选中工具/线宽 `accentSoft` 底 + `#FF6B35` 文字；“完成”为实心 `#FF6B35` + `#1A0F0A` 文字；“编辑”为 `accent` 文字提示可进入绘制；
- 交互：工具栏点击由工具栏窗口先接收，不会传给 `BoardOverlayView`；面板空白区域 `isClickable=true` 消费触摸，避免缝隙穿透到画布；`FLAG_NOT_TOUCH_MODAL` 保证工具栏外部触摸仍落到主悬浮层（绘制模式）或下层应用（观看模式）；
- 工具栏生命周期：`show()` 时附加；`setHidden(true)` 时移除，`setHidden(false)` 时重新附加并刷新状态（**避免“看到工具栏但看不到标注”**）；`hide()` / `onSharingStopped()` / 权限收回时一并移除；旋转时 `onDisplayChanged()` 用新显示区尺寸重算位置；
- 展示状态 `render(state)` 由 `AndroidFloatingOverlay` 在模式/工具/线宽变化后调用；视图规范见 `docs/UI_DESIGN.md` 2.6；
- **已知副作用（方案 A）**：工具栏位于独立悬浮窗且不使用 `FLAG_SECURE`，因此**会被采集进 `/frame.jpg`，浏览器端能看到工具栏本身**；这是方案 A 的已知表现，与标注二次渲染一致，不单独做排除。

### 12.4 触摸事件 → 本地提交路径

```text
BoardOverlayView.onTouchEvent (绘制模式)
  → normalizeOverlayPoint(x, y, w, h)   // 归一化并裁剪到 [0,1]
  → shouldAppendOverlayPoint(last, next) // 最小距离 0.0015，与浏览器一致
  → OverlayStrokeListener.onStrokeStart/Move/End
  → AndroidFloatingOverlay.strokeListener
  → AirBoardController.submitLocalDrawStart/Move/End/Undo/Clear
  → 单消费者 Channel（顺序执行，仅 server Running 时）
  → KtorAirBoardServer.submitLocalDrawStart/Move/End/Undo/Clear
  → StrokeStore → _strokes.value = snapshot()（本端悬浮层/首页预览重绘）
                 → broadcastLocked(draw_relay / undo_ack / clear_ack)（全部 WS 客户端）
```

- 触摸细节：`ACTION_DOWN` 起笔、`ACTION_MOVE` 批量处理历史采样 + 当前点、`ACTION_UP/POINTER_UP` 以终点结束、`ACTION_CANCEL` 以最后点结束；只跟踪第一个 pointer（多指忽略其他 pointer）；坐标经 `normalizeOverlayPoint` 裁剪到 `[0,1]`（与 `StrokeStore.clampedOrNull` 一致）；
- 工具语义复用 `BoardStrokeRenderer.plan`（pen 自由折线/单点圆点、rect 两点对角线描边矩形、arrow 主线 + 30° 双翼、eraser 仅擦标注层 `PorterDuff.Mode.CLEAR + saveLayer`），单点/最小尺寸/箭头翼长规则与浏览器一致；
- 线宽档位 `2/4/8` 由 `AppConfig.isValidLineWidth` 约束，工具栏非法值忽略；
- 单点/点击：DOWN 发送 `draw_start`，UP 无位移时以同一点发送 `draw_end`，与浏览器 pointerdown/pointerup 行为一致；
- 撤销：`submitLocalUndo()` 删除 `clientId = android-overlay` 最近一条已完成笔画，不影响浏览器笔画与进行中笔画；清空：`submitLocalClear()` 清空全部（不可撤销），与浏览器 `clear_all` 一致；
- 本地提交命令在 `AirBoardController` 中通过 `Channel(UNLIMITED)` + 单消费者协程串行执行，避免 `Dispatchers.Default` 上多次 `launch` 乱序；服务非 `Running` 时丢弃并重置 `activeLocalStrokeId`。

### 12.5 clientId 与身份隔离

- `AppConfig.LOCAL_OVERLAY_CLIENT_ID = "android-overlay"`、`LOCAL_OVERLAY_STROKE_PREFIX = "android-overlay-"`（`strokeId` 形如 `android-overlay-1`，均满足协议 `^[A-Za-z0-9_-]{8,64}$`）；
- 本地提交不创建 `ClientConnection`，不进入 `clients` 表，不参与 `clientCount`、`state_snapshot.clients` 与 `SUPERSEDED` 顶替机制；
- `KtorAirBoardServer` 在 WS `hello` 阶段对 `hello.clientId == "android-overlay"` 的请求改为分配随机 `c-xxxxxxxx`，防止浏览器冒用本地身份或越权撤销本地笔画；
- 广播 `draw_relay` / `undo_ack`（`clientId`）/ `clear_ack`（`by`）均携带 `android-overlay`；浏览器按普通标注渲染；浏览器 `undo` 只撤销自己（当前 WS clientId）的笔画，因此不能撤销本地笔画，符合协议 5.4；
- `PlaceholderAirBoardServer` 同步实现空操作，保持接口形状可测。

### 12.6 渲染策略与生命周期边界

- T4-a：悬浮层始终渲染 `AirBoardServer.strokes` 快照（30fps 节流），**不做本地乐观图层**；本地提交后快照 revision 更新即触发悬浮层与首页“标注预览”重绘；浏览器端通过 `draw_relay` 立即本地渲染，随后 `/frame.jpg` 中也会出现该笔画（方案 A 二次渲染，已知）；
- 关闭/隐藏/停止共享：`detachInternal()` 先 `finishActiveGesture()` 收尾、取消订阅、移除工具栏与主窗口并重置 `drawState`；`setHidden(true)` 会退出绘制模式并移除工具栏；
- 旋转：`ScreenCaptureService.onConfigurationChanged` → `AndroidFloatingOverlay.onDisplayChanged()` 重新应用 flags/布局并 `updateToolbarPosition()`；绘制模式保持、工具栏贴新屏幕右下角；归一化坐标自动适配新方向；
- **配套修复（Android 14+ 旋转采集）**：验证旋转时发现既有 `ScreenCapture.android.kt` 的 `resizeInternal()` 在同一 `MediaProjection` token 上再次调用 `createVirtualDisplay`，Android 15 报 `Reusing token` 并直接停止投影（共享被系统结束、悬浮层随之移除）。子批次 1 改为复用原 `VirtualDisplay`：`display.resize(w,h,density)` + `display.surface = newReader.surface`，旋转后共享保持、帧尺寸正常切换（见 `docs/PHASE3_ACCEPTANCE.md` 第 8 节）；
- 无客户端暂停 / 变化检测等 Phase 3-2 帧管线行为不受影响。

### 12.7 与浏览器语义一致性

| 语义 | 浏览器（`web/www/index.html`） | Android 悬浮层 |
| --- | --- | --- |
| 坐标 | 归一化 `[0,1]`、`clamp01` | `normalizeOverlayPoint` 归一化并 `coerceIn(0,1)` |
| 最小采样距离 | `CONFIG.minPointDistance = 0.0015` | `AppConfig.MIN_POINT_DISTANCE = 0.0015f` |
| 工具 | `pen / rect / arrow / eraser` | 相同 `Tool` 枚举与标签 |
| 线宽 | `2 / 4 / 8` | 相同三档；非法值忽略 |
| 形状语义 | rect 两点对角线、arrow 30° 双翼、eraser 只擦标注层 | 复用 `BoardStrokeRenderer.plan` |
| 撤销 | 只撤销自己最近一条已完成笔画 | `clientId = android-overlay` 的已完成笔画 |
| 清空 | 清空全部、不可撤销 | `clear_all` 同等语义 |
| 权限开关 | `allowAnnotation=false` 时只读 | 不受限（发起端） |
| 同步 | `draw_relay / undo_ack / clear_ack` | 同一广播消息，无协议扩展 |

### 12.8 测试与验证要点

- 新增单测 9 项（总计 92 项）：`OverlayDrawTest`（模式切换、工具/线宽、坐标归一化与裁剪、最小采样距离、绘制模式窗口标志）、`OverlayLocalSubmitTest`（本地提交更新状态机并向 WS 广播、本地撤销只删自己的笔画、清空广播、hello 不能冒用本地 clientId）；
- 模拟器（MuMu Android 15）与真机（HUAWEI Android 9）验证：工具栏显示、编辑/完成模式切换标志、画笔/矩形/箭头/橡皮、撤销/清空同步浏览器 canvas、`/frame.jpg` 含标注、隐藏时工具栏一并移除、旋转后绘制模式保持与工具栏重定位、`logcat` 0 次 `FATAL EXCEPTION`。详见 `docs/PHASE3_ACCEPTANCE.md` 第 8 节与 `docs/DEVICE_TEST_CHECKLIST.md` 第 10 节。

## 13. Phase 3-3：PC 桌面透明置顶批注层

> 目标：PC 发起端也能在“当前屏幕之上”显示透明置顶批注层，实时渲染浏览器 / Android 回传的标注，并支持鼠标绘制回传。协议无扩展（`PROTOCOL.md` 5.9 的“发起端本地提交”语义同样适用于 PC）；不引入新依赖；不修改 Android 端实现。

### 13.1 技术选型：AWT 而非 Compose 透明窗口

| 方案 | 结论 | 理由 |
| --- | --- | --- |
| Compose `Window(transparent = true, undecorated = true, alwaysOnTop = true, focusable = false)` | **不采用** | API 存在，但 Compose 1.7.3 在 Windows 上会把内容面板背景设为 `Color(0,0,0,1)` 且 `isOpaque = true`（`androidx/compose/ui/awt/Utils.desktop.kt`），注释明确说明这是为了在 GPU 渲染下**阻止**透明像素点击穿透；与“观看模式透明区域穿透”的目标直接冲突 |
| AWT `JWindow`（per-pixel 透明背景 + 自绘 `JPanel`） | **采用** | 透明、置顶、透明像素点击穿透均在 Windows 实测成立；无任务栏入口；与 Compose 主窗口共存于同一 EDT；工具栏复用同一套 AWT 绘制，不受 Compose 透明窗口限制 |

- 置顶层：`JWindow`，`background = Color(0,0,0,0)`、`isAlwaysOnTop = true`、`focusableWindowState = false`、bounds = 采集目标屏逻辑 bounds；
- 工具栏：独立 `JWindow`（同样透明 + 置顶 + 不抢焦点 + `alpha=1` 背景保证整窗可点），贴屏幕右下角；创建顺序在主置顶层之后并 `toFront()`，保证位于置顶层之上；
- 主窗口、首页入口卡片仍是 Compose；平台差异通过 `desktopMain` actual 隔离，`commonMain` 不出现 `if (isDesktop)`。

### 13.2 点击穿透机制（难点 2，实测结论）

AWT 没有 Android 的 `FLAG_NOT_TOUCHABLE`，Windows 上的可行机制是**分层窗口（layered window）按像素 alpha 命中测试**：`alpha = 0` 的像素不参与命中，鼠标消息穿透到下层窗口。

| 模式 | 背景 alpha | 效果 |
| --- | --- | --- |
| 观看 `VIEWING` | `0` | 透明区域点击穿透到下层应用；笔画像素与工具栏仍拦截点击（Windows 实测） |
| 绘制 `DRAWING` | `1`（视觉仍全透明，1/255） | 整窗参与命中（可全屏绘制）；截图像素误差 ≤ 2/255，肉眼不可见 |

- 切换模式只改 `DesktopOverlayView.background` alpha，不重建窗口；退出绘制模式先 `finishActiveGesture()` 以最后采样点收尾；
- 探针实测（Windows 11 23H2 build 26300，JDK 17.0.1 / 21.0.6，屏幕 1707×1067 @1.5x）：
  - 透明窗口正常透出下层内容；`isAlwaysOnTop = true` 在其他窗口 `toFront()` 后仍压住；
  - 观看模式点击透明区域 → 下层窗口收到（`result=base`）；点击笔画像素 → 置顶层收到；
  - 绘制模式（alpha=1）全窗点击/拖拽命中（`pressCount=1, dragMoveCount=11`）；
  - 全屏透明层 30fps 绘制成本：1707×1067 / 50 条笔画 ≈ **11.6 ms/帧**，2560×1600 / 80 条 ≈ **19.2 ms/帧**（预算 33.3 ms）；
  - `GraphicsDevice.isWindowTranslucencySupported(PERPIXEL_TRANSLUCENT)` 为公开能力判断（你提到的 `GraphicsEnvironment.isWindowTranslucentSupported()` 在 JDK 17/21 非公开 API，不可直接调用）。

### 13.3 三平台可行性与降级

| 平台 | 透明 | 置顶 | 透明区点击穿透 | 结论 |
| --- | --- | --- | --- | --- |
| Windows 10/11 | ✅ 实测 | ✅ 实测 | ✅ 实测（笔画像素除外） | 完整体验 |
| macOS | 预期 ✅（Quartz + per-pixel translucency） | 预期 ✅ | ❌ 预期不穿透（AppKit 按窗口矩形命中） | 透明 + 置顶可用；穿透降级 |
| Linux X11 + 合成器 | 预期 ✅ | 预期 ✅（个别 WM 忽略 hint） | ❌ 预期不穿透 | 同上 |
| Linux 无合成器 / headless | ❌ | — | — | `UNSUPPORTED`，不创建窗口 |

降级策略（`desktopOverlayEntryUi` 纯函数驱动）：
1. 能力检测失败（`GraphicsEnvironment.isHeadless()` / `isWindowTranslucencySupported(PERPIXEL_TRANSLUCENT) == false` / 实际设置透明背景抛异常）→ 入口卡片 `UNSUPPORTED`：只显示说明，不创建窗口、不崩溃，共享与浏览器批注不受影响；
2. 透明可用但穿透不可用（macOS/Linux）：入口卡片“开启”文案改为“当前系统不支持透明区域点击穿透，需要操作下层应用时请先隐藏置顶批注层”，并保留“隐藏置顶批注层”开关与“关闭置顶批注层”按钮兜底；
3. 置顶被 WM 忽略无法可靠检测，仅在文档标注；
4. 可选后续增强（本批**未引入**）：JNA 调 `WS_EX_TRANSPARENT`（Windows，含笔画区域全窗穿透）/ `NSWindow.setIgnoresMouseEvents`（macOS）；需先批准新增依赖。

### 13.4 坐标系、多屏与 HiDPI

- 窗口 bounds 取 `DesktopSharingHost.selectedScreen.bounds`（与 `DesktopScreenCapture` 同一块屏），归零到该屏左上角；副屏在主屏左侧时为负坐标，原样保留（`desktopOverlayBounds` 纯函数覆盖）；
- 鼠标坐标相对窗口 → `normalizeOverlayPoint(x, y, width, height)` 裁剪到 `[0,1]`，与采集帧使用同一矩形，HiDPI（1.5x）下比例一致，无需额外换算；
- 共享中不允许切换屏幕，因此置顶层不跟随切换；停止共享自动移除；工具栏偏移 = 右边距 12、下边距 72（逻辑像素，避开任务栏/手势区）；工具栏尺寸按所选屏幕缩放因子（`GraphicsConfiguration.defaultTransform.scaleX`）放大（`desktopOverlayToolbarSize`），避免 4K / 高缩放屏上按钮过小。

### 13.5 生命周期（用户主动 + 随共享自动回收）

```text
首页入口卡片「开启置顶批注层」（用户主动）
  → DesktopFloatingOverlay.show(controller, selectedScreen)
  → 创建主置顶层 JWindow + 工具栏 JWindow（EDT）
  → 订阅 controller.strokes（30fps 节流重绘）+ controller.ui（共享状态）
共享停止（首页 / 托盘 / 系统结束）→ 自动 detachWindows()（移除两窗口、取消订阅）
用户「关闭置顶批注层」→ hide() → detachWindows()
用户「隐藏置顶批注层」→ setHidden(true) → 两窗口 isVisible=false（保留窗口、订阅与标注数据）
```

- 窗口不自动弹出；入口卡片状态：`UNSUPPORTED / WAITING_FOR_SHARING / READY_TO_SHOW / ACTIVE / HIDDEN`，与 Android 的 `FloatingOverlayUi` 对齐但无 `NEED_PERMISSION`（PC 无悬浮窗权限）；
- `DesktopFloatingOverlay` 为进程级单例，作用域 `Dispatchers.Main`（AWT EDT）；`show/hide` 可从非 EDT 调用（内部 `invokeAndWait`）；
- 启动/停止中（`busy`）按钮禁用，避免半启动状态创建窗口。

### 13.6 本地提交与 clientId 隔离

- 新增 `AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID = "desktop-overlay"`、`LOCAL_DESKTOP_OVERLAY_STROKE_PREFIX = "desktop-overlay-"`（`strokeId` 形如 `desktop-overlay-1`）；`isLocalClientId(value)` 统一判定两个本地 ID，`localStrokePrefix(clientId)` 选择前缀；
- `AirBoardServer.submitLocalDrawStart/Move/End/Undo/Clear` 增加 `clientId` 参数（默认 `android-overlay`，Android 现有调用零改动）；`KtorAirBoardServer` / `PlaceholderAirBoardServer` 同步实现；`AirBoardController` 新增带 `clientId` 的重载，内部命令携带 `clientId`，单消费者 `Channel` 保证顺序；
- `hello` 阶段浏览器声明 `android-overlay` 或 `desktop-overlay` 都会被重新分配随机 `c-xxxxxxxx`（`AppConfig.isLocalClientId`），防冒用与越权撤销；
- 撤销只删除当前 `clientId` 自己最近一条已完成笔画；清空广播 `by = desktop-overlay`；与浏览器 / Android 悬浮层语义一致（12.7 表同样适用）。

### 13.7 渲染与性能

- `DesktopOverlayView` 使用 `Graphics2D` 直接绘制（软件管线，per-pixel 透明窗口强制），几何复用 commonMain `BoardStrokeRenderer.planAll`（pen / rect / arrow / eraser 语义与浏览器、Android 完全一致）；
- 标注先画入离屏 `TYPE_INT_ARGB` 图层：`AlphaComposite.Clear` 清空 → 逐条绘制（橡皮擦用 `Clear` 只擦标注层）→ 叠加到按模式铺底的窗口缓冲；因此橡皮擦不会擦穿下层画面，绘制模式下被擦区域仍保持 alpha=1 可命中；
- 订阅 `controller.strokes`，`FloatingOverlayRefresh` 30fps 节流；静默期不重绘（仅 revision 变化触发），避免透明层占 CPU；
- 已知性能边界：4K 全屏 + 大量笔画时单帧可能接近 33ms 预算；如后续需要可改为脏矩形重绘（本批未做）。

### 13.8 已知限制（方案 A 延续）

- 置顶层与工具栏会被 `Robot.createScreenCapture` 采进 `/frame.jpg`（方案 A，与 Android 一致），浏览器端本地 canvas 与画面中的标注重合；
- 观看模式下笔画像素、工具栏区域会拦截点击（透明区域才穿透）；需要操作被笔画覆盖的位置时先隐藏或关闭置顶层；
- 置顶层不覆盖全屏独占游戏、UAC 安全桌面等特殊桌面；
- macOS / Linux 未实测（本机为 Windows），透明/置顶按 AWT 能力检测降级，穿透按 13.3 降级；
- 工具栏“清空”无二次确认（与浏览器/Android 一致，清空不可撤销）。

### 13.9 测试与验证要点

- 新增 15 项 desktopTest（总计 107 项）：
  - `DesktopOverlayUiTest` 11 项：入口状态机（不支持 / 未共享 / 可开启 / 显示中 / 已隐藏）、穿透能力文案、观看/绘制背景 alpha、工具栏“编辑/完成”切换纯函数、Windows 专属穿透判断、多屏/负坐标 bounds、非法尺寸、工具栏位置、工具栏按屏幕缩放因子计算尺寸（1.0 / 1.5 / 2.0 与非法值）；
  - `DesktopOverlayLocalSubmitTest` 4 项：`desktop-overlay` 本地 start/move/end 写 store + WS 广播、双客户端撤销互不影响、清空 `by=desktop-overlay`、浏览器 hello 不能冒用 `desktop-overlay`；
- Windows 实机验证（本机 `:composeApp:run`）：开启置顶批注层、浏览器 WS 画矩形叠加显示、工具栏“编辑”后鼠标绘制并广播、`/frame.jpg` 含标注、撤销/清空同步、隐藏/恢复、停止共享自动移除、0 崩溃；证据见 `docs/PHASE3_ACCEPTANCE.md` 第 9 节。

### 13.10 未来可选：JNA 扩展穿透

当前观看模式仅**透明区域**（`alpha=0`）点击穿透；标注笔画区域（`alpha>0`）与工具栏仍会拦截点击。如需“观看模式下点击标注区域也穿透下层”，可通过引入 JNA 扩展：

- Windows：`GetWindowLong/SetWindowLong` 追加 `WS_EX_TRANSPARENT | WS_EX_LAYERED`（整个分层窗口不参与命中测试）；
- macOS：对 `NSWindow` 调用 `setIgnoresMouseEvents(true)`；
- Linux：按 X11 输入区域 / 合成器能力另议，跨平台一致性需单独验证。

本批**不引入**该依赖，列为未来可选增强（需先完成依赖评审与 macOS/Linux 实机验证）。

