# UI 一致性审计报告（Phase 4 · 批次 0）

- 日期：2026-12-17
- 基准规范：`docs/UI_DESIGN.md`（唯一权威，本报告不修改规范）
- 范围：四端 UI 现状 vs 规范差异（只读审计，未改任何业务代码）
- 用途：批次 1–4 的修复清单与验收基线

## 0. 文档自检（核验上一轮修复项是否已落地）

| # | 核验项 | 结论 | 证据 |
| --- | --- | --- | --- |
| 1 | 2.5 / 2.7 卡片圆角引用 | ✅ 已修为 `radiusXl` 20px | `docs/UI_DESIGN.md:191`、`:241` |
| 2 | 2.6 工具栏面板圆角描述 | ✅ 已澄清为“自绘面板值，介于 `radiusMd` 与 `radiusLg` 之间” | `docs/UI_DESIGN.md:224` |
| 3 | 4 节触摸目标豁免 | ✅ 已补“悬浮层工具栏等空间受限控件最小 44×44 dp，其余 48×48 dp” | `docs/UI_DESIGN.md:362` |
| 4 | 2.6 清空无二次确认 | ✅ 已改为说明原因（面板覆盖演示内容，确认弹层会遮挡并打断节奏），并注明与浏览器 3.4 的差异 | `docs/UI_DESIGN.md:229` |
| 5 | 2.6 / 2.7 撤销禁用 | ✅ 两处均已补“撤销在自己无已完成笔画时禁用（与浏览器 3.4 一致）”；**未**提及 `android-overlay` / `desktop-overlay`——UI 规范不涉及 clientId，判定为由实现侧按 clientId 自行推导（见待确认 Q7） | `docs/UI_DESIGN.md:229`、`:251` |
| 6 | Desktop 窗口初始尺寸 | ✅ 文档 4 节为 `480×860dp`，与 `Main.kt:61 rememberWindowState(width = 480.dp, height = 860.dp)` 一致；但 `Main.kt` **未设置最小尺寸**，文档“最小约 400×640dp”无代码落点（端 1 · D50） | `docs/UI_DESIGN.md:357`、`composeApp/src/desktopMain/kotlin/com/hpu/airboard/Main.kt:61` |

自检结论：6 项全部通过，无“未修”或“与代码不一致”的文档问题；第 6 项附带的“最小尺寸未落地”计入端 1 差异。

## 1. 差异统计

| 端 | 必须修 | 建议修 | 可忽略 | 小计 |
| --- | --- | --- | --- | --- |
| 端 1 Compose 发起端首页 | 18 | 33 | 9 | 60 |
| 端 2 Android 悬浮层/工具栏 | 3 | 5 | 5 | 13 |
| 端 3 PC 置顶层/工具栏 | 3 | 5 | 6 | 14 |
| 端 4 浏览器接收端 | 8 | 47 | 19 | 74 |
| **合计** | **32** | **90** | **39** | **161** |

特征：设计令牌层（1.1 色值 / 1.4 圆角 / 2.6 工具栏视觉）落地度高；缺口集中在 **交互状态层**（禁用态、hover/pressed、焦点指示、撤销可用性）与 **文案/数值细节**（字号行高、5.1 基线文案）。

---

## 2. 端 1 · Compose 发起端首页（60 项）

### 2.1 必须修（18）

| 编号 | 文件:行号 | 元素/属性 | 当前值 | 规范值 | 规范章节 |
| --- | --- | --- | --- | --- | --- |
| D01 | App.kt:671-676 | Primary 禁用态 | `Accent.copy(alpha=0.35f)` 底 + 文字 `OnAccent.copy(alpha=0.7f)` | 底 `#4A3A33` + 文字 45% 不透明 | 1.5 / 5 PrimaryButton |
| D02 | App.kt:693-716 | Secondary 禁用态 | 仅文字改 `textMuted`，底与描边不变 | 整按钮 0.45 不透明 | 1.5 / 5 |
| D03 | App.kt:78-85 | 令牌缺失 | 无 `accentPressed`(#E85A24)、无 `overlay` 常量 | 1.1 已有定义（补齐实现，非新增令牌） | 1.1 |
| D04 | App.kt:664-689 | Primary 按下态 | 无 `pressedContainerColor`、无 `scale(0.98)` | `accentPressed` + `scale(0.98)` | 1.5 |
| D05 | App.kt:178-184 | 首页标题 | 32sp / 38sp / Bold | `display` 28 / 34 / 700（窄屏 26sp） | 1.2 / 4 节 |
| D06 | App.kt:633-637 | 配对码 | 26sp / 32sp / Bold / 字距 4sp | `code` 32 / 38 / 0.18em / 700（等宽已符合） | 1.2 |
| D07 | App.kt:106,131-135,375-381,402-406 | 复制反馈 | 仅按钮文案变「已复制」，无对勾图标、无 Toast；1800ms | 图标短暂变对勾 + Toast「地址已复制」/「配对码已复制」，2 秒恢复 | 2.2 |
| D08 | App.kt:503-534 | 首页提示条配色 | `AccentSoft` 底 + `accent` 35% 描边 | warning 12% 底 + 35% 描边 | 2.4（与首页提示条一致） |
| D09 | App.kt:556-579 | 首页服务状态徽标 | 底 `surfaceRaised`、描边 `border`、文字恒 `textMuted` | 状态色 12% 底 + 35% 描边 + 状态色字 | 5 StatusPill |
| D10 | App.kt:540 | 「停止中」徽标色 | `Info`（蓝点） | 灰点 | 2.2 状态徽标表 |
| D11 | App.kt:231-238 | 引导文案 | 单一固定段落，无三步引导、状态不变 | 三步引导；共享中改「让同伴访问 …」；启动中隐藏 | 2.1 / 2.2 |
| D12 | App.kt:670,698 | 按钮圆角 | `RoundedCornerShape(14.dp)` | `radiusMd` 12px | 1.4 |
| D13 | App.kt:587-598 | 复制按钮触摸目标 | 高 ≈26dp | ≥48×48dp | 4 节 |
| D14 | App.kt:523-532 | 提示条「关闭」触摸目标 | 高 ≈24dp | ≥48×48dp | 4 节 |
| D15 | desktop/PlatformSharingControls.desktop.kt:289-300 | 「知道了」触摸目标 | ≈24dp | ≥48×48dp | 4 节 |
| D16 | desktop/PlatformSharingControls.desktop.kt:325-334 | 「关闭」触摸目标 | ≈24dp | ≥48×48dp | 4 节 |
| D17 | App.kt:698-715, 587-607, 523-532 | 焦点指示 | `Box+clickable`，无 `focusable`、无自绘焦点环 | Compose 自绘焦点环（2px accent 外框 + 2px 偏移） | 1.5 / 4.1 |
| D18 | App.kt:482-501 | 错误条样式 | 居中 `danger` 文本 | `danger` 左侧 3px 竖线 + 文案 + 重试按钮 | 5 StatusCard |

### 2.2 建议修（33）

D19 空闲态字段灰显（App.kt:369-373）；D20「—」用 `Warning` 改 `textMuted`（:370）；D21 在线客户端数字非等宽/非 tabular（:413-417）；D22 Secondary 描边恒 `borderStrong`（:704-706）；D23 Secondary 无 hover 底色 `#262B36`（:698-715）；D24 Primary 无 hover `#FF7D4D`（:664-689）；D25 加载态缺内联旋转指示（:456-478）；D26 Primary 无按下视觉反馈（:677-681）；D27 InfoRow 标签 13/18 缺 500 字重（:624-627）；D28 InfoRow 值 15/22 用 Medium(500)（:633-636）；D29 复制成功底 `Success.copy(0.18f)` 超出 10–14%（:591）；D30 预览画布底 `0xFF0A0C10` 非令牌（:766）；D31 预览卡内边距 16dp → 20dp（:739）；D32 卡片之间间距 0 → 12–16（:225）；D33 卡内标题与内容间距 20 → 12（:364）；D34 顶部留白 24dp → ≥40dp（:172）；D35 窄屏适配缺失（<480dp 时卡片 16dp、标题 26sp）（:169-172）；D36 品牌行状态点 10dp → 12–14px（:261-266）；D37 品牌名 16sp/SemiBold/0.4sp 无对应角色（:268-274）；D38 平台标签缺版本号（应为「Android · v0.1.0」）（:276-289）；D39 配对码字距 0.154em → 0.18em（:394-411）；D40 「共享中」徽标缺 8px 光晕（:538-545）；D41 「启动中」徽标缺旋转指示（:538-545）；D42 状态说明文案三处与 5.1 基线不一致（:547-553）；D43 复制失败文案与 5.1 不一致（:493-500）；D44 服务启动失败文案与 5.1 不一致（host/AirBoardController.kt:257）；D45 桌面下拉框 14sp 无规范角色（desktop:160-167,186-193）；D46 Android「未授权」状态字应用 `textMuted`（android/PlatformFloatingOverlayEntry.android.kt:65-72）；D47 Desktop 隐藏开关 Switch 缺全套令牌色（desktop:443-453）；D48 关窗对话框未指定 shape（Material3 默认 28dp）（Main.kt:224-277）；D49 对话框按钮触摸目标 ≈40dp（Main.kt:282-298）；D50 Desktop 窗口未设置最小尺寸（Main.kt:61）；D51 Android 13+ 未申请通知权限（2.3）（android/MainActivity.kt:17-24）。

### 2.3 可忽略（9）

D52「端口」独立行；D53「未获取到局域网 IP」兜底文案；D54 Secondary 无 contentPadding（全宽居中无视觉差）；D55 Primary 未设 lineHeight；D56 StatusPill 高度未显式固定 28dp；D57 平台标签 12sp/Medium；D58 预览空态文案非 5.2 原文（端 1 无对应规范）；D59 提示条「关闭」文案/配色；D60「共享屏幕」标签已合规。

---

## 3. 端 2 · Android 悬浮层 / 工具栏（13 项）

### 3.1 必须修（3）

| 编号 | 文件:行号 | 元素/属性 | 当前值 | 规范值 | 规范章节 |
| --- | --- | --- | --- | --- | --- |
| A1 | overlay/OverlayToolbarView.kt:126-127 | 撤销按钮禁用态 | 恒 `surfaceRaised` 底 + `text` 色，始终可点 | 无自己已完成笔画时禁用（opacity 0.35、不可点） | 2.6 |
| A2 | overlay/OverlayToolbarView.kt:100-128 | `render(state)` 入参 | 仅 `FloatingOverlayDrawState`，无“是否有可撤销笔画” | 同上，需能表达禁用条件 | 2.6 / 3.4 |
| A3 | overlay/AndroidFloatingOverlay.kt:344-347,377-393 | 快照→工具栏刷新链路 | 快照只喂 `BoardOverlayView.updateSnapshot`；`toolbarView.render()` 仅在模式/工具/线宽变化时调用 | 撤销可用性需随快照实时刷新（以 `clientId=android-overlay` 且 finished 的笔画判定） | 2.6 / 3.4 |

### 3.2 建议修（5）

A4 模式键 `contentDescription` 写死「编辑」，绘制态不变（OverlayToolbarView.kt:59,101,141）；A5 选中态未设 `isSelected`/`stateDescription`（:108-125）；A6 线宽键 `contentDescription` 为裸数字（:77,141）；A7 面板容器 `isClickable=true` 但无文案/监听（:54）；A8 屏幕尺寸度量来源不统一（`currentWindowMetrics.bounds` vs `displayMetrics`），底部 72dp 基准可能不一致（AndroidFloatingOverlay.kt:463-472,439-442）。

### 3.3 可忽略（5）

A9 面板描边 `dp(1)` 高密度屏为 2–3px（PC 为 1px）；A10 rect 圆角依赖 stroke join（建议真机目视）；A11 绘制模式吞触摸无可访问替代；A12 每次 render 重建 GradientDrawable；A13 工具栏无按压/悬停态（2.6 未定义）。

---

## 4. 端 3 · PC 置顶层 / 工具栏（14 项）

### 4.1 必须修（3）

| 编号 | 文件:行号 | 元素/属性 | 当前值 | 规范值 | 规范章节 |
| --- | --- | --- | --- | --- | --- |
| P1 | desktop/overlay/DesktopOverlayToolbarView.kt:184-193 + DesktopFloatingOverlay.kt:282-283 | 撤销禁用态 | 无逻辑无视觉，始终可点 | 无自己已完成笔画时禁用（`clientId=desktop-overlay` 且 finished 判定） | 2.6 / 2.7 / 3.4 |
| P2 | desktop/overlay/DesktopFloatingOverlay.kt:108,169 | 错误文案 | `无法显示置顶批注层：${t.message ?: t.javaClass.simpleName}` 暴露异常信息 | 固定文案「发生了什么 + 下一步」，不暴露异常类名 | 5.1 / 5.2 |
| P3 | desktop/overlay/DesktopFloatingOverlay.kt:194-199 + DesktopOverlayToolbarView.kt:91-96 | Escape 退出绘制模式 | `focusableWindowState=false` 且无 KeyListener，收不到 Escape | 绘制模式下 Escape 退出绘制（等价“完成”，恢复穿透） | 4.1 Escape 行（明确点名 PC 置顶层） |

### 4.2 建议修（5）

P4 工具栏无 hover/按压反馈，且 press 即触发（应改 release 命中）（DesktopOverlayToolbarView.kt:44-47,91-96）；P5 AWT 工具栏键盘焦点无可见指示（:91-96）；P6 面板尺寸按 scale 放大但右 12/下 72 未同步放大（DesktopOverlayUi.kt:172-173）；P7 Desktop 隐藏开关 Switch 缺全套令牌色（desktop/PlatformSharingControls.desktop.kt:443-453）；P8 错误提示行无「关闭/重试」入口（:411-420）。

### 4.3 可忽略（6）

P9 描边随 scale 变粗（`BasicStroke(1f)` 在缩放下放大）；P10 `preferredSize` 未随 scale（当前被 bounds 覆盖）；P11 eraser 绘制色 `Color.BLACK`（配 `AlphaComposite.Clear` 不影响结果）；P12 绘制模式背景 alpha=1（1.1 无对应令牌，属工程折衷）；P13 面板底 0xE6≈90.2%（与规范同值）；P14 UNSUPPORTED 文案冗余（按钮已隐藏）。

---

## 5. 端 4 · 浏览器接收端（74 项）

### 5.1 必须修（8）

| 编号 | 行号 | 元素/属性 | 当前值 | 规范值 | 规范章节 |
| --- | --- | --- | --- | --- | --- |
| W1 | 8 | `.btn-primary:disabled` 文字 | `rgba(26,15,10,0.55)` | 文字 45% 透明度 | 1.5 |
| W2 | 392 | `.width-btn .w-label` | `font-size:11px` | 文字最少 12px | 4 节 |
| W3 | 514-519 | `.btn-secondary:disabled` | 无禁用样式 | 0.45 不透明 | 1.5 / 5 |
| W4 | 521-526 | `.btn-danger:disabled` | 无禁用样式 | 同 Secondary | 1.5 |
| W5 | 686-689 | 无画面占位 | 仅 spinner + 文案，无占位图标 | 显示器轮廓内联 SVG + 「等待发起端画面…」 | 3.1 / 5 Stage / 5.2 |
| W6 | 463 | `.code-input` 高度 | 58px | 56px | 1.6 |
| W7 | 1927,1968 | 画面错误文案 | 「画面暂不可用（HTTP 503），正在重试…」 | 503 显示「发起端尚未输出画面」，不显示裸错误码 | 5 Stage / 5.2 |
| W8 | （全文件） | 标注为空空态 | 缺失 | 「暂无标注，在画面上拖动即可标注」caption 12/18 `textMuted`，置舞台底部，首次落笔即消失 | 5.2 |

### 5.2 建议修（47，摘要）

**令牌/数值类**：顶栏底 `rgba(23,26,33,.94)`→`surface`（:83）；舞台阴影第三种值→1.4 两档（:225）；`.stage-notice` 底 `rgba(8,10,14,.62)`→`overlay`（:274）；选中描边 `rgba(255,107,53,.55)`→`accent`（:354,381）；Danger 底 .16→.14（:522）；确认层底 .72→`overlay`（:548）；neutral 胶囊底/描边比例→12%/35%（:166-170）；阴影值、间距脱离 4px 栅格（:438,445,491,553,574）；工具栏按钮 `gap:2px`→4–8（:305,323）；按钮水平内边距统一 18px→Primary 20/Secondary 16（:501）；面板内边距 `28 26 24`→28–32（:419）；顶栏小屏左右 14px→16（:615）；舞台 ≥900px 留白 20→≥24（:211）；Toast 圆角 14px→`radiusPill`（:586）；配对面板宽 `min(100%,420px)`→`min(92vw,420px)`（:417）。

**字体类**：`.pair-title` 24/30/700→`title` 或 `display`（:439-441）；`.stage-notice` 14/21→`body` 15/22（:272-273）；`.pair-desc` 14/22→15/22（:447-448）；按钮文字 15px 无行高→`section` 16/22（:504-505）；`.confirm-panel h2` 18/24/700→`title` 20/26/600（:561-563）；`.confirm-panel p` 14/21→15/22（:568-569）；`.field-error` 12/18→`caption` 12/16（:493-494）。

**状态/行为类**：工具栏禁用缺 `pointer-events:none` + `aria-disabled`（:356,383,723-751）；提交按钮无内联 spinner（:792,1222）；画面尺寸显示阈值 861→1100（:673,609）；顶栏右侧顺序与 3.1 相反（:672-678）；移动端工具栏缺左右渐变遮罩（:316-317）；遮罩无淡出动画（:1256-1257）；输入聚焦边框未加粗到 2px（:482-486）；`.code-input:disabled` .65→.7（:588）；“未配对”初始态配色需与 `auth_failed` 区分（:869,166-170）；工具按钮视觉/触摸未解耦（44×44→视觉 40×40）（:337-338）；线宽示意应为 2/4/8px 双圆点（:743,747,751）；线宽组 ARIA `radiogroup`→规范写 `aria-pressed`（:741-742）；清空确认文案被拆成两处（:808-809）；Toast 错误缺 danger 圆点且统一 2.4s→错误 3.2s（:578-597）；小屏顶栏 52px→56px（:615）；横屏顶栏 46px→48px（:639）；小屏遮罩内边距 24→20（:634）；`modal-open` 死代码，背景缺 `aria-hidden`/`inert`（:1242,1258,1291）；`<canvas>` 缺 `tabindex`/`role`（:685）；RATE_LIMITED 文案与 5.1 不一致（:882,1608）；“笔画 ID 冲突”暴露内部字段（:879）；令牌失效文案暴露协议字段（:1964）；无画面文案两套措辞（:687-689,1190）；`.brand-mark` 18×18/stroke 2→1.5.5 规范（:662,764）；工具栏断点 640 vs 4 节 480（:613）。

### 5.3 可忽略（19，摘要）

径向渐变 accent 微光（:72）、spinner 低透明边框（:285）、placeholder 低透明（:479）、eraser 描边 `#000000`（:2063）、`.pair-foot` 12/18（:540-541）、品牌名/副标题行高（:109-115）、meta/chip/status 行高（:128,140,155）、状态图文 `gap:6px`（:150）、`.brand gap:10px`（:91）、`--radius-sm` 未令牌化（:32-34,103）、`--shadow-card` 未引用（:35）、`:active scale(.985)`（:511）、提交按钮排布（:528-531）、Ctrl/Cmd+Z 触发范围（:2396-2401）、配对遮罩 Escape（:2377-2381）、权限切换 Toast 文案（:1841）、锁图标 14×14（:796）、`.width-btn .dot` 默认尺寸（:389）、`.meta` tabular-nums（:128,1153）。

---

## 6. 建议修复顺序（分批，避免一次改太多）

| 子批 | 内容 | 涉及文件 | 规模 |
| --- | --- | --- | --- |
| 1-A | 端 1 令牌级必须修：D03、D12（圆角）、D05/D06（字号字距）、D01/D02（禁用态）、D04（按下态）、D08（提示条配色）、D09/D10（徽标） | App.kt | 1 文件 |
| 1-B | 端 1 触摸目标与焦点：D13–D17 + D47（Switch 令牌色） | App.kt、desktop/PlatformSharingControls.desktop.kt | 2 文件 |
| 1-C | 端 1 文案与状态（D07 复制反馈 + Toast、D11 引导文案、D18 错误条、D42–D44、D46）+ 5.2 空/错态 | App.kt、AirBoardController.kt、android/desktop 入口卡 | 4–5 文件 |
| 1-D | 端 1 其余建议修（D19–D39、D45、D48–D51） | App.kt、Main.kt、desktop/android 入口卡 | 4 文件 |
| 2-A | 撤销禁用态（Android + PC 共用语义，clientId 分别为 android-overlay / desktop-overlay） | OverlayToolbarView.kt、AndroidFloatingOverlay.kt、DesktopOverlayToolbarView.kt、DesktopFloatingOverlay.kt、commonMain 状态 | 4–5 文件 |
| 2-B | PC 端 Escape 退出绘制 + 错误文案合规 + hover/按压 | DesktopFloatingOverlay.kt、DesktopOverlayToolbarView.kt | 2 文件 |
| 3-A | 浏览器状态缺失类：Secondary/Danger 禁用、11px 字号、输入框高度、无画面占位图标、标注空态 | web/www/index.html | 1 文件 |
| 3-B | 浏览器令牌/数值类（W2 组：色值、阴影、间距、圆角、字体角色） | web/www/index.html | 1 文件 |
| 3-C | 浏览器可访问性与行为类（aria-disabled、inert、canvas tabindex、遮罩淡出、顶栏顺序、断点） | web/www/index.html | 1 文件 |
| 4 | 视觉验收与复核 | — | — |

## 7. 规范存疑 / 待用户裁决（不改规范、不改 UI，先确认）

| 编号 | 议题 | 冲突双方 | 建议裁决 |
| --- | --- | --- | --- |
| Q1 | 主状态卡圆角 | 1.4 `radiusXl` 20px（首页主状态卡片·可选） vs 2.1 布局图 / 5 表 StatusCard `radiusLg` 16 | 统一为 `radiusXl` 20px（现实现已如此），并把 2.1/5 表标注改一致 |
| Q2 | 同屏唯一 Primary | 1.5「同屏只出现一个 Primary（开始共享）」 vs 2.5/2.7 入口卡片用 Primary「开启…批注层」 | 允许悬浮/置顶入口用 Primary（改 1.5 措辞为“主状态区唯一”），或入口改 Secondary |
| Q3 | 焦点顺序 vs 布局顺序 | 4.1 焦点顺序「主按钮 → 浏览器标注开关」 vs 2.1 布局「开关在上、按钮在下」 | 以视觉顺序为准，修正 4.1 焦点顺序表述 |
| Q4 | 端口号是否属内部字段 | 2.2 错误示例含「端口 8080–8099 均被占用」 vs 5.2 禁「端口/协议字段名」 | 允许在错误文案中提及端口范围（用户可据此处理），修正 5.2 措辞 |
| Q5 | 空闲态在线客户端文案 | 2.2「0 台」 vs 5.2「等待浏览器连接」 | 保留「0 台」为数值，空态等待文案另加一行或并入状态说明 |
| Q6 | 端 1 Toast 规范缺失 | 2.2 要求复制反馈 Toast「地址已复制/配对码已复制」，但 5 表 Toast 仅定义浏览器端；5.1 也未收录 | 补 5.1 文案与端 1 Toast 样式（底部居中、2.4s、`surfaceRaised`+`radiusPill`） |
| Q7 | 撤销禁用判定口径与数据来源 | 2.6/2.7 要求“自己无已完成笔画”禁用，但未定义 clientId 口径与数据通道 | 规范补一句：Android 以 `android-overlay`、PC 以 `desktop-overlay` 的 finished 笔画为准，数据来自本地 StrokeSnapshot |
| Q8 | 悬浮工具栏 72dp 底部边距基准 | “屏幕物理底部” vs “已扣导航栏的可用区底部”（Android 两条度量路径不同） | 明确以可用区底部（`currentWindowMetrics`）为准 |
| Q9 | AWT 工具栏键盘契约 | 4.1 Escape 行点名 PC 置顶层，但 AWT 工具栏不可聚焦、无焦点样式 | 规范补 AWT 键盘契约（Esc 退出绘制、Tab 顺序、焦点环 2px accent） |
| Q10 | PC 工具栏缩放上限 | 2.7 按 scaleX 放大，但 4K@100% 时 scaleX=1.0 无改善；2x 屏上面板占比可达 ~30% | 增加上限（如 ≤1.5）与最小占屏比例约束 |
| Q11 | 浏览器工具栏断点 | 3.1「<640px 底部固定」 vs 4 节「<480px 固定 / 480–899 悬浮」 | 以 4 节表为准，修正 3.1 措辞 |
| Q12 | 无画面文案两套 | 3.1/5 表 Stage「等待发起端画面…」 vs 5.1/5.2「发起端已连接，等待画面…」 | 统一为 5.1 基线 |
| Q13 | “未配对”初始态配色 | 3.3 将“未配对”归入 `auth_failed`(danger)，但初始态也显示未配对 | 3.3 增加“初始未配对”独立状态（中性色）与文案 |
| Q14 | 禁用透明度 | 1.5 Ghost/Icon 0.35 vs 3.4/5 ToolButton 0.38 | 统一为 0.38（现实现）或 0.35，需择一 |
| Q15 | Toast 圆角 | 5 表要求 `radiusPill`，1.4 未列 Toast 值 | 1.4 补 `radiusPill` 适用于 Toast |
| Q16 | 画布可聚焦性 | 4.1 焦点顺序含“画面舞台”、Ctrl+Z 需画布聚焦，但 3.5 未规定 canvas role/tabindex | 3.5 补 canvas `tabindex="0"` + `role="application"`（或等价） |

## 8. 本批说明

- 本批为只读审计：未修改任何业务代码、协议、构建配置；未引入依赖；未执行打包命令。
- 审计方法：四端并行只读检索 + 与 `docs/UI_DESIGN.md` 逐条对照，差异均给出文件:行号与具体数值。
- 尚未做的验证：本批未截图、未运行测试（无代码改动）；各子批完成后需补截图与回归验证。
