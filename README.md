# AirBoard-Collab（同屏批注）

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
| **Android 发起端** | 屏幕采集 + 本地 HTTP/WS 服务 + 标注渲染   | Android 手机 App，第一阶段优先落地         |
| **PC 发起端**      | 桌面屏幕采集 + 本地 HTTP/WS 服务 + 标注渲染 | Windows/macOS/Linux 桌面应用，第二阶段接入 |
| **浏览器接收端**      | 零安装观看 + 实时批注                  | 任意设备浏览器：PC、平板、手机、其他系统均可         |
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
  ├─ 轮询或按需拉取 /frame.jpg 显示画面
  └─ Canvas 画板绘制标注 → WebSocket 回传 → 发起端实时渲染
```

### 3.2 传输策略

- **第一阶段**：HTTP 轮询 JPEG（`/frame.jpg`）显示画面，WebSocket 承载标注信令；
- **第二阶段（已实现，Phase 3-2）**：静态屏幕按需推帧 —— 采集端 32×32 网格采样变化检测（仅变化才编码并递增 `frameSeq`）、连续无变化后自适应降频（约 8fps → 2fps，变化后 5 秒恢复窗口）、无 WS 客户端且 15 秒内无 `/status`/`/frame.jpg` 请求时暂停采集与编码（保留最后一帧）、浏览器每 500ms 轮询 `/status` 对比 `frameSeq` 仅在变化时拉取 `/frame.jpg`；详见 `docs/ARCHITECTURE.md` 第 11 节；
- **后续**：评估 H.264 / WebRTC 低延迟推流，但不得破坏现有 JSON 标注协议。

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
  - 限制最长边约 960px，JPEG 质量约 60–70；
  - 只保留最新帧，不积压旧帧。
- **后台/保活**
  - Android：前台服务 + Android 14+ `foregroundServiceType="mediaProjection"`；
  - PC：后台运行、托盘/常驻通知或窗口最小化策略。
- **标注渲染**
  - 第一阶段：发起端应用内 Canvas 渲染浏览器回传的标注（已完成）；
  - 第二阶段：Android 全屏悬浮批注层 —— **Phase 3-1 已补全观看模式（Android 8.0 / API 26+ 全部支持；Phase 3-2 子批次 0 已恢复 Android 9 及以下支持）**（`SYSTEM_ALERT_WINDOW` + `TYPE_APPLICATION_OVERLAY` 透明全屏悬浮层，观看模式 `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE` 触摸穿透；**已移除 `FLAG_SECURE`（实测 Android 9 / Android 15 模拟器均整屏黑屏），采用方案 A：接受悬浮层标注被 `/frame.jpg` 采集并在浏览器端二次渲染（视觉验证与本地 canvas 重合、无明显重影）**；首页“悬浮批注层”卡片在用户手动授权后提供开启 / 关闭 / 隐藏开关，停止共享或系统结束投影时自动移除）；
  - **Phase 3-2 子批次 1 已实现悬浮层触摸绘制 + 模式切换 + 回传**：右下角独立悬浮工具栏（`TYPE_APPLICATION_OVERLAY` + `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL`）提供“编辑 / 完成”模式切换、画笔 / 矩形 / 箭头 / 橡皮、线宽 2 / 4 / 8、撤销、清空；绘制模式移除主悬浮层 `FLAG_NOT_TOUCHABLE`（拦截触摸，保留 `FLAG_NOT_FOCUSABLE` 不抢焦点、不拦截系统返回 / 主页手势），退出后恢复触摸穿透；笔画经 `AirBoardController` 本地提交入口（固定 `clientId = "android-overlay"`）走与 WS 客户端相同的 `StrokeStore` + 广播路径，语义与浏览器一致（归一化坐标、线宽档位、四工具、撤销只删自己、清空全部）；**已知副作用：工具栏为独立悬浮窗口，会被 `/frame.jpg` 采集，浏览器端能在画面中看到工具栏，这是方案 A 的已知表现**（详见 `docs/ARCHITECTURE.md` 第 12 节、`docs/UI_DESIGN.md` 2.6）；PC 桌面透明置顶层已于 Phase 3-3 实现：AWT `JWindow` 全屏透明置顶窗口 + AWT 自绘工具栏，`clientId = "desktop-overlay"`，Windows 透明区域可点击穿透、绘制模式整窗命中，macOS / Linux 按能力检测并降级；详见 `docs/ARCHITECTURE.md` 第 13 节与 `docs/UI_DESIGN.md` 2.7；
  - 注意避免发起端采集到自己的标注层造成递归或重复画面，按平台处理（Android 8.0+ 统一采用方案 A：放弃 `FLAG_SECURE` 接受二次渲染 + 隐藏开关兜底；若要彻底去重可评估“web 端去重渲染”方案 B 见 `docs/WEB_DEDUP_DESIGN.md`；详见 `docs/ARCHITECTURE.md` 第 10 节）。

### 4.2 浏览器接收端（设备不限）

- 访问 `http://发起端IP:8080`；
- 输入 6 位配对码完成认证；
- 显示实时画面；
- 上层叠加透明 `<canvas>` 画板；
- 工具栏支持：画笔、矩形、箭头、橡皮擦、撤销、清空、线宽；
- 通过 WebSocket 发送/接收标注信令；
- 显示连接状态、自动重连；
- 支持鼠标与触摸操作；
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

## 6. 开发路线图

### Phase 1：Android 发起端 + 浏览器接收端最小闭环（当前优先）

- 初始化 `AirBoard-Collab` 仓库结构；
- 迁入协议文档、网页接收端、回归脚本、UI 规范；
- 新建 Android Kotlin 发起端工程；
- 实现 `MediaProjection` + `ImageReader` 屏幕采集与 JPEG 编码；
- 实现本地 HTTP 服务：`/`、`/frame.jpg`、`/status`；
- 实现本地 WebSocket 服务：`/ws`、6 位配对码、标注协议；
- 首页显示局域网 IP、配对码、服务状态；
- 第一阶段暂不做全屏悬浮窗；
- 验收：Android 真机 + 同 Wi-Fi 任意浏览器访问，能看到实时画面，浏览器画笔标注能回传到 Android 端渲染。

### Phase 2：PC 发起端接入

- 评估 PC 发起端技术选型：Electron / Tauri / 原生；
- 实现 PC 桌面屏幕采集；
- 复用同一套 HTTP/WS 协议与 `web/www/index.html`；
- PC 发起端提供局域网地址与配对码展示；
- 验收：PC 发起端 + 同 Wi-Fi 任意浏览器访问，能看画面、能标注回传。

### Phase 3：悬浮/叠加批注与性能优化

- Android 增加 `SYSTEM_ALERT_WINDOW` + `TYPE_APPLICATION_OVERLAY` 全屏悬浮批注层（Phase 3-1 观看模式已实现，**Android 8.0+**；Phase 3-2 子批次 0 已恢复 Android 9 支持；不使用 `FLAG_SECURE`，方案 A 接受标注被采入 `/frame.jpg`）；
- **Android 悬浮层触摸绘制 + 模式切换 + 回传（已实现，Phase 3-2 子批次 1）**：独立悬浮工具栏（编辑 / 完成 + 四工具 + 线宽 2/4/8 + 撤销 + 清空）、观看 / 绘制模式切换（只改窗口 flags 不重建窗口）、本地提交走 `StrokeStore` + 广播（`clientId = "android-overlay"`）、与浏览器语义一致；已知工具栏会被采入 `/frame.jpg`；Android 14+ 旋转采集修复（复用 `VirtualDisplay.resize` 替代重复 `createVirtualDisplay`）；
- **PC 桌面透明置顶批注层（已实现，Phase 3-3）**：AWT `JWindow` 全屏透明置顶窗口 + AWT 自绘工具栏（视角/工具/线宽/撤销/清空/编辑完成，规范与 Android 悬浮层一致）；观看模式 Windows 透明区域点击穿透，绘制模式整窗命中；本地提交走同一 `StrokeStore` + 广播（`clientId = "desktop-overlay"`）；停止共享自动移除；透明能力不支持时降级为“不支持”提示。**Windows 实测通过，macOS / Linux 透明与置顶按能力检测、点击穿透预期不可用（需先隐藏再操作下层），未实测**；
- 静态屏幕按需推帧（已实现，Phase 3-2：变化检测、跳过不变帧、自适应降频、无客户端暂停采集、浏览器端按 `frameSeq` 跳过 `/frame.jpg` 请求）；
- 评估 H.264 / WebRTC 低延迟推流；
- 完善工具栏、视觉设计与多设备适配；
- 准备隐私政策、应用简介、签名与上架材料。

---

## 7. 仓库结构

```text
AirBoard-Collab/
├─ README.md
├─ .gitignore
├─ gradle.properties
├─ settings.gradle.kts
├─ build.gradle.kts
├─ gradlew / gradlew.bat
├─ gradle/
│  ├─ libs.versions.toml
│  └─ wrapper/
├─ composeApp/                     # 发起端（Android + Desktop JVM 单代码库）
│  ├─ build.gradle.kts             # generateWebAssets + generatePackagingIcons + packageDistribution/packagePortable
│  └─ src/
│     ├─ commonMain/kotlin/com/hpu/airboard/
│     │  ├─ App.kt                 # Compose 首页（真实状态绑定/复制/标注开关/Canvas 标注预览）
│     │  ├─ protocol/ProtocolModels.kt
│     │  ├─ core/{AppConfig,PairingCode,StrokeStore}.kt
│     │  ├─ capture/{ScreenCapture,FrameEncoder}.kt       # expect 接口与工厂
│     │  ├─ platform/{LocalNetworkInfo,PortProbe,PlatformClock}.kt
│     │  ├─ server/{ServerContract,FrameTokenStore,KtorAirBoardServer}.kt
│     │  └─ host/{SharingHost,AirBoardController,AirBoardRuntime}.kt
│     ├─ commonTest/kotlin/com/hpu/airboard/   # 协议/配对码/状态机/服务契约单测（33 项）
│     ├─ desktopTest/kotlin/com/hpu/airboard/server/
│     │  ├─ TestWsClient.kt                    # 测试共用 WebSocket 客户端
│     │  ├─ KtorAirBoardServerIntegrationTest.kt  # HTTP/WS 集成测试 + 门控回归脚本用例（4 项）
│     │  └─ KtorAirBoardServerEdgeTest.kt         # 协议边界自动化（6 项）
│     ├─ androidMain/              # MainActivity、AirBoardApplication、ScreenCaptureService、
│     │                            # AndroidManifest、自适应图标/字符串资源、expect actual
│     └─ desktopMain/              # 桌面入口 Main.kt、Robot 采集/ImageIO 编码、
│                                  # DesktopSharingHost、tray/DesktopTray.kt、expect actual
│                                  # overlay/：PC 桌面置顶批注层（AWT JWindow + 自绘工具栏）
├─ protocol/
│  ├─ PROTOCOL.md                  # 含“页面级 frame token”新增约定
│  ├─ relay-regression.js          # 基础 8 场景；--edges 追加 6 个协议边界场景
│  ├─ package.json
│  └─ package-lock.json            # 已放行入库，锁定 ws 版本
├─ web/
│  └─ www/
│     └─ index.html                # 浏览器接收端页面，由发起端内置提供（运行时注入 frameToken）
├─ docs/
│  ├─ ARCHITECTURE.md
│  ├─ UI_DESIGN.md
│  ├─ DEVICE_TEST_CHECKLIST.md
│  ├─ PHASE1_ACCEPTANCE.md         # Phase 1 验收记录（自动化证据 + 真机待测项）
│  └─ PHASE2_PLAN.md               # Phase 2 验收项与实现任务清单
└─ tools/
```

---

## 8. 文档索引

| 文档                              | 说明                      |
| ------------------------------- | ----------------------- |
| `protocol/PROTOCOL.md`          | HTTP 接口与 WebSocket 标注协议 |
| `protocol/relay-regression.js`  | 多客户端标注/快照/撤销/重连回归脚本（基础 8 场景，`--edges` 追加 6 个边界场景） |
| `web/www/index.html`            | 浏览器接收端画板页面              |
| `docs/ARCHITECTURE.md`          | 端角色、模块边界、跨平台复用策略与 Phase 2 设计 |
| `docs/UI_DESIGN.md`             | UI 视觉与组件规范              |
| `docs/DEVICE_TEST_CHECKLIST.md` | 真机与浏览器联调验收清单（顶部含回归脚本两种运行方式） |
| `docs/PHASE1_ACCEPTANCE.md`     | Phase 1 验收记录（自动化证据 + 真机待测项） |
| `docs/PHASE2_PLAN.md`           | Phase 2 验收项、实现任务清单与启动前置条件 |
| `docs/PHASE3_ACCEPTANCE.md`     | Phase 3 验收记录（悬浮批注层实测、版本分流修复、方案 A 决策与视觉验证、Android 9 支持恢复、悬浮层触摸绘制验收、PC 桌面置顶批注层验收） |
| `docs/WEB_DEDUP_DESIGN.md`      | 长期方案设计：放弃 `FLAG_SECURE` 时 web 端去重渲染的协议候选与风险（仅设计，未实施） |

---

## 9. 验收标准（Phase 1）

> 状态标记与 `docs/PHASE1_ACCEPTANCE.md` 第 3 节 A1–A7 表一致：`[x] 自动通过` 表示该项可由自动化验证的部分已通过；`[ ] 真机待测` / `[ ] 浏览器交互待测` 需按 `docs/DEVICE_TEST_CHECKLIST.md` 在真机与多浏览器环境人工验收后勾选。整条验收以人工勾选为准。

1. Android 真机安装并启动 App，点击「开始共享」后出现系统录屏授权；`[x] 自动通过` `[ ] 真机待测`
2. 授权后，首页显示局域网 IP、端口与 6 位配对码；`[x] 自动通过` `[ ] 真机待测`
3. 同 Wi-Fi 下，任意设备浏览器访问 `http://手机IP:8080`，输入配对码后可看到实时画面；`[x] 自动通过` `[ ] 真机待测` `[ ] 浏览器交互待测`
4. 浏览器端画笔/矩形/箭头/橡皮擦/撤销/清空/线宽操作正常；`[x] 自动通过` `[ ] 浏览器交互待测`
5. 浏览器标注通过 WebSocket 回传到 Android，并在 App 内画布上实时渲染；`[x] 自动通过` `[ ] 真机待测`
6. 多浏览器客户端互看与快照同步正常；`[x] 自动通过` `[ ] 浏览器交互待测`
7. 断开重连后不重复渲染、不丢失已有画布状态；`[x] 自动通过` `[ ] 浏览器交互待测`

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
- **已知限制**：Compose 1.7.3 要求 macOS 包版本主版本 > 0，构建脚本在 `APP_VERSION` 主版本为 0 时才回退到 `1.0.0`；当前 `APP_VERSION = 1.0.0` 已与 macOS 包版本同源；音视频/图像采集依赖桌面环境；`packagePortable` 仅生成当前 OS/架构产物。
