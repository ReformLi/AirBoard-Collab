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
│  ├─ host/SharingHost.desktop.kt # 桌面共享宿主 + Phase 2 扩展点注释占位
│  ├─ platform/{LocalNetworkInfo,PortProbe,PlatformClock}.desktop.kt
│  └─ core/SecureRandom.desktop.kt
├─ commonTest/kotlin/com/hpu/airboard/         # 协议编解码、PairingCode、StrokeStore、服务契约（33 项）
└─ desktopTest/kotlin/com/hpu/airboard/server/ # 集成测试（4 项）、协议边界（6 项）、共用测试客户端
```

### 2.1 各 source set 职责

| Source set | 职责 | 禁止事项 |
| --- | --- | --- |
| `commonMain` | 协议模型与 JSON 配置、全局常量、配对码逻辑、`StrokeStore` 状态机、服务接口与帧缓存、Compose UI（`App`）、所有 `expect` 声明。只依赖 KMP 兼容库（Compose、Ktor Server 通用 API、serialization、coroutines）。 | 不引用 `android.*`、`java.*`、`javax.*` 或特定平台 GUI API。 |
| `androidMain` | `MainActivity`、`Application`、`AndroidManifest`、MediaProjection/ImageReader/Bitmap 实现、Android 网络安全信息、Android 专属权限与前台服务。 | 不复制协议/状态机逻辑；只实现 `actual` 与 Android 入口。 |
| `desktopMain` | 桌面 `main` 入口与窗口、桌面屏幕采集/JPEG 编码（Phase 1 已预实现，Phase 2 完善多屏/DPI/托盘）、JVM 网络信息与加密随机。 | 不改动浏览器协议；PC 端必须复用同一 `web/www/index.html`。 |
| `commonTest` | 对纯 Kotlin 逻辑做无平台依赖测试；通过 `:composeApp:desktopTest` 在 JVM 上执行。 | 不依赖 Android 框架或真实网络。 |
| `desktopTest` | 真实监听本地端口的 Ktor 服务集成测试、协议边界测试、共用 WebSocket 测试客户端，以及按 `AIRBOARD_RUN_REGRESSION=1` 门控的回归脚本用例。 | 不依赖 Android 真机；默认不要求 Node（门控用例跳过）。 |

### 2.2 expect/actual 清单

| 能力 | commonMain 声明 | Android actual | Desktop actual | 当前状态 |
| --- | --- | --- | --- | --- |
| 屏幕采集 | `interface ScreenCapture`（`state: StateFlow<CaptureState>`、`suspend start()`、`suspend stop()`、`latestFrame()`）+ `expect fun createScreenCapture(): ScreenCapture` | `AndroidScreenCapture`：MediaProjection + VirtualDisplay + ImageReader(RGBA_8888)，由前台服务 `ScreenCaptureService` 持有；含系统停止回调与尺寸变化重建 | `DesktopScreenCapture`：AWT `Robot` 定时抓取主屏（headless 返回 Failure） | **已实现** |
| 平台图像 | `expect class PlatformImage` | 包装 `android.graphics.Bitmap` | 包装 `java.awt.image.BufferedImage` | **已实现** |
| JPEG 编码 | `interface FrameEncoder { fun encodeJpeg(image, quality = 65, maxLongEdge = 960): EncodedJpeg? }` + `expect fun createFrameEncoder(): FrameEncoder` | `AndroidFrameEncoder`：最长边 ≤ 960 等比缩放 + `Bitmap.compress(JPEG, quality)` | `DesktopFrameEncoder`：`Graphics2D` 双线性缩放 + `ImageIO` JPEG 写入（显式质量） | **已实现** |
| 网络端口探测 | `expect fun probeTcpPortAvailable(host, port)` / `probeTcpConnect(host, port, timeoutMs)`（`platform/PortProbe.kt`） | `ServerSocket.bind` 预探测 + `Socket.connect` 确认监听 | 同构 JVM 实现 | **已实现** |
| 共享宿主 | `interface SharingHost` + `@Composable expect fun rememberSharingHost()`（`host/SharingHost.kt`） | `SharingHost.android.kt`：`RequestPermission`（POST_NOTIFICATIONS）+ `StartActivityForResult`（MediaProjection 授权）+ 启动前台服务 | `SharingHost.desktop.kt`：直接调用桌面采集 | **已实现** |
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
FrameEncoder.encodeJpeg(image, quality = 65, maxLongEdge = 960): EncodedJpeg?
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

- 发起端渲染层与浏览器渲染层共用同一份 `Stroke` 语义：按顺序重放全部笔画，`eraser` 使用 `BlendMode.Clear`（Compose）或 `destination-out`（Canvas）。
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
| 新增笔画 `startStroke` | 校验 `strokeId` 格式、`lineWidth ∈ {2,4,8}`、`tool` 枚举、点有限性；`strokeId` 已存在时同属主 → 幂等 `Duplicate`，他人 → `IdConflict`；达上限 → `LimitReached`；否则裁剪坐标并写入，`revision + 1`。 |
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
| 发起端标注 Canvas | 已实现：`AnnotationPreviewCard` 订阅 `StrokeSnapshot`，按浏览器同款归一化坐标/线宽规则绘制 pen/rect/arrow/eraser；`CompositingStrategy.Offscreen` + `BlendMode.Clear` 实现橡皮擦 | 仅应用内预览，不进入被采集帧；全屏悬浮层留待 Phase 3 |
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
| 屏幕采集与编码 | `desktopMain/capture/DesktopScreenCapture.kt`、`DesktopFrameEncoder.kt` | `java.awt.Robot` 采集主屏 + 最长边 960 / 质量 65 JPEG；Phase 2 扩展多屏与 DPI 适配 |
| 共享宿主 | `desktopMain/host/SharingHost.desktop.kt` | 直接驱动采集启动/停止；Phase 2 在注释占位处注入多屏/DPI/托盘回调 |
| 回归与验收 | `protocol/relay-regression.js`（基础 8 项 + `--edges` 6 项）、`docs/DEVICE_TEST_CHECKLIST.md` | 与 Android 共用同一脚本、同一浏览器页面与同一验收清单（P2-1..P2-4） |

### 9.3 需补齐点（Phase 2 实现范围）

| 补齐项 | 现状 | 目标 | 主要落点 |
| --- | --- | --- | --- |
| 多屏选择 | 仅抓取主屏 | 枚举屏幕并在首页/托盘选择采集目标屏幕，记录选中屏幕索引/边界 | `DesktopScreenCapture.desktop.kt`、`SharingHost.desktop.kt`、首页/托盘 UI |
| DPI 缩放 | 未区分逻辑/物理像素与 HiDPI 缩放 | 按目标屏 `GraphicsConfiguration` 的缩放与边界采集；输出帧最长边仍 ≤ 960、宽高比正确 | `DesktopScreenCapture.desktop.kt`、`DesktopFrameEncoder.desktop.kt` |
| macOS 屏幕录制权限 | 无授权弹窗，需系统设置授予屏幕录制权限 | 开始共享前检测权限并给出引导文案与“打开系统设置”入口；未授权时明确失败不静默采集 | `SharingHost.desktop.kt` + 平台检测 |
| Windows 防火墙 | 首次监听可能弹出入站提示 | 提示用户允许“专用网络”；端口冲突沿用 8080..8099 自动避让 | `App.kt` 提示条 / 文档 |
| 托盘常驻 | 关闭窗口即退出（`exitApplication`） | 最小化/关闭到托盘；托盘菜单提供开始共享/停止共享/显示窗口/退出；共享中关闭窗口保持服务 | `desktopMain/Main.kt`、`SharingHost.desktop.kt` 托盘回调占位 |
| 打包分发 | **已完成（批次 4）**：`nativeDistributions` 配置 `AirBoard` / `com.hpu.airboard`，版本取自 `AppConfig.APP_VERSION = 0.1.0`，图标由 Gradle 任务用 `BufferedImage/ImageIO` 生成 PNG/ICO/ICNS；新增 `packageDistribution` / `packagePortable` | 本机 Windows 已验证 `packagePortable` 产物（zip 约 64 MB）；`packageMsi` 因本机缺少 WiX 未生成，已给出清晰前置提示；不签名、不公证、不创建 Release、不上传产物 | `composeApp/build.gradle.kts`（`compose.desktop.application`） |

### 9.4 不变项（Phase 2 约束）

- 协议、错误码、关闭码、页面令牌语义与 `protocolVersion = 1` 不变；
- `web/www/index.html` 不新增 PC 专属分支，浏览器端不区分发起端平台；
- Android 侧采集、前台服务与 UI 行为不因 Phase 2 改动而回归；
- 桌面端“点击「开始共享」即开始采集”（无系统录屏授权弹窗的差异需在 UI 文案说明，不得静默采集）。
