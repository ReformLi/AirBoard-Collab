# UI 整体验收报告（Phase 4 · 批次组 4）

- 日期：2026-12-18
- 范围：端 1（Compose 首页）、端 2（Android 悬浮工具栏）、端 3（PC 置顶工具栏）、端 4（浏览器接收端）
- 基准：`docs/UI_DESIGN.md`（唯一规范）+ `docs/UI_AUDIT_PHASE0.md`（161 条差异基线）
- 性质：只读验收与复核。**本批未修改任何业务代码、协议、测试**；仅新增验收截图、截图总览页与本报告。
- 结论：**通过**。107 项单测、14 项协议回归、`assembleDebug` 全绿；161 条差异中 32 条必须修全部完成，建议修 1 项部分保留（18px 间距，不影响视觉/功能）、1 项按裁决 Q9 豁免（PC AWT 工具栏焦点环）、1 条为审计误报（端 1 D51）。
- 本批修复的 bug：**无**。

---

## 1. 验证基线

| 项目 | 结果 |
| --- | --- |
| `:composeApp:desktopTest --rerun-tasks --offline` | **BUILD SUCCESSFUL，107 项全通过，0 失败 / 0 跳过** |
| `AIRBOARD_RUN_REGRESSION=1` 回归（重跑） | `KtorAirBoardServerIntegrationTest` 输出 `全部通过：8 项` 与 `全部通过：14 项`，107 项全通过 |
| `:composeApp:assembleDebug --offline` | **BUILD SUCCESSFUL**（`composeApp-debug.apk`，11.7 MB） |
| Android 真机（HUAWEI HWI-AL00，Android 9 / API 28，1080×2160，density 480） | 使用当前构建 APK 实测：首页空闲 / 共享中 / 开启悬浮层 / 绘制模式 / 绘制与撤销 / 退出恢复穿透；`logcat` 0 次 `FATAL EXCEPTION` |
| PC 桌面（Windows，当前源码 `:composeApp:run`） | 实测：首页空闲 / 共享中 / Windows 防火墙提示 / 共享中关窗三选项对话框 / 端口占满启动失败错误态 |
| 浏览器（无头 Chrome 真实页面，组 3 截图复用） | 新增配对码错误态（桌面 1200×820 与移动 390×844）、初始配对态；错误文案与 `aria-invalid=true` 校验通过 |

> 说明：本批约束“不打包”，未执行 `packageDistribution / packagePortable`；`assembleDebug` 仅用于确认当前源码可构建，并用于真机安装验证。

---

## 2. 四端最终截图汇总

### 2.1 总览页（跨端并排）

- `docs/screenshots/group4/overview.html`：四端“共享中 / 绘制能力 / 错误态”并排总览（浏览器可直接打开）。

### 2.2 Android 真机（组 4 新拍，`docs/screenshots/group4/`）

| 截图 | 说明 |
| --- | --- |
| `android_home_idle.png` | 首页空闲：品牌行 `Android · v0.1.0`、未共享徽标、地址/复制、配对码 `------`、在线 0 台、开始共享 |
| `android_home_sharing.png` | 首页共享中：共享中绿点徽标、实际地址、6 位配对码与复制、已允许开关、停止共享、共享中说明文案 |
| `android_overlay_viewing_undo_disabled.png` | 开启悬浮批注层（观看模式）：入口卡片“显示中”+ 隐藏开关 + 关闭按钮；右下角工具栏“编辑”态、撤销禁用 |
| `android_toolbar_drawing_undo_disabled.png` | 点“编辑”进入绘制模式：“完成”实心强调色、撤销禁用（无本地已完成笔画） |
| `android_toolbar_undo_enabled.png` | 画笔绘制一笔：悬浮层即时显示、标注预览 1 笔、撤销恢复可用 |
| `android_toolbar_after_undo.png` | 点撤销后：笔画移除、标注预览 0 笔、撤销恢复禁用 |

> 复用组 1/组 2 已有截图：`docs/screenshots/group1/android_idle.png`、`android_starting.png`、`android_sharing.png`、`android_copy_toast.png`；`docs/screenshots/group2/android_toolbar_undo_disabled.png`、`android_toolbar_undo_enabled.png`、`android_toolbar_after_undo.png`。
> 未触发项：Android 端“启动失败错误态”（真机需占满 8080–8099 端口，未引入额外工具；PC 端已验证同一错误文案与错误条组件）。

### 2.3 PC 桌面（组 4 新拍，`docs/screenshots/group4/`）

| 截图 | 说明 |
| --- | --- |
| `desktop_idle.png` | 首页空闲：`Desktop JVM · v0.1.0`、屏幕选择下拉、未共享、开始共享 |
| `desktop_sharing.png` | 共享中：共享中徽标、地址/配对码复制、在线 0 台、已允许开关、停止共享；共享中屏幕下拉禁用并显示提示 |
| `desktop_firewall_hint.png` | 首次共享成功的 Windows 防火墙提示（“知道了”按钮，进程内仅一次） |
| `desktop_close_dialog.png` | 共享中关闭窗口三选项对话框：最小化到托盘 / 停止共享并退出 / 取消（radiusLg 16） |
| `desktop_start_failure.png` | 端口 8080–8099 被占用时的启动失败态：启动失败红徽标、错误条（3px 竖线 + 基线文案 + 端口范围 + 重试） |

> 复用组 1/组 2 已有截图：`docs/screenshots/group1/desktop_idle.png`；`docs/screenshots/group2/pc_toolbar_undo_disabled.png`、`pc_toolbar_undo_enabled.png`。

### 2.4 浏览器（组 3 复用 + 组 4 新增错误态）

| 截图 | 说明 |
| --- | --- |
| `docs/screenshots/group3/before_waiting.png` / `after_waiting.png` | 配对/等待画面 before/after |
| `docs/screenshots/group3/before_pairing.png` / `after_pairing.png` | 配对遮罩 before/after |
| `docs/screenshots/group3/before_connected.png` / `after_connected.png` | 已连接舞台 + 工具栏（桌面视口） |
| `docs/screenshots/group3/before_drawn.png` / `after_drawn.png` | 绘制后标注与选中态 |
| `docs/screenshots/group3/before_mobile.png` / `after_mobile.png` | 移动端布局（工具栏底部固定、横向滚动） |
| `docs/screenshots/group4/browser_pairing_idle.png` | 桌面视口初始配对态（中性胶囊） |
| `docs/screenshots/group4/browser_pairing_error.png` | 桌面视口配对码错误态：红色描边 + 行内错误 + “重新配对” |
| `docs/screenshots/group4/browser_pairing_error_mobile.png` | 移动视口（390×844）配对码错误态 |

---

## 3. 161 条差异复核

### 3.1 端 1 · Compose 发起端首页（60 项：18 必须 / 33 建议 / 9 可忽略）

- **必须修：18/18 已修**
  - D01 Primary 禁用态 `#4A3A33` + 文字 45%（`App.kt` `PrimaryButton`）
  - D02 Secondary 禁用整按钮 45%（`.alpha(0.45f)`）
  - D03 补齐 `AccentPressed #E85A24`、`Overlay` 令牌
  - D04 Primary 按下 `AccentPressed` + `scale(0.98)`
  - D05 首页标题 28/34/700，窄屏 26sp
  - D06 配对码 32/38/700，字距 0.18em
  - D07 复制按钮对勾图标 + Toast“地址已复制/配对码已复制” + 2 秒恢复
  - D08 提示条 warning 12% 底 + 35% 描边
  - D09 状态徽标状态色 12% 底 + 35% 描边 + 状态色文字
  - D10 “停止中”改为 `textMuted` 灰点
  - D11 三步引导 / 共享中文案 / 启动中隐藏
  - D12 按钮圆角 12dp（`radiusMd`）
  - D13 复制按钮 48×48dp 触摸目标
  - D14 提示条“关闭”48×48dp
  - D15 Desktop “知道了”48×48dp
  - D16 Desktop 提示条“关闭”48×48dp
  - D17 Compose 自绘焦点环（2px accent + 2px 偏移）
  - D18 错误条：danger 左侧 3px 竖线 + 基线文案 + 重试按钮
- **建议修：32/33 已修 + 1 条审计误报**
  - D19–D50 全部已修（空闲字段灰显、“—”muted、等宽数字、Secondary 描边/hover、Primary hover、内联 spinner、按下反馈、label 500/值 400、复制成功 14% 底、画布令牌底、卡片内边距 16/20、卡片间距 16、标题间距 12、顶部 40dp、窄屏适配、品牌点 12dp、品牌名 16/22/600、平台标签含版本号、0.18em 字距、共享中光晕、启动中旋转、状态/复制/启动失败基线文案、Desktop 下拉 body 15/22、Android“未授权”muted、Desktop 隐藏开关全套令牌、关窗对话框 16dp、对话框按钮 48dp、Desktop 最小窗口 400×640）。
  - **D51 审计误报**：通知权限实际在 `SharingHost.android.kt` 的 `rememberLauncherForActivityResult` 中动态申请（`POST_NOTIFICATIONS`，Android 13+），审计只检索了 `MainActivity.kt`，并非缺失。
- **可忽略：9/9 未改**（D52 端口独立行、D53 无 IP 兜底文案、D54 Secondary 无 contentPadding、D55 Primary 未设 lineHeight、D56 StatusPill 未固定高度、D57 平台标签 12sp/500、D58 预览空态文案、D59 提示条关闭文案/配色、D60 标签合规）；均为无视觉/交互影响的实现细节。
- **审计误报：1 条（D51）**

### 3.2 端 2 · Android 悬浮层 / 工具栏（13 项：3 必须 / 5 建议 / 5 可忽略）

- **必须修：3/3 已修**
  - A1 撤销按钮禁用态：`alpha 0.38` + `isEnabled=false`
  - A2 `FloatingOverlayDrawState` 新增 `canUndo`，`render(state)` 可表达禁用条件
  - A3 快照订阅同时刷新工具栏：以 `clientId=android-overlay` 且 `finished` 的笔画判定，变更即 `render`
- **建议修：5/5 已修**
  - A4 模式键 `contentDescription` 随模式动态为“编辑/完成”
  - A5 选中态 `isSelected` + API 30+ `stateDescription`（已选中/未选中）
  - A6 线宽键 `contentDescription="线宽 N"`
  - A7 面板空白区域已设置点击监听消费触摸
  - A8 尺寸统一：API 30+ `currentWindowMetrics.bounds`，API 26–29 `Display.getMetrics`，底部 72dp 基准一致
- **可忽略：5/5 未改**（A9 面板描边 1dp 高密度 2–3px、A10 rect 圆角依赖 join、A11 绘制模式无可访问替代、A12 每次重建 GradientDrawable、A13 工具栏无按压/悬停态）；为平台特性或规范未定义项。
- **审计误报：0 条**

### 3.3 端 3 · PC 置顶层 / 工具栏（14 项：3 必须 / 5 建议 / 6 可忽略）

- **必须修：3/3 已修**
  - P1 撤销禁用态（`desktop-overlay` finished 判定；整按钮 0.38 透明度、点击不触发）
  - P2 错误文案改为固定可执行文案，不暴露异常类名/堆栈
  - P3 绘制模式下 Esc 退出绘制：仅可见且绘制时注册全局 `KeyEventDispatcher`，退出/隐藏即移除，非绘制不拦截
- **建议修：4/5 已修 + 1 项豁免**
  - P4 工具栏 hover/按下反馈，改为 release 命中触发
  - **P5 豁免（裁决 Q9）**：AWT 工具栏保持 `focusableWindowState=false` 避免抢焦点，不设可见键盘焦点环；Esc 由全局监听实现；`UI_DESIGN.md` 4.1 已明确该契约
  - P6 工具栏尺寸与右 12/下 72 边距随生效缩放因子同步，上限 1.5 且占屏 ≤ ~30%
  - P7 Desktop 隐藏开关已接入全套 `Switch` 令牌色
  - P8 错误提示行提供“关闭”入口（48dp 触摸目标）
- **可忽略：6/6 未改**（P9 描边随缩放、P10 preferredSize 未随 scale、P11 eraser 绘制色、P12 绘制模式背景 alpha=1、P13 面板 90.2%、P14 UNSUPPORTED 冗余文案）。
- **审计误报：0 条**

### 3.4 端 4 · 浏览器接收端（74 项：8 必须 / 47 建议 / 19 可忽略）

- **必须修：8/8 已修**
  - W1 Primary 禁用文字 45%（`rgba(26,15,10,.45)`）
  - W2 `.width-btn .w-label` 12px
  - W3 Secondary 禁用 opacity 0.45
  - W4 Danger 禁用 opacity 0.45
  - W5 无画面占位：显示器轮廓 SVG + “发起端已连接，等待画面…”
  - W6 配对码输入框高 56px（横屏高度 <480px 的紧凑媒体查询降为 50px，属合理适配）
  - W7 503 显示“发起端尚未输出画面”，不显示裸状态码
  - W8 标注空态“暂无标注，在画面上拖动即可标注”置于舞台底部，首次落笔消失
- **建议修：46/47 已修 + 1 项部分保留**
  - 已修：顶栏表面色、舞台阴影两档、stage-notice overlay 底、选中描边 accent、Danger 14% 底、确认层 overlay 底、neutral 胶囊 12%/35%、工具栏按钮 gap 4、按钮内边距 Primary 20/Secondary 16、配对面板内边距 28、小屏顶栏 16px、≥900 舞台 24px、Toast radiusPill、面板宽 `min(92vw,420px)`、pair-title 20/26/600、stage-notice 15/22、pair-desc 15/22、按钮 16/22、confirm h2 20/26/600、confirm p 15/22、field-error 12/16、禁用 pointer-events + aria-disabled、提交按钮内联 spinner、画面尺寸阈值 1100、顶栏右侧顺序、移动端工具栏左右渐变遮罩、遮罩淡出、输入聚焦 2px accent + 光环、disabled 0.7、初始未配对中性态、工具按钮视觉 40/触摸 44、2/4/8 双圆点、线宽 `aria-pressed`、清空确认文案合一、Toast 错误圆点 + 3.2s、小屏顶栏 56、横屏顶栏 48、遮罩内边距 20、移除 `modal-open` 死代码并加 `aria-hidden`/`inert`、canvas `tabindex="0"` + `role="application"`、RATE_LIMITED 基线文案、STROKE_ID_CONFLICT 去内部字段、403 文案不暴露令牌、无画面文案统一、brand-mark 28×28 / stroke 1.8、工具栏断点统一 480。
  - **部分保留（1 项）**：原“间距脱离 4px 栅格”——主要间距/阴影已改为 4px 栅格与两档阴影，仅 `.pair-foot` / `.confirm-panel` 等个别 `18px` 辅助间距仍保留；不影响视觉一致性与功能，本批按“原则上不改代码”不调整。
- **可忽略：19/19 未改**（径向微光、spinner 边框透明度、placeholder 低透明、eraser 描边色、pair-foot 行高、品牌行高、meta 行高、状态图文 gap、brand gap、`--radius-sm` 未令牌化、`--shadow-card` 未引用、active scale、提交按钮排布、Ctrl+Z 作用域、配对遮罩 Escape、权限 Toast 文案、锁图标 14、dot 默认尺寸、meta 等宽）；均符合规范允许范围或为装饰细节。
- **审计误报：0 条**

### 3.5 汇总

| 端 | 必须修 | 建议修 | 可忽略 | 审计误报 |
| --- | --- | --- | --- | --- |
| 端 1（60） | 18/18 | 32/33（1 误报） | 9/9 未改 | 1（D51） |
| 端 2（13） | 3/3 | 5/5 | 5/5 未改 | 0 |
| 端 3（14） | 3/3 | 4/5（1 豁免 Q9：P5） | 6/6 未改 | 0 |
| 端 4（74） | 8/8 | 46/47（1 部分保留：18px 间距） | 19/19 未改 | 0 |
| **合计（161）** | **32/32** | **87/90 已修 + 1 误报 + 1 豁免 + 1 部分** | **39/39 未改** | **1** |

---

## 4. 与 `UI_DESIGN.md` 的最终对照表（关键条款）

| 规范条款 | 落地位置 | 状态 |
| --- | --- | --- |
| 1.1 色彩令牌（bg/surface/border/text/accent/状态色/overlay） | `App.kt` `AirBoardColors`、`web/www/index.html :root`、`OverlayToolbarView.kt`、`DesktopOverlayToolbarView.kt` | 已实现 |
| 1.1 状态色仅用于点/徽标/边框/文字，不做大面积底 | `App.kt` StatusPill、`index.html` `.status-*`、`.chip-*` | 已实现 |
| 1.2 字体角色 display/title/section/body/label/caption/code/codeInput | `App.kt` 各 Text、`index.html` CSS 角色 | 已实现 |
| 1.2 数字等宽 / `tabular-nums` | `App.kt` InfoRow/配对码、`index.html` `.meta`/`.width-btn` | 已实现 |
| 1.3 4px 基准间距（卡片 20/窄屏 16、卡片间 12–16、按钮间距 4–8） | `App.kt` 首页、`index.html`、工具栏 | 已实现（Web 个别 18px 辅助间距保留，见 TODO） |
| 1.4 圆角 radiusSm/Md/Lg/Xl/Pill 与两档阴影 | `App.kt`（12/16/20/999）、`index.html`、工具栏面板 14 | 已实现 |
| 1.5 Primary/Secondary/Ghost/Danger 四类按钮 | `App.kt` Primary/SecondaryButton、`index.html` `.btn-*`、工具栏自绘键 | 已实现 |
| 1.5 按钮禁用 45% / 图标按钮 38%、hover/pressed/加载态 | `App.kt`、`index.html`、`OverlayToolbarView`、`DesktopOverlayToolbarView` | 已实现 |
| 1.5.5 图标 12–14 / 20–22px、线性 stroke 1.8、不引入图标库 | `App.kt` Canvas 自绘、`index.html` 内联 SVG、工具栏中文标签 | 已实现 |
| 1.6 配对码输入框 56px、等宽、数字居中、聚焦 2px + 光环、错误态 | `index.html` `.code-input` / `:focus` / `[aria-invalid]` | 已实现（高度 <480px 横屏压缩 50px） |
| 2.1 首页布局：品牌行、标题、主状态卡、三步引导、顶部 ≥40dp、最大宽 480dp | `App.kt` | 已实现 |
| 2.2 状态卡片五态（徽标/地址/配对码/客户端/开关/主按钮/引导） | `App.kt` `StatusCard` + `statusBadgeOf` / `statusCaptionOf` | 已实现 |
| 2.2 复制反馈：对勾 + Toast + 2 秒恢复、失败兜底文案 | `App.kt` `CopyChip` / `copyText` / Toast | 已实现 |
| 2.3 通知权限（Android 13+）在开始共享流程中动态申请；复制优先完整 URL | `SharingHost.android.kt`、`App.kt` | 已实现 |
| 2.4 Desktop 屏幕选择下拉（共享中禁用 + 提示 + 失败提示条） | `PlatformSharingControls.desktop.kt` | 已实现 |
| 2.4 macOS 权限引导 / Windows 防火墙提示（进程内一次） | `PlatformSharingControls.desktop.kt` `PlatformSharingHints` / `FirewallHintState` | 已实现 |
| 2.4 共享中关窗三选项对话框（16dp 圆角、48dp 按钮、托盘不可用降级） | `Main.kt` `AlertDialog` / `DialogAction` / `closeDialogChoices` | 已实现 |
| 2.4 托盘图标/菜单/停止共享提示 | `DesktopTray.kt`、`Main.kt` | 已实现 |
| 2.5 Android 悬浮层入口六态（不支持/未授权/未开启两态/显示中/已隐藏） | `FloatingOverlayUi.kt`、`PlatformFloatingOverlayEntry.android.kt` | 已实现 |
| 2.5 悬浮层透明无 chrome、`FLAG_NOT_FOCUSABLE|NOT_TOUCHABLE`、方案 A 已知采入 | `AndroidFloatingOverlay.kt`、`BoardOverlayView.kt` | 已实现 |
| 2.6 Android 工具栏 2×5 布局、按钮 52×44、令牌与选中/完成态 | `OverlayToolbarView.kt` | 已实现 |
| 2.6 撤销禁用（自己无 finished 笔画，`android-overlay`） | `FloatingOverlayDraw.kt`、`AndroidFloatingOverlay.kt` | 已实现 |
| 2.6 清空无二次确认（面板覆盖演示内容，直接清空） | `AndroidFloatingOverlay.kt` / `OverlayToolbarView.kt` | 已实现（规范 2.6 明示差异） |
| 2.6 隐藏/关闭/停止共享/旋转时工具栏联动 | `AndroidFloatingOverlay.kt` | 已实现 |
| 2.7 PC 置顶层入口五态（不支持/未开启两态/显示中/已隐藏） | `DesktopOverlayUi.kt`、`PlatformSharingControls.desktop.kt` | 已实现 |
| 2.7 PC 置顶层观看穿透 / 绘制整窗命中、工具栏缩放上限 1.5 + 占屏 ≤30% | `DesktopFloatingOverlay.kt`、`DesktopOverlayUi.kt` | 已实现（Windows 实测） |
| 2.7 PC 工具栏忽略 `desktop-overlay` 的撤销禁用/Esc 退出/错误文案 | `DesktopFloatingOverlay.kt`、`DesktopOverlayToolbarView.kt` | 已实现 |
| 3.1 浏览器根布局、顶栏 56px、右侧顺序 状态→人数→权限→尺寸、占位图标 | `index.html` | 已实现 |
| 3.2 配对遮罩：`overlay` 底 + 模糊、面板 420px/内边距 28、窄屏 20 | `index.html` | 已实现 |
| 3.2 配对校验、提交 spinner、错误行内提示、成功淡出 150–200ms | `index.html` | 已实现 |
| 3.3 六种连接状态胶囊（初始未配对中性、认证失败 danger） | `index.html` `STATUS_META` / `.status-*` | 已实现 |
| 3.4 工具栏三分组、`aria-pressed`、禁用 0.38 + `aria-disabled`、线宽双圆点 | `index.html` | 已实现 |
| 3.4 移动端工具栏底部固定 + 横向滚动 + 左右渐变遮罩 | `index.html` `@media (max-width:479px)` | 已实现 |
| 3.4 清空确认对话框 + 等待 ack 防连点 | `index.html` `confirmOverlay` / `clearPending` | 已实现 |
| 3.5 画布 `tabindex=0` + `role=application`、`touch-action:none`、指针样式、单指针 | `index.html` | 已实现 |
| 3.5 标注空态、Toast（2.4s / 错误 3.2s + danger 圆点） | `index.html` `#strokeEmpty` / `showToast` | 已实现 |
| 4 四档断点（<480 / 480–899 / ≥900 / 横屏 <480 高） | `index.html`、`App.kt`、`Main.kt` | 已实现 |
| 4 触摸目标 44/48dp（悬浮工具栏 44dp 豁免） | `App.kt`、`index.html`、`OverlayToolbarView`、`PlatformSharingControls.desktop` | 已实现 |
| 4 `prefers-reduced-motion` 降低动效 | `index.html` | 已实现 |
| 4.1 焦点顺序（以视觉顺序为准）、无正 tabindex | `App.kt`、`index.html` | 已实现 |
| 4.1 焦点可见（Web `:focus-visible` 2px；Compose 自绘焦点环） | `App.kt` `focusRing`、`index.html` | 已实现 |
| 4.1 模态焦点陷阱 + 背景 `inert`/`aria-hidden` + 关闭归还焦点 | `index.html` `setAppInert` / `trapFocus` | 已实现 |
| 4.1 Escape：清空/关窗取消；悬浮层/PC 置顶层绘制时退出绘制；配对遮罩不关闭 | `Main.kt`、`DesktopFloatingOverlay.kt`、`index.html` | 已实现 |
| 4.1 PC AWT 工具栏键盘契约（不可聚焦、Esc 全局监听） | `DesktopFloatingOverlay.kt` | 已实现（按 Q9 豁免焦点环） |
| 5 组件表（StatusCard/CodeDisplay/PairingInput/ToolButton/ModalOverlay/Toast/Stage…） | 四端对应组件 | 已实现 |
| 5.1 状态文案基线 18 条 | `App.kt`、`index.html`、`failureTextOf`、`fatalMessage`、`NONFATAL_ERROR_TEXT` | 已实现 |
| 5.2 空态/错误态通用规范（就地提示、可恢复入口、不暴露内部信息） | 四端 | 已实现 |
| Q1–Q16 存疑裁决（圆角/唯一 Primary/焦点顺序/端口范围/空态/Toast/撤销口径/度量基准/AWT 契约/缩放上限/断点/文案/初始态/禁用透明度/Toast 圆角/画布聚焦） | `docs/UI_DESIGN.md` 已按裁决更新，代码同步 | 已实现 |

---

## 5. 残留 TODO

| 项 | 原因 | 建议时机 |
| --- | --- | --- |
| Web 个别 `18px` 辅助间距（`.pair-foot` / `.confirm-panel` 等）未收敛到 4px 栅格 | 建议性审计项；不影响视觉节奏与功能，本批按“原则上不改代码”保留 | 后续顺手清理（可选，1 分钟改动） |
| `.confirm-panel p` CSS 仍保留但清空确认已合并为单行标题 | 历史样式残留，无 DOM 引用，不影响功能 | 后续清理 CSS 时一并删除（可选） |
| 无透明合成器环境（如无合成器的 Linux / 远程桌面）的 PC 置顶层 `UNSUPPORTED` 文案未人工触发 | 当前仅 Windows 环境；`DesktopOverlayUiTest` 单测覆盖 `unsupportedSystemShowsNoOpenButton()`，未在真实无透明环境目视 | 如后续支持 Linux/macOS 发行，找真实环境验证一次 |
| Android 端“启动失败错误态”截图未在真机触发 | 真机需占满 8080–8099 端口，未引入额外工具；PC 端已真实触发并确认同一错误条/文案组件 | 可用调试包或端口占用 App 补一张（可选） |
| PC 置顶层 / 悬浮层在 macOS / Linux 的透明穿透未实测 | 已知平台限制（README Phase 3-3 已注明）；Windows 实测通过 | 发布跨平台版本前再评估 |

---

## 6. 需用户目视确认的关键项（最多 5 条）

1. **PC 置顶层透明 + 穿透 + 右下角工具栏**：Windows 上开启置顶批注层后，透明区域点击穿透到下层应用；笔画像素与工具栏拦截点击；工具栏大小随屏幕缩放（当前 1.5x 屏上限 1.5 倍）。请确认透明观感与工具栏占比可接受。
2. **Android 悬浮层方案 A 已知副作用**：工具栏与本地绘制笔画会被采入 `/frame.jpg`，浏览器端会在画面中看到工具栏；这是方案 A 的既定表现（非缺陷）。
3. **浏览器移动端底部固定工具栏**：`<480px` 时工具栏贴底、可横向滚动并出现左右渐变遮罩；请确认在真实手机浏览器上不遮挡关键画面。
4. **PC 共享中关窗对话框 + Windows 防火墙提示**：三选项按钮顺序/颜色（accent / danger / text）与提示条“知道了”的视觉是否满意。
5. **整体视觉与缩放**：暗色底/橙色强调、卡片圆角 20、配对码等宽大字号、PC 1.5x 屏下首页字号与间距是否协调。

---

## 7. 是否建议进入“项目收尾”

**建议：是。**

- 功能与 UI 验收面：32 条必须修全部完成；建议修仅 1 项 18px 间距、1 项 Q9 明示豁免、1 条审计误报；可忽略项均有理由；
- 质量门禁：107 项单测全通过、回归 8 + 14 项通过、`assembleDebug` 成功；Android 真机与 PC 桌面均已用当前构建实测并截图；
- 无本批阻塞性 bug、无未处理的协议/测试/依赖变更；
- 建议收尾动作：以本报告 + `docs/screenshots/group4/overview.html` 做最终视觉确认 → README 定稿（补 Phase 4 验收索引，可选）→ 真实使用几天收集体验问题 → 再决定是否启动 H.264/WebRTC 评估或上架材料。

---

## 8. 本批产物与约束核对

- 新增：`docs/UI_ACCEPTANCE_PHASE4.md`、`docs/screenshots/group4/*.png`（14 张）、`docs/screenshots/group4/overview.html`；过程证据在 `composeApp/build/verify_g4/`；
- 未修改：任何业务源码、`protocol/`、`web/www/index.html`、测试、`docs/UI_DESIGN.md`、`docs/UI_AUDIT_PHASE0.md`；
- 未执行：git 操作、协议/测试改动、分发打包（`packageDistribution` / `packagePortable`）。
