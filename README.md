# AirBoard-Collab（同屏批注）

> **当前版本：`1.0.0`**（唯一来源 `composeApp/src/commonMain/kotlin/com/hpu/airboard/core/AppConfig.kt` 的 `APP_VERSION`，构建期自动同步到 Android `versionName`、桌面 `packageVersion` 与 `/status.version`）｜**状态：Phase 1–3 全部完成，进入 1.0.0 收尾**

## 1. 项目概述

**AirBoard-Collab（同屏批注）** 是一款纯局域网环境下的跨平台屏幕共享与实时批注协作工具。

核心定位：

- **发起端**：Android 手机 App 或 PC 桌面应用，负责屏幕采集、本地 HTTP/WebSocket 服务、配对码认证、标注叠加渲染。
- **接收端**：任意设备上的现代浏览器，无需安装任何应用；电脑、平板、手机、其他系统只要打开浏览器输入地址和配对码，即可观看并实时批注。
- **完全本地化**：画面与标注数据仅在局域网内点对点传输，不经过任何公网服务器。

**名称约定**：

- 仓库名：`AirBoard-Collab`
- 英文品牌：`AirBoard`
- 中文名：`同屏批注`
- Slogan：免安装的局域网同屏与实时批注工具

> 旧 HarmonyOS 仓库保留为协议与网页端参考实现，不再作为主开发方向；当前主开发转向 Android 发起端 + PC 发起端 + 浏览器接收端。

---

## 2. 端角色划分

| 端               | 角色                            | 说明                              |
| --------------- | ----------------------------- | ------------------------------- |
| **Android 发起端** | 屏幕采集 + 本地 HTTP/WS 服务 + 标注渲染   | Android 8.0+ 手机 App（已实现，含全屏悬浮批注层）         |
| **PC 发起端**      | 桌面屏幕采集 + 本地 HTTP/WS 服务 + 标注渲染 | Windows/macOS/Linux 桌面应用（已实现，含透明置顶批注层） |
| **浏览器接收端**      | 零安装观看 + 实时批注                  | 任意设备现代浏览器：PC、平板、手机、其他系统均可（已实现）         |
| **HarmonyOS 端** | 归档/参考实现                       | 保留已有协议与网页代码，不再主开发               |

---

## 3. 技术架构

### 3.1 总体链路

```text
发起端（Android App / PC 桌面应用，共用 Compose Multiplatform 单代码库）
  ├─ 屏幕采集
  │   ├─ Android：MediaProjection + VirtualDisplay + ImageReader(RGBA_8888)
  │   └─ PC：JVM 桌面屏幕采集（java.awt.Robot / 系统原生 API）
  ├─ JPEG 编码缓存最新帧
  ├─ 本地 HTTP 服务：/、/frame.jpg、/status
  ├─ 本地 WebSocket 服务：/ws（配对码认证 + 标注协议）
  └─ 发起端本地渲染标注（App 内 Canvas / 悬浮层 / 桌面叠加层）

接收端（任意设备浏览器）
  ├─ 访问 http://发起端IP:8080
  ├─ 输入 6 位配对码
  ├─ 轮询 /status 对比 frameSeq（动态 125ms / 静态 500ms 自适应），仅变化时按需拉取 /frame.jpg 显示画面
  └─ Canvas 画板绘制标注 → WebSocket 回传 → 发起端实时渲染
```

### 3.2 传输策略

- **第一阶段**：HTTP 轮询 JPEG（`/frame.jpg`）显示画面，WebSocket 承载标注信令；
- **第二阶段（已实现，Phase 3-2）**：静态屏幕按需推帧 —— 采集端 32×32 网格采样变化检测（阈值 0.2%，仅变化才编码并递增 `frameSeq`）、连续 10 次无变化后自适应降频（约 8fps → 1fps / 1000ms，变化后立即恢复并保持 5 秒恢复窗口）、无 WS 客户端且 15 秒内无 `/status`/`/frame.jpg` 请求时暂停采集与编码（保留最后一帧，新 HTTP/WS 请求立即唤醒）、浏览器轮询自适应（动态 125ms、连续 10 次 `frameSeq` 未变化后降为 500ms，变化立即恢复）且仅在变化时拉取 `/frame.jpg`；采集与管线采用固定周期节拍（扣除处理耗时）；详见 `docs/ARCHITECTURE.md` 第 11 节；
- **后续**：H.264 / WebRTC 低延迟推流评估结论为「以后再说（当前不实现）」，不得破坏现有 JSON 标注协议；决策记录见 `docs/H264_WEBRTC_EVAL.md`。

### 3.3 跨平台复用策略

- 共享协议：`protocol/PROTOCOL.md`；
- 共享浏览器接收端页面：`web/www/index.html`；
- 共享回归脚本：`protocol/relay-regression.js`；
- Android 与 PC 发起端采用 **Compose Multiplatform 单代码库**（`composeApp`）：协议模型、配置常量、内存状态机、HTTP/WS 服务、发起端 UI 均放在 `commonMain`；
- 平台差异（屏幕采集、JPEG 编码、局域网地址枚举、安全随机数）通过 `expect` / `actual` 隔离在 `androidMain` 与 `desktopMain`，两端遵循同一套 HTTP/WS 协议；
- 浏览器接收端完全不区分发起端是 Android 还是 PC。

---

## 4. 核心功能需求

### 4.1 发起端通用能力（Android / PC）

- **系统要求**：Android 8.0+（`minSdk 26`）可安装并使用屏幕共享、浏览器接收与标注回传；**全屏悬浮批注层自 Phase 3-2 子批次 0 起恢复为 Android 8.0（API 26）及以上全部支持**（不再按 Android 10 分流）。悬浮层**不使用 `FLAG_SECURE`**：悬浮层标注会被 `/frame.jpg` 采集，浏览器端会看到与本地渲染重合的标注（方案 A，当前已知设计；详见 `docs/ARCHITECTURE.md` 10.3）。
- **启动共享与授权**
  - 首页提供「开始共享」按钮；
  - Android：唤起系统 `MediaProjection` 录屏授权弹窗；
  - PC：按系统要求申请屏幕录制权限；
  - 用户允许后开始采集屏幕帧。
- **局域网服务**
  - 本地启动 HTTP 服务，默认端口 `8080`，冲突时自动避让；
  - 提供 `/`（内置浏览器接收端页面）、`/frame.jpg`（最新 JPEG 帧）、`/status`（状态 JSON）；
  - 提供 `/ws` WebSocket 服务，校验 6 位配对码；
  - 首页显示局域网 IP、端口与配对码，支持一键复制。
- **画面采集与编码**
  - Android：`MediaProjection` + `VirtualDisplay` + `ImageReader(RGBA_8888)`；
  - PC：桌面屏幕采集 API；
  - 限制最长边 1280px，JPEG 质量 80；
  - 只保留最新帧，不积压旧帧。
- **后台/保活**
  - Android：前台服务 + Android 14+ `foregroundServiceType="mediaProjection"`；
  - PC：后台运行、托盘/常驻通知或窗口最小化策略。
- **标注渲染**
  - 第一阶段：发起端应用内 Canvas 渲染浏览器回传的标注（已完成）；
  - 第二阶段：Android 全屏悬浮批注层 —— **Phase 3-1 已补全观看模式（Android 8.0 / API 26+ 全部支持；Phase 3-2 子批次 0 已恢复 Android 9 及以下支持）**（`SYSTEM_ALERT_WINDOW` + `TYPE_APPLICATION_OVERLAY` 透明全屏悬浮层，观看模式 `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE` 触摸穿透；**已移除 `FLAG_SECURE`（实测 Android 9 / Android 15 模拟器均整屏黑屏），采用方案 A：接受悬浮层标注被 `/frame.jpg` 采集并在浏览器端二次渲染（视觉验证与本地 canvas 重合、无明显重影）**；首页“悬浮批注层”卡片在用户手动授权后提供开启 / 关闭 / 隐藏开关，停止共享或系统结束投影时自动移除）；
  - **Phase 3-2 子批次 1 已实现悬浮层触摸绘制 + 模式切换 + 回传**：右下角独立悬浮工具栏（`TYPE_APPLICATION_OVERLAY` + `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`）提供“编辑 / 完成”模式切换、画笔 / 矩形 / 箭头 / 橡皮、线宽 2 / 4 / 8、撤销、清空；绘制模式移除主悬浮层 `FLAG_NOT_TOUCHABLE`（拦截触摸，保留 `FLAG_NOT_FOCUSABLE` 不抢焦点、不拦截系统返回 / 主页手势），退出后恢复触摸穿透；笔画经 `AirBoardController` 本地提交入口（固定 `clientId = "android-overlay"`）走与 WS 客户端相同的 `StrokeStore` + 广播路径，语义与浏览器一致（归一化坐标、线宽档位、四工具、撤销只删自己、清空全部）；**已知副作用：工具栏为独立悬浮窗口，会被 `/frame.jpg` 采集，浏览器端能在画面中看到工具栏，这是方案 A 的已知表现**（详见 `docs/ARCHITECTURE.md` 第 12 节、`docs/UI_DESIGN.md` 2.6）；PC 桌面透明置顶层已于 Phase 3-3 实现：AWT `JWindow` 全屏透明置顶窗口 + AWT 自绘工具栏，`clientId = "desktop-overlay"`，Windows 透明区域可点击穿透、绘制模式整窗命中，macOS / Linux 按能力检测并降级；详见 `docs/ARCHITECTURE.md` 第 13 节与 `docs/UI_DESIGN.md` 2.7；
  - 注意避免发起端采集到自己的标注层造成递归或重复画面，按平台处理（Android 8.0+ 统一采用方案 A：放弃 `FLAG_SECURE` 接受二次渲染 + 隐藏开关兜底；若要彻底去重可评估“web 端去重渲染”方案 B 见 `docs/WEB_DEDUP_DESIGN.md`；详见 `docs/ARCHITECTURE.md` 第 10 节）。
- **通知栏快捷操作（Android）**：前台服务通知提供「开启批注层 / 隐藏工具栏 / 显示工具栏 / 授权悬浮窗」Action，并根据授权与显隐状态动态更新 ContentText（`docs/UI_DESIGN.md` 2.8）。
- **悬浮框折叠 / 拖动 / 设置弹框**：Android 右下角悬浮工具栏支持折叠展开、长按拖动与左右边缘吸附、独立全屏设置弹框（6 色 / 线宽 2·4·8 / 面板透明度 30–100% / 清空图层）；PC 置顶工具栏支持拖动、悬停 450ms 自绘提示气泡、颜色/大小/透明度二级 hover 子框与位置持久化（`docs/UI_DESIGN.md` 2.6 / 2.7 / 2.9）。
- **批注层与工具栏拆开 + 首页双开关**：「隐藏批注层」通过 `permission_update.annotationsVisible` 跨端同步（含隐藏期间新连接补发）；「隐藏工具栏」为本地显隐。首页提供独立的「悬浮/置顶批注层」与「浏览器标注」开关，未共享时无二维码入口（`docs/UI_DESIGN.md` 2.5 / 2.7）。
- **配对二维码**：共享中地址行提供「二维码」芯片与「扫码配对」弹窗（180dp、白底黑码、4 模块静区），内容为 `http://<IP>:<port>/?code=<6位配对码>`；弹窗采用浮层方案，卡片高度与按钮位置不跳动。依赖 `com.google.zxing:core:3.5.3`（纯 Java，Android / Desktop 通用，无新增权限）。
- **首页地址样式**：局域网 URL 无框单行展示，宽屏 18sp、窄屏按可用宽度相对缩小（下限 11sp），不换行不省略；「复制」「二维码」并列 48dp 触摸目标。

### 4.2 浏览器接收端（设备不限）

- **系统要求**：支持 HTML5 Canvas、WebSocket 的现代浏览器（Chrome / Edge / Firefox / Safari）；Android Chrome 全屏支持 `screen.orientation.lock`，iOS Safari 与桌面静默降级；软件要求见 4.1 Android 8.0+（`minSdk 26`）。
- 访问 `http://发起端IP:8080`，输入 6 位配对码完成认证；或扫描发起端二维码打开 `?code=<6位配对码>` **自动配对**（`history.replaceState` 清参；失败显示遮罩与错误提示；已认证时忽略 `?code=`）；
- 显示实时画面（轮询 `/status`：动态 125ms / 静态 500ms 自适应，仅 `frameSeq` 变化时拉取 `/frame.jpg`）；
- 上层叠加透明 `<canvas>` 画板；
- 工具栏支持：画笔、矩形、箭头、橡皮擦、撤销、清空、线宽、6 色调色板；
- 通过 WebSocket 发送/接收标注信令；显示连接状态、自动重连；支持鼠标与触摸操作；
- 接收发起端 `allowAnnotation` / `annotationsVisible` 同步，只读与批注层隐藏态统一置灰；
- **全屏 + 手势**：全屏观看时右侧竖排悬浮工具栏（折叠＝主按钮，展开＝工具/撤销/设置/横竖屏转换/退出全屏）；非编辑态支持滚轮缩放、拖动平移、双击还原与双指捏合，标注坐标按视角反变换；
- **导出 PNG**：底部横条（最右独立导出组）与全屏悬浮工具栏展开态（撤销与设置之间）各提供导出按钮；按帧原始分辨率导出当前画面 + 标注，**忽略当前缩放/平移**，遵循「所见即所得」（发起端隐藏批注层时不含标注）；文件名 `airboard-<YYYYMMDD-HHMMSS>.png`；无画面时禁用、导出期间 busy 防连点；iOS Safari 降级新标签打开 +「已在新标签打开，长按图片保存」。
- 在 PC、平板、手机浏览器上均可使用。

### 4.3 通信协议（复用现有 PROTOCOL.md）

保留现有接口与信令，不破坏已有回归脚本：

| 类型    | 路径 / 消息                                 | 说明                                    |
| ----- | --------------------------------------- | ------------------------------------- |
| HTTP  | `/`、`/index.html`                       | 内置浏览器接收端页面                            |
| HTTP  | `/frame.jpg`                            | 最新一帧 JPEG（无帧时 503）                    |
| HTTP  | `/status`                               | 运行状态、帧计数、端口、地址等 JSON                  |
| WS    | `/ws`                                   | 标注与协作信令通道                             |
| WS 消息 | `hello`                                 | 配对码校验后的会话信息与 clientId                 |
| WS 消息 | `state_snapshot`                        | 新客户端加入时的全量有效笔画快照                      |
| WS 消息 | `draw_start` / `draw_move` / `draw_end` | 笔画增量                                  |
| WS 消息 | `draw_relay`                            | 多客户端互看转发                              |
| WS 消息 | `clear_all` / `clear_ack`               | 清空画布                                  |
| WS 消息 | `permission_update`                     | 发起端允许/禁止浏览器标注                         |
| 字段    | `lineWidth`                             | 线宽，支持 2 / 4 / 8 等档位                   |
| 字段    | `tool`                                  | `pen` / `rect` / `arrow` / `eraser` 等 |

详细字段、示例、顺序保证与扩展长度处理见 `protocol/PROTOCOL.md`。

---

## 5. 权限与合规说明

### Android 发起端权限

| 权限                                    | 用途                   | 说明                         |
| ------------------------------------- | -------------------- | -------------------------- |
| `INTERNET`                            | 本地 HTTP/WS 服务与局域网通信  | 普通权限                       |
| `FOREGROUND_SERVICE`                  | 前台服务保活               | 普通权限                       |
| `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Android 14+ 媒体投影前台服务 | 必须与 `mediaProjection` 类型匹配 |
| `POST_NOTIFICATIONS`                  | Android 13+ 前台服务通知   | 运行时动态申请                    |
| `SYSTEM_ALERT_WINDOW`                 | 全屏悬浮批注层 + 右下角绘制工具栏（Phase 3-1 启用观看模式；Phase 3-2 子批次 1 启用悬浮层触摸绘制；**Android 8.0+** 全部支持；不使用 `FLAG_SECURE`） | 特殊权限，引导用户到系统设置手动开启（不静默申请、不自动跳转）；API 25 及以下仅保留安全拒绝兜底（minSdk 26 下不可达） |

### PC 发起端权限

- 屏幕采集权限由操作系统管理（如 macOS 屏幕录制权限、Windows 图形捕获权限/隐私设置）；
- 本地监听端口可能触发防火墙提示，需要引导用户允许局域网访问。

### 合规原则

- 屏幕采集必须由用户主动点击「开始共享」并确认系统授权；
- 所有画面与标注数据仅在局域网内传输，不经过公网服务器；
- 不收集、不上传用户隐私数据；
- 应用定位为「局域网演示、远程指导与协作批注工具」；
- 隐私政策中明确说明数据仅本地点对点传输，应用不收集个人信息。

---

## 6. 开发路线图（Phase 1–3 全部完成）

> 当前里程碑：**`1.0.0` 收尾**。175 项单测、8+14 项协议回归、`assembleDebug` 与四端真机/浏览器实测全绿；仅保留第 12 节已知限制与残留 TODO。

### Phase 1：Android 发起端 + 浏览器接收端最小闭环 ✅ 已完成

- 初始化 `AirBoard-Collab` 仓库结构，迁入协议文档、网页接收端、回归脚本与 UI 规范；
- 新建 Android Kotlin 发起端工程，实现 `MediaProjection` + `ImageReader` 屏幕采集与 JPEG 编码；
- 实现本地 HTTP 服务（`/`、`/frame.jpg`、`/status`）与 WebSocket 服务（`/ws`、6 位配对码、标注协议）；
- 首页显示局域网 IP、配对码、服务状态；
- 验收：`docs/PHASE1_ACCEPTANCE.md`（自动化证据通过；真机与浏览器联调见后续验收记录）。

### Phase 2：PC 发起端接入 ✅ 已完成

- 技术选型：Compose Multiplatform 单代码库（Android + Desktop JVM，Kotlin）；
- 实现 PC 桌面屏幕采集（`java.awt.Robot` / 系统原生 API）与 JPEG 编码；
- 复用同一套 HTTP/WS 协议与 `web/www/index.html`；
- PC 发起端提供局域网地址与配对码展示、桌面托盘、安装包/便携包打包（`packageDistribution` / `packagePortable`）；
- 验收：`docs/PHASE2_PLAN.md`、`docs/UI_ACCEPTANCE_PHASE4.md`。

### Phase 3：悬浮/叠加批注与性能优化 ✅ 已完成

- Android 全屏悬浮批注层（Phase 3-1 观看模式、**Android 8.0+**；Phase 3-2 子批次 0 恢复 Android 9 支持；不使用 `FLAG_SECURE`，方案 A 接受标注被采入 `/frame.jpg`）；
- **Android 悬浮层触摸绘制 + 模式切换 + 回传（Phase 3-2 子批次 1）**：独立悬浮工具栏（编辑 / 完成 + 四工具 + 线宽 2/4/8 + 撤销 + 清空、折叠/拖动/吸附/设置弹框）、观看 / 绘制模式切换（只改窗口 flags 不重建窗口）、本地提交走 `StrokeStore` + 广播（`clientId = "android-overlay"`）；Android 14+ 旋转采集修复（`VirtualDisplay.resize`）；
- **PC 桌面透明置顶批注层（Phase 3-3）**：AWT `JWindow` 全屏透明置顶窗口 + AWT 自绘工具栏（含 hover 二级子框与提示气泡），观看模式 Windows 透明区域点击穿透、绘制模式整窗命中；本地提交走同一 `StrokeStore` + 广播（`clientId = "desktop-overlay"`）；停止共享自动移除；**Windows 实测通过，macOS / Linux 按能力检测降级、未实测**；
- **变化检测按需推帧（Phase 3-2）**：32×32 网格变化检测、自适应降频、无客户端暂停采集、浏览器按 `frameSeq` 跳过 `/frame.jpg`；
- **UI 统一与交互增强（Phase 4–5）**：通知栏快捷操作、首页双开关与无框地址、批注层/工具栏拆开、浏览器全屏+手势+导出 PNG、配对二维码；
- **H.264 / WebRTC 低延迟推流**：评估结论「以后再说（当前不实现）」，见 `docs/H264_WEBRTC_EVAL.md`；
- 隐私政策、应用简介、签名与上架材料：当前仅提供未签名/未公证的本地构建产物，详见第 11.4 节。

---

## 7. 仓库结构

```text
AirBoard-Collab/
├─ README.md                       # 项目总览、功能、路线图、文档索引与已知限制
├─ .gitignore
├─ gradle.properties
├─ settings.gradle.kts
├─ build.gradle.kts
├─ gradlew / gradlew.bat
├─ gradle/
│  ├─ libs.versions.toml           # 依赖与版本目录（含 zxing-core 3.5.3）
│  └─ wrapper/                     # gradle-wrapper.jar / .properties
├─ composeApp/                     # 发起端（Android + Desktop JVM 单代码库）
│  ├─ build.gradle.kts             # 版本号单一来源读取 + generateWebAssets + generatePackagingIcons
│  │                               # + packageDistribution / packagePortable
│  └─ src/
│     ├─ commonMain/kotlin/com/hpu/airboard/
│     │  ├─ App.kt / BoardStrokeDrawing.kt    # Compose 首页（地址/二维码/双开关/标注预览）
│     │  ├─ core/{AppConfig,PairingCode,StrokeStore,BoardStrokeRenderer}.kt
│     │  ├─ protocol/ProtocolModels.kt
│     │  ├─ capture/{ScreenCapture,FrameEncoder,FrameChangeDetector,FramePushPolicy}.kt
│     │  ├─ platform/{LocalNetworkInfo,PortProbe,PlatformClock}.kt
│     │  ├─ server/{ServerContract,FrameTokenStore,KtorAirBoardServer}.kt
│     │  └─ host/{SharingHost,AirBoardController,AirBoardRuntime,PlatformSharingControls,
│     │           FloatingOverlayDraw,FloatingOverlayUi,FloatingOverlaySettings,
│     │           OverlayNotificationUi,PairingQr,PairingQrCodeImage}.kt
│     ├─ commonTest/kotlin/com/hpu/airboard/  # 协议/配对码/状态机/服务契约单测
│     ├─ desktopTest/kotlin/com/hpu/airboard/ # 175 项单测：UI 状态机/悬浮层/服务集成/
│     │                                       # 协议回归 8+14 门控用例
│     ├─ androidMain/               # MainActivity、AirBoardApplication、ScreenCaptureService、
│     │                             # AndroidManifest、res/drawable 图标、expect actual、
│     │                             # overlay/：Android 悬浮层与设置弹框
│     └─ desktopMain/               # 入口 Main.kt、Robot 采集 / ImageIO 编码、托盘 DesktopTray、
│                                   # expect actual、overlay/：PC 桌面置顶批注层
│                                   # （AWT JWindow + 自绘工具栏 + hover 子框）
├─ protocol/
│  ├─ PROTOCOL.md                  # HTTP 接口与 WebSocket 标注协议（含 frame token 约定）
│  ├─ relay-regression.js          # 基础 8 场景；--edges 追加 6 个协议边界场景
│  ├─ package.json / package-lock.json
│  └─ node_modules/                # 本地依赖，不入库
├─ web/
│  └─ www/index.html               # 浏览器接收端页面（全屏+手势+导出 PNG+?code= 自动配对）
├─ docs/
│  ├─ ARCHITECTURE.md / UI_DESIGN.md / DEVICE_TEST_CHECKLIST.md
│  ├─ PHASE1_ACCEPTANCE.md / PHASE2_PLAN.md / PHASE3_ACCEPTANCE.md
│  ├─ UI_AUDIT_PHASE0.md / UI_ACCEPTANCE_PHASE4.md / UI_ACCEPTANCE_PHASE5.md
│  ├─ H264_WEBRTC_EVAL.md / WEB_DEDUP_DESIGN.md
│  └─ screenshots/group1..group19b/  # 各批次四端验收截图（本地保留，.gitignore 忽略不入库）
└─ tools/                          # 辅助脚本目录
```

---

## 8. 文档索引

| 文档 | 说明 |
| --- | --- |
| `protocol/PROTOCOL.md` | HTTP 接口与 WebSocket 标注协议（含 `permission_update.annotationsVisible`） |
| `protocol/relay-regression.js` | 多客户端标注/快照/撤销/重连回归脚本（基础 8 场景，`--edges` 追加 6 个边界场景） |
| `web/www/index.html` | 浏览器接收端页面（全屏、手势、导出 PNG、`?code=` 自动配对） |
| `docs/ARCHITECTURE.md` | 端角色、模块边界、跨平台复用策略、按需推帧与悬浮/置顶批注层设计 |
| `docs/UI_DESIGN.md` | UI 视觉、组件清单、文案基线与交互规范（含二维码与导出 PNG） |
| `docs/DEVICE_TEST_CHECKLIST.md` | 真机与浏览器联调验收清单（顶部含回归脚本两种运行方式；第 15 节二维码与导出 PNG） |
| `docs/PHASE1_ACCEPTANCE.md` | Phase 1 验收记录（自动化证据与真机待测项） |
| `docs/PHASE2_PLAN.md` | Phase 2 验收项、实现任务清单与打包分发记录 |
| `docs/PHASE3_ACCEPTANCE.md` | Phase 3 验收记录（悬浮批注层、方案 A 决策、按需推帧与 PC 置顶批注层） |
| `docs/UI_AUDIT_PHASE0.md` | Phase 0 UI 审计问题清单（D01–D51） |
| `docs/UI_ACCEPTANCE_PHASE4.md` | Phase 4 UI 统一验收记录 |
| `docs/UI_ACCEPTANCE_PHASE5.md` | Phase 5 逐批验收记录与最终汇总（第 15–18 节） |
| `docs/H264_WEBRTC_EVAL.md` | H.264 / WebRTC 低延迟推流评估决策记录（结论「以后再说」） |
| `docs/WEB_DEDUP_DESIGN.md` | 长期备选方案设计：web 端去重渲染的协议候选与风险（仅设计，未实施） |
| `docs/screenshots/` | `group1`–`group19b` 各批次 Android / PC / 浏览器验收截图与对比图（本地保留，`.gitignore` 忽略不入库） |

---

## 9. 验收标准（Phase 1）

> 状态说明：Phase 1–3 已完成，以下 7 项均已在自动化与 Android 真机 / Chrome 浏览器实测中通过；初始 `[ ] 真机待测` 勾选记录见 `docs/PHASE1_ACCEPTANCE.md`，后续真机与浏览器验收证据见 `docs/PHASE3_ACCEPTANCE.md`、`docs/UI_ACCEPTANCE_PHASE5.md` 与 `docs/screenshots/`。

1. Android 真机安装并启动 App，点击「开始共享」后出现系统录屏授权；✅ 已验收
2. 授权后，首页显示局域网 IP、端口与 6 位配对码；✅ 已验收
3. 同 Wi-Fi 下，任意设备浏览器访问 `http://手机IP:8080`，输入配对码后可看到实时画面；✅ 已验收
4. 浏览器端画笔/矩形/箭头/橡皮擦/撤销/清空/线宽操作正常；✅ 已验收
5. 浏览器标注通过 WebSocket 回传到 Android，并在 App 内画布上实时渲染；✅ 已验收
6. 多浏览器客户端互看与快照同步正常；✅ 已验收
7. 断开重连后不重复渲染、不丢失已有画布状态；✅ 已验收

---

## 10. 验收标准（Phase 2 补充）

1. PC 发起端启动后，展示局域网 IP、端口与配对码；
2. 同 Wi-Fi 下，任意设备浏览器访问 `http://PC-IP:8080`，输入配对码后可看到 PC 桌面实时画面；
3. 浏览器端标注能回传到 PC 发起端并渲染；
4. Android 与 PC 发起端切换时，浏览器接收端协议与页面无需改动。

---

## 11. 桌面端打包（Phase 2 批次 4）

> 打包脚本使用 Compose Multiplatform 的 `nativeDistributions`（底层调用 JDK 内置 `jpackage`），版本号唯一来源为 `commonMain/core/AppConfig.kt` 的 `APP_VERSION`（当前 `1.0.0`），构建期自动同步到 `packageVersion` 与 Android `versionName`。

### 11.1 环境要求

- **JDK 21**（`jpackage` 与 `jlink` 已随 JDK 21 内置；本机验证版本 `C:\Program Files\Java\jdk-21.0.6`）；
- 打包前将 `JAVA_HOME` 指向 JDK 21（Android Studio 自带 JBR 不含 `jpackage`，不能用于打包）；
- Windows 生成 `.msi/.exe` 安装包需要 **WiX Toolset 3.x**：安装后设置环境变量 `WIX_PATH` 指向 WiX `bin` 目录，或把 `wix311-binaries.zip` 放到 `$GRADLE_USER_HOME/compose-jb/wix311.zip`，或允许访问 GitHub 并追加 `-Pairboard.allowWixDownload=true` 让 Compose 自动下载；
- macOS 生成 `.dmg`、Linux 生成 `.deb` 需在对应系统上执行（不支持跨平台交叉打包）。

### 11.2 构建命令（按操作系统）

Windows（PowerShell）：

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21.0.6"
# 统一入口：Windows 调 packageMsi（需要 WiX），macOS 调 packageDmg，Linux 调 packageDeb
.\gradlew.bat :composeApp:packageDistribution
# 免安装便携包（app-image + zip，不需要 WiX）
.\gradlew.bat :composeApp:packagePortable
# 直接调用平台格式任务（其他平台会自动跳过）
.\gradlew.bat :composeApp:packageMsi
```

macOS / Linux（Git Bash）：

```bash
export JAVA_HOME="<JDK 21 路径>"
./gradlew :composeApp:packageDistribution
./gradlew :composeApp:packagePortable
# 直接任务：macOS :composeApp:packageDmg；Linux :composeApp:packageDeb
```

> 离线构建或首次打包时，Compose 需要解析 `gradle-plugin-internal-jdk-version-probe`（构建期探针），请保证可访问 Maven Central，或提前在联网环境缓存到 `GRADLE_USER_HOME` 后再使用 `--offline`。

### 11.3 产物路径

| 类型 | 路径 | 说明 |
| --- | --- | --- |
| 免安装便携包 | `composeApp/build/compose/binaries/main/portable/AirBoard-<version>-<os>-<arch>.zip` | 解压后运行 `AirBoard/AirBoard.exe`（macOS 为 `AirBoard.app`，Linux 为可执行文件） |
| app-image | `composeApp/build/compose/binaries/main/app/AirBoard/` | jpackage 生成的免安装应用目录（含 `runtime/` 精简 JRE） |
| Windows 安装包 | `composeApp/build/compose/binaries/main/msi/AirBoard-<version>.msi` | 需 WiX；本机无 WiX 时任务给出清晰错误 |
| macOS 安装包 | `composeApp/build/compose/binaries/main/dmg/AirBoard-<version>.dmg` | 仅 macOS 可构建 |
| Linux 安装包 | `composeApp/build/compose/binaries/main/deb/` | 仅 Linux 可构建，包名 `com.hpu.airboard` |

- 打包产物位于 `composeApp/build/` 下，已被 `.gitignore` 忽略，**不提交仓库**；
- **不提供预编译安装包下载**，需按上述命令自行构建。

### 11.4 未签名说明与首次运行提示

- 所有安装包/便携包均**未签名、未公证**，仅用于本地验证与自用分发；
- **Windows**：首次运行 `AirBoard.exe` 或安装 MSI 可能出现 SmartScreen 提示“Windows 已保护你的电脑 / 未知发布者”，需点击“更多信息 → 仍要运行”；
- **macOS**：未签名且未公证，首次打开会被 Gatekeeper 阻止，需在“系统设置 → 隐私与安全性”点击“仍要打开”，或右键应用选择“打开”；
- **Linux**：`.deb` 未指定签名仓库，`dpkg -i` 安装；桌面托盘在 GNOME 上可能需要 AppIndicator 扩展，无托盘时自动降级为两选项关窗；
- **已知限制**：Android `versionName`、桌面 `packageVersion` 与 macOS `packageVersion`/`packageBuildVersion` 均同源 `APP_VERSION = 1.0.0`（早期 0.x 时代的 macOS 主版本回退特例已移除）；音视频/图像采集依赖桌面环境；`packagePortable` 仅生成当前 OS/架构产物。

---

## 12. 已知限制与残留 TODO

| 项 | 说明 | 来源 / 建议时机 |
| --- | --- | --- |
| macOS / Linux 透明穿透未实测 | PC 置顶批注层仅 Windows 实测通过；macOS / Linux 按能力检测降级，透明区域可能无法点击穿透下层，需先隐藏再操作 | `docs/DEVICE_TEST_CHECKLIST.md` 第 10 节、`docs/UI_ACCEPTANCE_PHASE5.md` 18.6；跨平台发布前补测 |
| iOS 实体机下载降级未实测 | 浏览器导出 PNG 在 iOS Safari（含 iPadOS 伪装 Mac）走新标签打开 +「长按图片保存」，双降级逻辑已按 UA 实现，但尚无线下 iOS 实体机实测；桌面 Chrome `a.download` 路径已验证 | `docs/UI_DESIGN.md` 3.13、`docs/UI_ACCEPTANCE_PHASE5.md` 18.6；iOS 真机补测 |
| PC 编辑态全屏拦截鼠标（预期行为） | 绘制态 AWT 置顶窗口整窗命中，无法用鼠标点击下层首页开关；「隐藏工具栏时退出编辑」由 commonMain 状态机与单测保证，PC 真机已验证 | `docs/UI_ACCEPTANCE_PHASE5.md` 17.6 / 18.6；设计预期，不修复 |
| 横竖屏 lock 在 iOS / 桌面静默降级 | `screen.orientation.lock` 仅 Android Chrome 等全屏环境生效；iOS Safari 无 API、桌面浏览器拒绝，均静默降级并禁用「横竖屏转换」按钮 | `docs/UI_DESIGN.md` 3.7、`docs/DEVICE_TEST_CHECKLIST.md` 13.2；平台限制 |
| H.264 / WebRTC 低延迟推流 | 评估结论「以后再说（当前不实现）」；现网 JPEG 按需推帧满足局域网演示与批注场景 | `docs/H264_WEBRTC_EVAL.md`；视后续延迟需求重开 |
| 方案 A 二次渲染 | 为兼容 Android 8.0+ 放弃 `FLAG_SECURE`，悬浮层标注与工具栏会被 `/frame.jpg` 采入并在浏览器端二次渲染；首页提供「隐藏批注层」开关兜底，web 端去重（方案 B）仅设计未实施 | `docs/ARCHITECTURE.md` 第 10 节、`docs/WEB_DEDUP_DESIGN.md`；视觉不可接受时再评估 |
| 旧截图待补拍 | `group18b/10`–`13` 通知栏截图仍显示微调前 Action 文案（含「悬浮」），首页截图仍显示去框前的地址胶囊（14sp）；实现已更新 | `docs/UI_ACCEPTANCE_PHASE5.md` 17.6 / 18.6；如需宣传图可统一补拍 |
| 未签名 / 未公证安装包 | 桌面安装包与便携包仅用于本地验证与自用分发，Windows SmartScreen / macOS Gatekeeper 需手动放行 | 第 11.4 节；正式分发前需签名与公证 |
