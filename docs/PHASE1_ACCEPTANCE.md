# AirBoard-Collab Phase 1 验收记录

> 对应 `README.md` 第 9 节（Phase 1 验收标准 7 条）与 `docs/DEVICE_TEST_CHECKLIST.md` 第 6 节记录表。
> 本次记录在本机（Windows，无 Android 真机、无多设备浏览器环境）通过自动化测试与真实本地服务集成测试生成；真机与浏览器联调项保持未勾选，供现场验收继续使用。

## 1. 轮次信息

| 项目 | 记录 |
| --- | --- |
| 日期 | 2026-12-16 |
| 阶段 | Phase 1（Android 发起端 + 浏览器接收端最小闭环） |
| 构建版本 | `0.1.0`（`composeApp-debug.apk`，约 11.4 MB，未签名配置改动） |
| 验证环境 | Windows + JDK 17 + Gradle 8.9（`--offline`）；Desktop JVM 单测；Ktor CIO 真实监听 `127.0.0.1`；Node v22.23.4 运行 `protocol/relay-regression.js` |
| 执行方式 | `gradle :composeApp:desktopTest :composeApp:assembleDebug --offline --console=plain`（构建产物与日志） |
| 未执行项原因 | 本机无 Android 真机、无第二台设备/浏览器，所有依赖系统录屏授权、前台服务通知、真机旋转/后台、多浏览器互看的条目需人工按清单执行 |

## 2. 自动化验证结果

### 2.1 构建与单测

| 命令 / 任务 | 结果 | 证据 |
| --- | --- | --- |
| `:composeApp:desktopTest` | **BUILD SUCCESSFUL**，43 项全部通过（0 失败 / 0 错误 / 0 跳过） | `PairingCodeTest` 6 项、`StrokeStoreTest` 14 项、`ProtocolModelsTest` 9 项、`ServerContractTest` 4 项、`KtorAirBoardServerIntegrationTest` 4 项、`KtorAirBoardServerEdgeTest` 6 项（协议边界，后补） |
| `:composeApp:assembleDebug` | **BUILD SUCCESSFUL**，生成 `composeApp/build/outputs/apk/debug/composeApp-debug.apk` | 资源合并/Manifest 校验通过（自适应图标、`strings.xml`、`ScreenCaptureService` 声明）；`generateWebAssets` 构建期执行内联 `<script>` 的 `node --check` 校验 |
| `AIRBOARD_RUN_REGRESSION=1` + `:composeApp:desktopTest --rerun-tasks --no-build-cache` | **BUILD SUCCESSFUL**，43 项全通过，集成测试输出基础回归 `全部通过：8 项` 与边界回归 `全部通过：14 项` | `protocol/relay-regression.js` 在真实 `KtorAirBoardServer`（真实帧、`sharing=true`、随机端口）上先跑 8 个基础场景，再用 `--edges` 追加 6 个协议边界场景 |
| `web/www/index.html` 内联脚本 | `node --check` 通过；占位符 `__AIRBOARD_FRAME_TOKEN__` 恰好出现 1 次 | 由 Gradle 任务 `generateWebAssets` 在构建期再次校验占位符存在并生成 `WebAssets.kt` |
| `protocol/relay-regression.js` | `node --check` 通过 | `protocol/node_modules` 仅本地安装，已被 `.gitignore` 忽略 |

### 2.2 集成测试覆盖（`KtorAirBoardServerIntegrationTest`）

| 用例 | 断言要点 |
| --- | --- |
| `httpEndpointsEnforcePageTokenAndFrameStates` | `/status` 200 且不含 `pairingCode`；`/frame.jpg` 缺/错 token → 403 `INVALID_TOKEN`；`GET /`、`/index.html` 每次签发不同 token 且不残留占位符；有效 token 无帧 → 503 `FRAME_NOT_READY` + `Retry-After: 1`；写入 1920×1080 图像后编码为 960×540 JPEG，200 返回字节一致且带 `X-Frame-Seq/X-Frame-Width/X-Frame-Height`；新帧后 `/status` 反映 `frameSeq/frameWidth/frameHeight`；未知路径 404、非 GET 405 + `Allow: GET`、`/ws` 非升级 426；`sharing` 标记生效；`stop()` 后帧缓存清空且端口关闭 |
| `portConflictFallsBackToNextPort` | 首选端口被占用时自动避让到窗口内下一端口，两个实例同时运行且配对码不同 |
| `websocketAuthRelayPermissionAndSupersede` | 错误配对码 → `error INVALID_CODE` + 关闭 4001 且无快照；正确配对码首条即 `state_snapshot`；A 的 `draw_start/move/end` 转发给 B 且不回显给 A、`clientId` 由服务端回填；`permission_update(false)` 先向全部客户端（含本人）广播进行中笔画 `draw_relay end`，再广播权限；只读期间绘制/清空 → `ANNOTATION_DISABLED` 且不产生新笔画；恢复允许后广播 `permission_update(true)`；畸形 JSON / 客户端发服务端消息 / 已认证后重复 `hello` → 非致命 `INVALID_MESSAGE`；`undo` 广播 `undo_ack` 并更新状态；同 `clientId` 接管 → 旧连接 `SUPERSEDED` + 关闭 4003，快照 `clients` 中该 ID 仅一条；同 IP 连续 10 次失败后触发 `RATE_LIMITED` + 关闭 4005 |
| `relayRegressionScriptPassesAgainstRealServer` | 默认跳过；`AIRBOARD_RUN_REGRESSION=1` 时启动真实服务并以子进程执行 `node protocol/relay-regression.js`，先断言基础回归退出码 0 且输出包含 `全部通过：8 项`，再以 `--edges` 断言输出包含 `全部通过：14 项` |

### 2.3 协议边界自动化（`KtorAirBoardServerEdgeTest`，后补）

| 用例 | 断言要点 |
| --- | --- |
| `helloTimeoutSendsErrorAndClosesWith4002` | 断言 `AppConfig.WS_HELLO_TIMEOUT_MS = 5000` 与关闭码 4002；测试注入 500ms 握手超时（生产默认不变），连接后不发 hello → `error{HELLO_TIMEOUT}` + 关闭 `4002`，无 `state_snapshot`，`status.clients=0` |
| `oversizedTextFrameSendsErrorAndClosesWith4004` | 已认证连接发送 `65536 + 128` 字节文本 → `error{MESSAGE_TOO_LARGE}` + 关闭 `4004`，`StrokeStore` 状态不变 |
| `firstNonHelloMessageIsRejectedWithoutMutatingState` | 未 hello 直接发送 `draw_start` → `error{NOT_AUTHENTICATED}` + 关闭 `4001`，无快照，`StrokeStore` 为空且 revision 为 0，后续客户端快照不含该 `strokeId` |
| `helloWithUnsupportedProtocolVersionIsRejected` | `hello.protocolVersion=2`（配对码正确）→ `error{UNSUPPORTED_VERSION}` + 关闭 `4001`，无 `state_snapshot`，客户端数为 0 |
| `strokeNotOwnedErrorLeavesStoreUnchanged` | A 创建进行中笔画后 B 发送 `draw_move`/`draw_end` → 两次 `error{STROKE_NOT_OWNED}`，`StrokeStore` 快照（revision/点数/finished/归属）完全不变，无越权 `draw_relay`；A 随后仍可正常结束笔画 |
| `binaryFrameIsRejectedWithoutClosingAuthenticatedConnection` | 已认证连接发送二进制帧 → `error{INVALID_MESSAGE}` 且连接保持（后续 `clear_all` 仍收到 `clear_ack`）；握手阶段发送二进制帧按 `NOT_AUTHENTICATED` + 关闭 `4001` 处理 |

> 对应 `protocol/PROTOCOL.md` 第 5.8 节错误码与关闭码表；`relay-regression.js --edges`（默认关闭）在黑盒脚本层覆盖同 6 个边界场景，基础 8 项保持原样。

## 3. README 第 9 节验收标准对照

| # | 验收标准 | 自动化可验证部分（本次已执行） | 真机/多设备人工验证部分 | 当前结论 |
| --- | --- | --- | --- | --- |
| 1 | Android 真机安装并启动 App，点击「开始共享」后出现系统录屏授权 | `assembleDebug` 成功；Manifest 声明 `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MEDIA_PROJECTION`、`POST_NOTIFICATIONS` 与 `foregroundServiceType="mediaProjection"` 服务；授权桥使用 `MediaProjectionManager.createScreenCaptureIntent()`，仅在用户点击后触发 | 真机安装、点击后弹出系统录屏授权、拒绝/取消后回到未共享态、Android 14+ 先 `startForeground` 再创建 MediaProjection 不崩溃 | 自动化项通过；真机项待人工验收 |
| 2 | 授权后首页显示局域网 IP、端口与 6 位配对码 | 服务启动生成 6 位配对码与 `SessionInfo`；`/status` 不含配对码（集成测试断言）；首页绑定 `AirBoardUiState`（IP、实际端口、配对码、在线客户端数、服务状态），配对码未就绪显示 `------` | 真机上授权成功后核对界面显示与复制结果 | 自动化项通过；真机项待人工验收 |
| 3 | 同 Wi-Fi 下浏览器访问 `http://手机IP:8080`，输入配对码后看到实时画面 | 真实 CIO 服务监听并可访问 `/`、`/frame.jpg?token=…`、`/status`；页面令牌下发/校验/403/503/200 全链路断言；帧编码（最长边 960、质量 65）与缓存序号断言 | 真机浏览器配对、画面显示与持续刷新、端口避让后的实际地址访问 | 协议与页面链路自动化通过；端到端画面待人工验收 |
| 4 | 浏览器端画笔/矩形/箭头/橡皮擦/撤销/清空/线宽操作正常 | `relay-regression.js` 8 项场景通过（双端绘制互看、线宽、快照、撤销、清空、断线重连）；`StrokeStore` 14 项单测覆盖状态机语义 | 浏览器端工具栏/触摸/绘制与画面叠加的交互验收 | 服务端与脚本自动化通过；浏览器交互待人工验收 |
| 5 | 浏览器标注通过 WebSocket 回传到 Android，并在 App 内画布上实时渲染 | 服务端 `draw_relay` 转发与 `strokes` 状态流断言；`App.kt` 实现 `AnnotationPreviewCard`，按与 `web/www/index.html` 相同的归一化坐标/线宽缩放/箭头翼/橡皮擦语义绘制（`CompositingStrategy.Offscreen` + `BlendMode.Clear`）；`assembleDebug` 编译通过 | 真机首页预览区出现与浏览器位置一致的笔画，橡皮擦只擦标注 | 代码路径与编译通过；真机视觉待人工验收 |
| 6 | 多浏览器客户端互看与快照同步正常 | 集成测试断言多个 WS 客户端互看与 `clients` 列表；回归脚本多客户端场景通过 | 两台以上真实浏览器同时连接、在线数变化与互看 | 服务端自动化通过；多浏览器待人工验收 |
| 7 | 断开重连后不重复渲染、不丢失已有画布状态 | 回归脚本断线重连场景通过；集成测试断言同 `clientId` 重连后快照仅一份且旧连接 `SUPERSEDED` | 浏览器网络瞬断重连后的实际画布恢复 | 服务端自动化通过；浏览器实测待人工验收 |

## 4. 验收清单记录表（对应 `docs/DEVICE_TEST_CHECKLIST.md` 第 6 节）

**轮次信息**：日期 `2026-12-16` ｜ 阶段 `Phase 1` ｜ 构建版本 `0.1.0` ｜ 测试人 `自动化验证（本机）`

| 环境项 | 记录 |
| --- | --- |
| 发起端设备 / 系统版本 | 未连接真机（仅 Desktop JVM 测试进程） |
| 浏览器 A / B / C | 未执行（无浏览器联调环境；回归脚本以 Node `ws` + HTTP 充当协议客户端） |
| 网络 | 回环地址 `127.0.0.1`，随机高端口（21000–24990） |
| 防火墙/AP 隔离情况 | 不涉及（仅本机回环监听） |
| 实际地址与端口 | `http://127.0.0.1:<随机端口>`（测试内分配） |

### 4.1 验收标准对照（README 第 9 节 / 清单 6.1）

| # | 验收项 | 结果 | 证据/备注 |
| --- | --- | --- | --- |
| A1 | Android 真机安装并启动，点击「开始共享」出现系统录屏授权 | ☐ 通过 ☐ 失败 ☑ 待真机人工 | 构建与 Manifest 通过；授权交互需真机确认（含拒绝/取消路径） |
| A2 | 授权后首页显示局域网 IP、端口与 6 位配对码 | ☐ 通过 ☐ 失败 ☑ 待真机人工 | 服务端生成与 `/status` 脱敏已自动化验证；界面显示需真机确认 |
| A3 | 同 Wi-Fi 任意浏览器访问 `http://手机IP:8080`，输入配对码后看到实时画面 | ☐ 通过 ☐ 失败 ☑ 待人工 | HTTP/WS/令牌/帧链路已在真实服务上验证；真机+浏览器端到端待测 |
| A4 | 浏览器画笔/矩形/箭头/橡皮擦/撤销/清空/线宽操作正常 | ☐ 通过 ☐ 失败 ☑ 部分自动化 | 回归脚本 8 场景通过（服务端语义）；浏览器 UI 交互待人工 |
| A5 | 浏览器标注经 WS 回传并在 Android 端画布实时渲染 | ☐ 通过 ☐ 失败 ☑ 待真机人工 | 转发链路已断言；App 内 Canvas 已编译通过，视觉位置需真机确认 |
| A6 | 多浏览器客户端互看与快照同步正常 | ☐ 通过 ☐ 失败 ☑ 部分自动化 | 集成测试 3 客户端互看/快照通过；真实多浏览器待人工 |
| A7 | 断开重连后不重复渲染、不丢失已有画布状态 | ☐ 通过 ☐ 失败 ☑ 部分自动化 | 回归脚本重连场景通过；浏览器实测待人工 |
| P2-1 ~ P2-4 | Phase 2 PC 发起端相关项 | ☐ 不适用（本期） | Desktop target 已预实现采集/服务/UI，尚未作为 PC 发起端正式验收 |

### 4.2 分项结果汇总

| 分组 | 条目数 | 通过（自动化） | 失败 | 待人工/未执行 | 备注 |
| --- | --- | --- | --- | --- | --- |
| Android 发起端（第 2 节） | 约 30 | 0 | 0 | 全部（无真机） | 仅构建、资源、Manifest 层面已验证 |
| 浏览器接收端（第 3 节） | 约 45 | 0 | 0 | 全部（无浏览器联调） | 页面脚本语法与令牌注入已验证 |
| 协议自动化回归（第 4.1 节） | 11 | 基础 8 项脚本场景 + `--edges` 6 项边界 + 集成测试断言 | 0 | 浏览器/真机交互项 | 余项由集成测试补充覆盖 |
| 协议边界（第 4.2 节） | 约 19 | 已覆盖：`INVALID_CODE`/`NOT_AUTHENTICATED`/`UNSUPPORTED_VERSION`（4001）、`HELLO_TIMEOUT`（4002）、`SUPERSEDED`（4003）、`MESSAGE_TOO_LARGE`（4004）、`RATE_LIMITED`（4005）、`INVALID_MESSAGE` 非致命（畸形 JSON/越权类型消息/重复 `hello`/已认证二进制帧）、`STROKE_NOT_OWNED`（move/end）、`permission_update` 强制结束、`ANNOTATION_DISABLED`、握手阶段二进制帧 | 0 | 非法规格（`lineWidth=3`/`tool=circle`/非法 `strokeId`/NaN）、越界坐标裁剪、`STROKE_ID_CONFLICT`、重复 `draw_start` 幂等、不存在/已完成笔画幂等、越权 `undo`、进行中笔画 `undo`、点数上限/笔画上限等 | 6 个边界由 `KtorAirBoardServerEdgeTest` 与 `--edges` 双覆盖；余项由状态机单测覆盖部分语义，端到端仍待补 |
| 性能与分辨率（第 5 节） | 13 | 帧尺寸 ≤960 与帧头已断言；无客户端暂停采集**未实现** | 0 | 余项需真机/浏览器测量 | 帧管线约 8fps 恒定编码 |

### 4.3 问题记录

| 编号 | 关联检查项 | 现象 | 复现步骤 | 影响范围 | 日志/截图位置 | 状态 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | 3.3 / 5 | 无客户端时仍持续采集与编码（清单标注为 Phase 3 优化项） | 共享中保持 0 客户端观察 CPU | 耗电与发热 | — | 已知限制（Phase 3） |
| 2 | 2.2 | Android 13+ 用户拒绝通知权限时，前台服务通知不显示但共享仍继续 | 拒绝 POST_NOTIFICATIONS 后开始共享 | 通知可见性 | — | 已知限制（设计允许） |
| 3 | 3.3 | `/frame.jpg` 已启用页面级令牌（相对 README 原表 `/frame.jpg` 的新增约定） | — | 直接访问 `/frame.jpg` 需先取页面令牌 | `protocol/PROTOCOL.md` 2.1 节 | 已登记协议并同步页面/测试 |

**最终结论**：☐ 通过，可进入下一里程碑　☑ 有条件通过（自动化与协议层全部通过；真机录屏授权、前台服务通知、多浏览器端到端交互需按 `docs/DEVICE_TEST_CHECKLIST.md` 第 2、3 节人工补测）　☐ 不通过

## 5. 真机人工补测建议顺序

1. 安装 `composeApp-debug.apk`，按清单 2.1–2.2 验证冷启动、系统录屏授权弹窗、取消授权回退、通知权限与 Android 14+ 前台服务类型；
2. 用电脑浏览器访问首页地址，按清单 3.2–3.3 验证配对、画面刷新与令牌失效（重启共享后旧页面应提示刷新）；
3. 按清单 2.5 与 3.4 验证标注开关强制结束笔画、下载/橡皮擦/撤销/清空、线宽；
4. 核对 App 内“标注预览”卡片与浏览器画布的位置、颜色、线宽是否一致，橡皮擦是否只擦除标注；
5. 按清单 2.3–2.4 验证后台、锁屏、划掉任务、旋转、Wi-Fi 切换与 8080–8099 全占用；
6. 多浏览器（至少 2 台设备）按清单 3.5 验证互看、快照、断线重连与 `SUPERSEDED`。
