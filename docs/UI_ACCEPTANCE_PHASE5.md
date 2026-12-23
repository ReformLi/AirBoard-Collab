# AirBoard-Collab 最终验收报告（Phase 5 · 批次组 5）

- 日期：2026-12-20
- 范围：UI 规范重写（`2.6` Android 悬浮工具栏 / `2.7` PC 置顶工具栏 / `2.9` Android 设置弹框 / `1.5.5` 图标规范 / `4.1` 键盘导航），`DEVICE_TEST_CHECKLIST.md` 更新，四端最终截图汇总与新需求对照
- 性质：**只改文档**（`docs/UI_DESIGN.md`、`docs/DEVICE_TEST_CHECKLIST.md`、新增本报告与 `docs/screenshots/group5/`）；**未修改任何业务代码、测试、协议、依赖**；未执行 git / 打包命令
- 结论：**通过**。140 项单测全绿、14 项协议回归通过、`assembleDebug` 成功；组 1–4 新需求逐项落地并与重写后的 `UI_DESIGN.md` 一致；停在最终视觉确认节点

---

## 1. 验证基线

| 项目 | 结果 |
| --- | --- |
| `:composeApp:desktopTest --rerun-tasks --offline` | **BUILD SUCCESSFUL，140 项全通过，0 失败 / 0 错误 / 0 跳过**（19 个测试类；`DesktopOverlayUiTest` 19 项、`FloatingOverlaySettingsTest` 6 项、`OverlayDrawTest` 11 项等） |
| `AIRBOARD_RUN_REGRESSION=1` 同轮重跑 | `KtorAirBoardServerIntegrationTest` 输出 `✓ 全部通过：8 项` 与 `✓ 全部通过：14 项`（基础 8 + `--edges` 6）；`KtorAirBoardServerEdgeTest` 6 项通过；总计 140 项全通过 |
| `:composeApp:assembleDebug --offline` | **BUILD SUCCESSFUL**（38 tasks up-to-date，仅确认当前源码可构建） |
| 截图补拍 | 组 4 的 `07_drag_mid_following_mouse.png`、`08_drag_released_no_snap.png` 已用当前构建重新采集（拖动中/松手后均无 tooltip 气泡残留）；其余截图复用组 1–4 实测 |
| 文档自检 | 对 `UI_DESIGN.md` 2.6 / 2.7 / 2.9 / 1.5.5 与实现源码逐条对照（见第 5 节），无矛盾项 |

---

## 2. 四端最终截图汇总

> 总览页：`docs/screenshots/group5/overview.html`（浏览器直接打开，含跨端并排与分端卡片）。
> 跨端并排合成图：`docs/screenshots/group5/android_vs_pc_toolbar.png`（Android 折叠/展开 ↔ PC 折叠/展开）。

### 2.1 跨端对比（Android vs PC 工具栏）

| 文件 | 说明 |
| --- | --- |
| `docs/screenshots/group5/android_vs_pc_toolbar.png` | 左 Android（真机）、右 PC（Windows）：折叠态铅笔主按钮、展开态眼睛主按钮 + 画笔高亮并排；同一竖排形态、同一令牌与图标风格 |

### 2.2 Android（真机 HUAWEI HWI-AL00 / Android 9，1080×2160）

| 场景 | 截图（`docs/screenshots/`） | 说明 |
| --- | --- | --- |
| 折叠态 | `group2/04_overlay_collapsed.png` | 开启悬浮层后仅显示主按钮（铅笔），面板约 68×60dp |
| 展开编辑态 · 4 工具各选中 | `group2/05_expanded_edit_pen_selected.png`（画笔）、`group2/07_rect_selected.png`（矩形）、`group2/09_arrow_selected.png`（箭头）、`group2/10_eraser_selected.png`（橡皮） | 主按钮变眼睛（实心 accent），任一时刻有且仅有一个工具高亮；画笔默认选中 |
| 撤销禁用 / 可用 / 撤销后 | `group2/13_undo_disabled_no_strokes.png`、`group2/14_pen_drawn_undo_enabled.png`、`group2/15_after_undo_disabled.png` | 无可撤销笔画 `opacity 0.38` 且不可点；画一笔恢复，撤销后回禁用 |
| tooltip | `group2/16_tooltip_watch_expanded.png`、`group2/20_tooltip_edit_collapsed.png`、`group2/22_tooltip_tool_rect_while_pen_selected.png` | 长按 ≥500ms 显示系统 Toast（观看 / 编辑 / 工具名），不触发点击 |
| 拖动与吸附 | `group2/17_drag_mid_following_finger.png`、`group2/18_snapped_left_bottom_clamped.png`（左吸附）、`group2/26_drag_expanded_mid_following_finger.png`、`group2/27_snapped_right_bottom_clamped.png`（右吸附） | 长按后移动进入拖动，松手 200ms 吸附最近左/右边缘（横竖屏均左右） |
| 折叠/展开位置保持与持久化 | `group2/19_collapsed_left_bottom.png`、`group2/21_reenabled_position_restored.png`、`group2/28_right_collapsed_bottom.png`、`group2/29_right_expanded_again_bottom.png`、`group3/13_after_app_restart_dialog_persisted.png` | 折叠/展开共用底边锚点；关闭再开启、重启 App 后侧边 + 垂直比例恢复 |
| 旋转适配 | `group2/23_landscape_left_edge_clamped.png`、`group2/24_rotation_landscape_left_within_screen.png`、`group2/25_rotation_back_portrait_position_restored.png` | 横屏按 `y_ratio` 重定位并约束屏内，旋回竖屏恢复原位置 |
| 设置弹框 | `group3/01_settings_dialog_full.png`、`group3/14_portrait_dialog_final_build.png`、`group3/15_landscape_dialog_width_capped_scrollable.png` | 屏幕中央卡片 + `overlay` 遮罩；6 色一行、2/4/8 三档、30–100% 滑块、清空图层入口 |
| 颜色 / 大小 / 透明度 | `group3/02_color_blue_size8_selected.png`、`group3/03_alpha_50_realtime_toolbar_dimmed.png`、`group3/04_closed_by_mask_toolbar_50pct.png`、`group3/05_reopen_dialog_persisted_selection.png`、`group3/11_reopen_overlay_settings_persisted.png`、`group3/12_blue_stroke_linewidth8_after_dialog_closed.png` | 蓝 `#007AFF` + 线宽 8 新笔画生效；透明度 50% 仅作用于工具栏面板；关闭/重开/重启后设置回显 |
| 清空二次确认（卡片内切换视图） | `group3/06_clear_confirm_view.png`、`group3/07_cancel_returns_to_settings.png`、`group3/08_after_clear_dialog_closed_canvas_empty.png` | 文案“清空所有标注？此操作不可撤销”；取消返回设置、确认清空后关闭弹框并清空画布 |
| 遮罩行为 | `group3/09_mask_tap_on_toolbar_closes_without_tool_action.png`、`group3/10_card_tap_keeps_dialog_open.png` | 点遮罩关闭且不触发工具栏按钮；点卡片内（含空白）不关闭 |

### 2.3 PC 桌面（Windows，2560×1600 @1.5x，`docs/screenshots/group4/`）

| 场景 | 截图 | 说明 |
| --- | --- | --- |
| 折叠态 | `01_collapsed_pencil.png` | 仅主按钮（铅笔），面板 68×60 逻辑像素 × scale，整体 alpha 90% |
| 展开编辑态 | `02_expanded_eye_pen_selected.png`、`05_rect_selected.png`、`04_red_pen_stroke_full.png`、`06_red_rect_drawn_full.png` | 7 键竖排（主按钮眼睛 + 画笔/矩形/箭头/橡皮/撤销/清空）；工具单选默认画笔；红 `#FF3B30`、线宽 4 绘制 |
| 拖动跟随 / 不吸附（组 5 补截干净版） | `07_drag_mid_following_mouse.png`、`08_drag_released_no_snap.png` | 按住拖动面板跟随鼠标，松手停在当前位置不吸附；画面无 tooltip 残留 |
| 折叠/展开位置保持 | `09_collapsed_after_drag_same_bottom.png`、`10_expanded_again_position_kept.png` | 折叠/展开底边与左缘不变 |
| 撤销 | `11_after_undo_once_rect_removed.png`、`12_after_undo_twice_empty_undo_disabled.png`、`13_undo_disabled_after_undo.png` | 无可撤销时整键 `opacity ×0.38` 且点击无反应 |
| 清空二次确认 | `14_clear_confirm_dialog_full.png`、`15_clear_confirm_card.png`、`19_after_confirm_clear_canvas_empty.png` | 全屏遮罩 + 居中卡片；确认后画布为空、撤销回禁用 |
| 取消路径 | `16_mask_click_cancel_still_one_stroke.png`、`17_cancel_button_still_one_stroke.png`、`18_esc_cancel_still_one_stroke.png` | 点遮罩 / 取消 / Esc 均取消且保留已有笔画 |
| 位置持久化 | `20_position_restored_after_retoggle.png`、`21_toolbar_position_restored_after_restart_collapsed.png`、`22_toolbar_position_restored_after_restart_expanded.png` | 关闭再开启、杀进程重启 App 后恢复保存位置（折叠/展开底边一致） |
| tooltip | `24_tooltip_hover_pen.png`、`25_tooltip_hidden_while_dragging.png` | 悬停 450ms 自绘气泡显示“画笔”；按下拖动立即隐藏 |
| 跨端广播 → 浏览器 | `23_red_strokes_after_restart_relay_to_browser.png` | PC 红笔经 `draw_relay` 广播；browser 角色 WS 客户端收到 start/move/end（`color:#FF3B30`、`lineWidth:4`）与快照 |

### 2.4 浏览器（桌面 1280×800 / 移动端，`docs/screenshots/group3/`）

| 场景 | 截图 | 说明 |
| --- | --- | --- |
| 已连接 / 画面与工具栏 | `group3/after_connected.png`、`group3/before_connected.png` | 顶栏状态、舞台与底部工具栏 |
| color 渲染（组 1 已接入，组 3 实拍复用） | `group3/after_drawn.png`、`group3/before_drawn.png` | 浏览器按 `draw_start.color` 渲染笔画（默认红 `#FF3B30`），与 Android / PC 颜色一致；清空确认沿用 3.4 |
| 移动端布局 | `group3/after_mobile.png`、`group3/before_mobile.png` | 底部固定工具栏、横向滚动 |

---

## 3. 新需求对照表（组 1–4 全部需求）

| 需求 | 状态 | 实现 / 证据 |
| --- | --- | --- |
| 折叠 / 展开 | ✅ | commonMain `FloatingOverlayDrawState.panelExpanded` 单一真源；Android `OverlayToolbarView` 折叠 68×60 / 展开 68×348；PC `DesktopOverlayToolbarView` 折叠 68×60 / 展开 68×348 × scale；截图 `group2/04,05`、`group4/01,02` |
| 拖动 + 吸附（Android） | ✅ | 长按 ≥500ms 后移动 >8dp 进入拖动；松手 200ms `ValueAnimator` 吸附最近左/右边缘（12dp 边距），横竖屏均左右；`group2/17,18,26,27` |
| 拖动不吸附（PC） | ✅ | 阈值 8 逻辑像素 × scale（屏幕坐标增量）；窗口跟随并约束共享屏内；松手原地不动；`group4/07,08` |
| 主按钮整合 | ✅ | 折叠=铅笔 / 展开=眼睛；点击同步切换 折叠⇄展开 + 非编辑⇄编辑（`togglePanel()` 派生 `isDrawing`）；Android/PC 共用状态机；`group2/04,05`、`group4/01,02` |
| 矢量图标 | ✅ | Android 8 个 `ic_overlay_*.xml` VectorDrawable（24×24、1.8 描边、round cap/join、运行时着色）；PC `DesktopOverlayIcons` Graphics2D 自绘同源 path（含 `CLEAR` 垃圾桶）；`UI_DESIGN.md` 1.5.5 已补齐清单 |
| 工具单选 | ✅ | 编辑/绘制模式下必有且仅有一个高亮，默认 `PEN`；点击已选中项返回原状态不回调；`group2/05,07,09,10`、`group4/02,05` |
| 撤销禁用 | ✅ | 判定 `clientId = android-overlay / desktop-overlay` 且 `finished` 的本地笔画；无时 Android `alpha=0.38 + isEnabled=false`，PC 整键 ×0.38 且不响应；`group2/13,14,15`、`group4/11,12,13` |
| 设置弹框（Android） | ✅ | `OverlaySettingsDialog` 独立悬浮窗：屏幕中央卡片 + `overlay` 遮罩；颜色 6 色、大小 2/4/8、透明度 30–100%（步进 5%）、清空图层；`UI_DESIGN.md` 2.9；`group3/01–05,11–15` |
| 清空二次确认 | ✅ | Android：设置弹框内卡片视图切换（取消返回设置、确认清空后关闭并清空）；PC：工具栏末尾清空按钮 → 全屏遮罩 + 居中卡片（取消/确认清空/遮罩/Esc）；文案统一“清空所有标注？此操作不可撤销”；`group3/06–08`、`group4/14–19` |
| 持久化 | ✅ | Android 工具栏 `SharedPreferences("airboard_overlay_toolbar")`（`edge` + `y_ratio`）；设置 `airboard_overlay_settings`（`color` / `line_width` / `panel_alpha_percent`）；PC `java.util.prefs`（`toolbar_x_permille` + `toolbar_bottom_permille`）；`group2/19,21,28,29`、`group3/05,11,13`、`group4/20–22` |
| tooltip | ✅ | Android 长按 ≥500ms 系统 Toast（编辑/观看/画笔/矩形/箭头/橡皮/撤销/设置）；PC 悬停 450ms 自绘气泡（左侧优先，空间不足转右侧）；`group2/16,20,22`、`group4/24,25` |
| 颜色跨端 | ✅ | 协议 `draw_start.color`（组 1）→ `BoardStrokeRenderer` 按 `Stroke.color` 渲染；Android 默认 `#FF3B30`（可调 6 色）；PC 固定 `#FF3B30`；浏览器按 color 渲染；`group4/23`、`group3/after_drawn.png` |
| 折叠/展开位置保持 | ✅ | 两端均保持底边（展开向上生长、折叠向下收回）与水平侧/左缘不动；`group2/28,29`、`group4/09,10,21,22` |
| 工具栏透明度 | ✅ | 设置弹框滑块仅改变工具栏面板整体 alpha（默认 90%），弹框/标注不受影响；`group3/03,04` |
| 已知副作用（方案 A） | ✅（已知） | 工具栏/设置弹框不设 `FLAG_SECURE`，会被采入 `/frame.jpg`，浏览器可见；已在 `UI_DESIGN.md` 2.6、`DEVICE_TEST_CHECKLIST.md` 8.3 / 10 记录 |

---

## 4. 残留 TODO

| 项 | 说明 | 建议时机 |
| --- | --- | --- |
| PC hover 二级子框（颜色/大小/透明度调整入口） | 本批 PC 端按决策不提供设置弹框，固定红 `#FF3B30` / 线宽 4 / 面板 90%；`UI_DESIGN.md` 2.7 已注明“未来以 hover 二级子框提供调整入口” | 后续可选迭代 |
| PC tooltip 自绘气泡是否与 Android 视觉完全对齐 | Android 使用系统 Toast（短时、系统样式）；PC 使用自绘气泡（`surface` 底 + 圆角 8）；当前按各自平台习惯实现，2.6 / 2.7 分别记录 | 如用户希望统一视觉，可后续把 Android 也改为自绘气泡或调整 PC 气泡尺寸/位置 |
| PC 清空确认按钮高 40 逻辑像素 | 鼠标桌面场景低于 4 节 44/48 触控基线；若未来支持触屏 Windows 设备建议提升至 44 | 支持触屏 PC 时顺手调整 |
| macOS / Linux 的 PC 置顶层透明穿透 | 仅 Windows 实测；macOS / Linux 预期不穿透并按降级文案验收（沿用 Phase 4 记录） | 发布跨平台版本前补测 |
| Android 端组 5 未重拍新截图 | 组 5 不改代码；组 2 / 组 3 的 Android 真机截图直接复用（当前构建仅文档变更） | 无需重拍（如需最终宣传图可后续统一补拍） |

---

## 5. 与 `UI_DESIGN.md` 的最终一致性确认

| 规范章节 | 对照实现 | 结论 |
| --- | --- | --- |
| `2.6` 悬浮批注层工具栏（Android） | `OverlayToolbarView.kt`（竖排、68dp 宽、折叠 60dp / 展开 348dp、52×44、间距 4、内边距 8、`#0E1014` 90% + 1px `#2A2F3A` + 圆角 14、主按钮铅笔/眼睛、工具选中 accentSoft+accent、撤销 0.38、长按 500ms Toast、移动 >8dp 取消、长按后拖动）；`AndroidFloatingOverlay.kt`（200ms 吸附动画、左右边缘 12dp、`currentWindowMetrics.bounds`、`SharedPreferences("airboard_overlay_toolbar")` 的 `edge`/`y_ratio`、展开折叠保持底边）；`FloatingOverlayDraw.kt`（`panelExpanded` 单一真源、`togglePanel/selectTool/withUndoAvailable`） | 一致 |
| `2.7` PC 置顶批注层与工具栏 | `DesktopOverlayUi.kt`（入口五态与 ACTIVE 提示“再点“观看”恢复穿透”、工具栏基准 68×60/348、`desktopOverlayToolbarScale` 上限 1.5 + 展开面积 ≤30%、`desktopOverlayToolbarSize/Clamp/ResizeBounds/AnchorRatio/BoundsFromAnchorRatio`、清空确认文案、面板 alpha 0.90）；`DesktopOverlayToolbarView.kt`（竖排 7 键 + 清空末尾、8 个自绘图标调用、清空 Secondary + Danger、撤销 ×0.38、悬停 450ms 自绘气泡、屏幕坐标拖动阈值、不吸附）；`DesktopOverlayConfirmDialog.kt`（遮罩 rgba(8,10,14,0.82)、340×140 卡片、圆角 16、内边距 24、取消/确认清空）；`DesktopOverlayToolbarPositionStore.kt`（`com/hpu/airboard/desktop-overlay` 的 `toolbar_x_permille`/`toolbar_bottom_permille`） | 一致 |
| `2.9` 悬浮批注层设置弹框（Android） | `OverlaySettingsDialog.kt`（独立 `TYPE_APPLICATION_OVERLAY` 全屏窗口、不设 `FLAG_NOT_FOCUSABLE`、卡片宽 `min(360dp, 屏宽−40dp)` 下限 240dp、内边距 20dp、圆角 16dp、1px border、elevation 12dp、可滚动、6 色一行、2/4/8 三档、透明度 30–100% 步进 5%、清空图层 → 卡片内确认视图、遮罩/返回键关闭）；`SettingsControls.kt`（色块 34dp + 选中 2dp accent 外环、档位圆点 5/8/13dp、滑块 4dp 轨道 + 20dp 拇指 + 内圈 4dp、disabled/selected 语义）；`OverlaySettingsStore.kt`（`airboard_overlay_settings` 的 `color`/`line_width`/`panel_alpha_percent`）；`FloatingOverlaySettings.kt`（默认红/4/90%、步进吸附、非法值回退） | 一致 |
| `1.5.5` 图标规范 | 新增 8 图标清单与悬浮层图标规格：Android `ic_overlay_pencil/eye/pen/rect/arrow/eraser/undo/settings.xml` 均为 24×24 viewport、1.8 描边、round cap/join；PC `DesktopOverlayIcons.kt` 8 图标（含 `CLEAR` 垃圾桶，9 行表中以“—”区分平台有无） | 已更新并一致 |
| `4.1` 键盘导航 | `DesktopFloatingOverlay.kt` 全局 `KeyEventDispatcher`：清空确认弹框打开时 Esc 取消弹框并消费；否则仅绘制模式 Esc 折叠回观看；非绘制/隐藏不拦截；Android 设置弹框返回键关闭 | 已更新并一致 |
| `2.5` / `2.7` 入口卡片文案 | `FloatingOverlayUi.kt` 与 `DesktopOverlayUi.kt` 的 ACTIVE 提示均为“再点“观看”恢复穿透”；文档已同步为与代码一致的文案 | 已对齐 |
| `5` 组件清单 / `5.1` 文案基线 | 新增 `OverlayToolbar`、`DesktopOverlayToolbar`、`OverlaySettingsDialog`、`OverlayConfirmDialog`、`TooltipBubble` 行；5.1 新增设置弹框分组文案、确认按钮与 tooltip 文案 | 已更新并一致 |
| `DEVICE_TEST_CHECKLIST.md` | 新增 8.3（竖排折叠/展开、主按钮、工具单选、撤销、tooltip、拖动吸附、底边保持、位置持久化、设置弹框全项、清空确认、遮罩/返回、持久化、联动清理）；第 10 节旧“2 行 × 5 键 / 编辑完成 / 工具栏线宽清空”改为新形态；第 11 节 PC 新增竖排折叠展开、拖动不吸附与持久化、tooltip、撤销禁用、清空二次确认，更新 140 项单测计数；第 9 节计数同步 140 | 已更新并一致 |

**文档自检发现并处理的旧描述**（均在文档内修正，未改代码）：
- `UI_DESIGN.md` 1.1：`accent` 不再等同“画笔颜色”；新增 `strokeDefault #FF3B30` 与 6 色说明；
- `2.5`：ACTIVE 提示“再点‘完成’”改为与代码一致的“再点‘观看’”；
- `2.6` / `2.7`：旧 2×5 / 292×108 / 编辑-完成 / 工具栏内线宽与清空 / 清空无确认 / 中文短标签全部替换为重写后的现实现描述；
- `4.1`：Escape 与 PC AWT 工具栏行更新（补清空确认弹框优先消费 Esc、“观看”措辞）。

---

## 6. 需用户目视确认的关键项（最多 5 条）

1. **Android 竖排工具栏折叠/展开 + 主按钮**：折叠态铅笔、展开态眼睛（实心 accent）与 7 键排布（末尾“设置”）；请打开 `group5/android_vs_pc_toolbar.png` 与 `group2/04,05` 确认观感。
2. **PC 工具栏与 Android 的并排一致性**：同一竖排比例与令牌，PC 末尾为“清空”（Secondary 底 + 红色垃圾桶图标，非整块红底）；确认该清空样式与布局可接受。
3. **PC 清空二次确认弹框**：全屏遮罩 + 居中 340×140 卡片（`group4/14,15`），文案与按钮视觉是否与 Android 设置弹框一致。
4. **Android 设置弹框与清空确认视图**：6 色色块、2/4/8 档位、透明度滑块、卡片内切换清空确认（`group3/01,02,03,06`），并注意透明度 50% 时工具栏整体变淡而弹框不受影响（`group3/03`）。
5. **PC tooltip 自绘气泡**：悬停 450ms 显示于面板左侧、`group4/24` 的位置与尺寸是否满意；是否接受与 Android 系统 Toast 的不同平台表现。

---

## 7. 是否建议进入“项目收尾”

**建议：是（待用户最终视觉确认后）。**

- 组 1–4 的 11 项新需求全部有实现与截图证据，组 5 文档重写与实现逐条一致；
- 质量门禁：140 项单测 0 失败、协议回归 14 项全通过、`assembleDebug` 成功；
- 本组零代码改动、零协议改动、零新增依赖；无阻塞性缺陷；
- 待确认项：以上 5 条目视确认点；PC hover 二级子框与 tooltip 视觉统一为可选 TODO，不阻塞收尾。

---

## 8. 组 6 后续修订（2026-12-20，验收后真机反馈）

> 用户真机目视后提出 4 项 Android 悬浮框调整，本组仅改 Android 实现（PC 工具栏不变），并同步 `UI_DESIGN.md` 2.6 与 `DEVICE_TEST_CHECKLIST.md` 8.3 / 10。

| 调整项 | 实现 |
| --- | --- |
| 手机端整体缩小 | 面板宽 68→**54dp**；折叠高 60→**48dp**；展开高 348→**294dp**；按钮 52×44→**44×38dp**；间距 4→**3dp**；内边距 8→**5dp**；面板圆角 14→**12dp**、按钮圆角 10→**8dp**；图标保持 24×24；`OverlayToolbarView` 常量 |
| 向下展开 / 向上折叠，主按钮不动 | 改为顶边（主按钮所在边）锚点：`overlayToolbarYKeepingTop(anchorY, panelHeight, screenHeight)`，展开向下生长、折叠向上收回；仅展开后下方空间不足时上移到恰好放得下，此后以新顶边为准，折叠不跳回；水平保持吸附边缘 |
| 仅主按钮可拖动 | 触摸判定按 `pressedButton === mainButton` 区分：只有主按钮按下后移动 > 8dp 触发拖动；其他按钮/面板空白移动仅取消点击，不移动工具栏 |
| 去掉长按拖动 | 主按钮按住移动即进入拖动（无需 500ms），主按钮不再有长按 tooltip；其他按钮保留长按 500ms tooltip（不参与拖动） |

- **真机验证**（Huawei 1080×2160 / density 480 / Android 9，`adb` 实机操作）：
  - 折叠态 54×48dp、展开态 54×294dp 向下展开且主按钮 y 不变（`screenshots/group6/01`→`02`）；
  - 主按钮按住直接拖动并吸附左边缘（`03`）、左侧展开仍向下且顶边不变（`04`）；
  - 非主按钮（画笔）拖动 800ms → 面板原位不动、不改选中（与 `04` 截屏逐像素一致）；
  - 拖到底部后展开上移到 `y = 屏高 − 展开高`（`05`→`06`），折叠后保持新顶边不跳回（`07`）。
- **自动化验证**：`desktopTest --rerun-tasks --offline` **141 项全通过**（新增 `FloatingOverlayUiTest.androidToolbarExpandsDownwardAndShiftsOnlyWhenBottomSpaceInsufficient`）；`AIRBOARD_RUN_REGRESSION=1` 全量重跑 141 项全通过、回归 `✓ 全部通过：8 项` 与 `✓ 全部通过：14 项`；`assembleDebug --offline` 成功；设备 `logcat` 无 `FATAL EXCEPTION` / 窗口异常。
- **截图**：`docs/screenshots/group6/01`–`07`（真机 PNG）。
- 组 5 的截图（group2–group5）为组 6 前历史快照，旧尺寸以本组 `group6` 为准。

---

## 9. 组 7 后续修订（2026-12-20，PC 端跟随 Android 组 6 调整）

> 用户要求“PC 端也这样整”。本组仅改 PC（Desktop）实现：`DesktopOverlayToolbarView`、`DesktopOverlayUi`、`DesktopOverlayToolbarPositionStore`、`DesktopFloatingOverlay` 与 `DesktopOverlayUiTest`，并同步 `UI_DESIGN.md` 2.7 / 1.5.5 / 组件清单与 `DEVICE_TEST_CHECKLIST.md` 第 11 节。Android、commonMain、协议、浏览器与依赖均未触碰。

| 调整项 | 实现 |
| --- | --- |
| PC 工具栏紧凑化（与 Android 2.6 同尺寸） | 面板宽 68→**54** 逻辑像素；折叠高 60→**48**；展开高 348→**294**；按钮 52×44→**44×38**；间距 4→**3**；内边距 8→**5**；面板圆角 14→**12**、按钮圆角 10→**8**；图标保持 24×24；仍按屏幕缩放因子放大（上限 1.5、展开面积 ≤30%），1.5x 屏下实际为 81×72 / 81×441 逻辑像素；`DesktopOverlayUi` 基准尺寸同步为 54×294 |
| 向下展开 / 向上折叠，主按钮不动 | `desktopOverlayToolbarResizeBounds` 改为保持**顶边（主按钮所在边）**与左缘：展开向下生长、折叠向上收回；下方空间不足时由 `desktopOverlayToolbarClamp` 上移到 `y = 屏底 − 展开高`，此后以新顶边为准（折叠不跳回旧位置） |
| 仅主按钮可拖动 | `DesktopOverlayToolbarView` 拖动候选在按下瞬间按落点按钮判定（`pressedIndex == 0` 即 `TOGGLE_PANEL`）：按住主按钮移动 > 8 逻辑像素 × scale 即拖动（PC 原本无长按门槛）；非主按钮 / 面板空白区移动超过阈值只取消本次点击，不移动工具栏、不改选中态 |
| 位置持久化改为顶边锚点 | `DesktopOverlayToolbarPositionStore` 改用 `toolbar_top_permille`（顶边 ÷ 屏高千分比）；`desktopOverlayToolbarAnchorRatio` / `BoundsFromAnchorRatio` 改以顶边换算；保存时自动移除旧键 `toolbar_bottom_permille`（旧值不再读取，升级后首次开启回落默认右下位置） |
| 保持不变 | 不吸附、无设置弹框（颜色 #FF3B30 / 线宽 4 / 透明度 90%）、清空末尾 + 二次确认弹框（340×140 遮罩 0.82）、悬停 450ms 自绘气泡 tooltip、Esc 契约、图标与视觉令牌 |

- **PC 实机验证**（Windows 2560×1600 / 缩放 1.5，`python` 截屏 + 鼠标注入，真实 `:composeApp:run`）：
  - 默认折叠态位于右下角 54×48 逻辑像素（物理 121×108，`screenshots/group7/01`）；
  - 中部展开：面板顶边物理 y 保持 442 不动、向下生长到 7 个按钮全显（`03`→`04`）；
  - 按住主按钮直接拖动到屏幕中部（无需长按），松手停在落点不吸附（`03`）；
  - 在“画笔”按钮上按住拖动 → 与拖动前工具栏区域逐像素比对仅 1px 边缘杂点，面板未移动、选中态不变（`04`→`05`）；
  - 拖到底部后展开 → 面板上移到贴底（顶边物理 939 = 1600 − 661.5），折叠后保持新顶边不跳回（`06`→`07`→`08`）；
  - 悬停“矩形”450ms → 面板左侧显示自绘气泡“矩形”（`09`）；
  - 清空 → 全屏遮罩 + 居中确认卡片（340×140 逻辑像素，`10`）；确认清空后预览回到 0 笔；
  - 关闭置顶批注层再开启 → 工具栏恢复到关闭前位置（顶边 939 物理，`11`）。
- **自动化验证**：`desktopTest --rerun-tasks --offline` **142 项全通过**（`DesktopOverlayUiTest` 20 项：重写 resize / anchor 用例为顶边语义，新增 `desktopToolbarGeometryMatchesCompactAndroidSpec`）；`AIRBOARD_RUN_REGRESSION=1` 全量重跑 142 项全通过、回归 `✓ 全部通过：8 项` 与 `✓ 全部通过：14 项`；`assembleDebug --offline` 成功。
- **截图**：`docs/screenshots/group7/01`–`11`（PC 实机 PNG + 局部裁剪）；组 4 的 PC 截图（`group4/01`–`25`）为组 7 前历史快照，PC 旧尺寸以本组 `group7` 为准。

## 10. 组 8 后续修订（2026-12-20，Android 设置弹框增加右上角关闭叉号）

- **反馈与根因**：设置弹框此前仅支持“点遮罩”与系统返回键关闭，缺少显式可见的关闭入口；真机上遮罩点击不易被察觉/触达，用户需要类似广告右上角“×”的主动关闭按钮。
- **改动**（仅 `OverlaySettingsDialog.kt` + 文档，不动工具栏、PC、协议、依赖）：
  - 卡片容器由 `LinearLayout` 改为 `FrameLayout`，在两个内容视图（设置 / 清空确认）之上常驻右上角圆形“×”：30×30dp、距上/右各 8dp、半透明 `border` 圆底 `0x4D2A2F3A` + 1px `0x33FFFFFF` 描边、`text` 白色 1.8dp 圆头交叉线、按下底 `0x802A2F3A`、`contentDescription="关闭设置"`；点击直接 `dismiss()`（确认视图点 × **不执行清空**）。
  - 清空确认文案右侧留 28dp 避让，窄屏不与右上角 × 重叠；保留原遮罩点击与返回键关闭、点卡片空白不关闭。
  - 同步更新 `UI_DESIGN.md` 2.9 / 5.1、`DEVICE_TEST_CHECKLIST.md` 8.3。
- **Android 真机验证**（华为 1080×2160 / density 480 / Android 9）：
  - 打开设置弹框 → 右上角圆形 × 清晰可见、与标题和色板无遮挡（`screenshots/group8/01`、`01_crop_close_x`）；
  - 点“×” → 弹框立即关闭、工具栏恢复可交互（`02`）；
  - 进入清空确认视图 → “×”仍常驻、文案不重叠（`03`）；点“×” → 仅关闭弹框、未执行清空（`04`）；
  - `logcat` 无 `FATAL EXCEPTION`。
- **自动化验证**：`assembleDebug --offline` 成功；`desktopTest --rerun-tasks --offline` 142 项全通过；`AIRBOARD_RUN_REGRESSION=1` 全量 142 项全通过、回归 `✓ 全部通过：8 项` 与 `✓ 全部通过：14 项`。

## 11. 组 9 后续修订（2026-12-20，Android 编辑态主按钮图标与配色）

- **反馈**：编辑模式下主悬浮按钮（展开态）眼睛图标 + 实心 `accent` 底过于突兀；改用已有资源 `composeApp/src/main/res/drawable/ic_overlay_main.xml`（24×24、1.8 描边、圆头圆角三横线），配色改为与普通可点击按钮一致。
- **改动**（仅 Android `OverlayToolbarView.kt` + 注释 + 文档，PC 未动）：
  - `render()`：展开态（`isDrawing`）主按钮图标 `ic_overlay_eye` → `ic_overlay_main`，底色实心 `accent` → `COLOR_BUTTON`（`#1F232C`），图标色 `onAccent` → `COLOR_TEXT`（`#F5F7FA`）；折叠态保持铅笔 + `#1F232C` 底 + `accent` 图标；移除不再使用的 `COLOR_ON_ACCENT` 常量；点击行为与 tooltip 文案（编辑/观看）不变。
  - 同步 `UI_DESIGN.md` 1.5.5 / 2.6 / 2.7 差异表 / 组件清单、`DEVICE_TEST_CHECKLIST.md` 8.3 与第 10 节；当时 2.7 差异表标注 PC 仍为 `EYE` + 实心 `accent`（待用户确认，已于组 10 同步，见第 12 节）。
- **Android 真机验证**（华为 1080×2160 / density 480 / Android 9）：折叠态橙色铅笔（`screenshots/group9/01`）；点主按钮展开后为白色三横线 + 普通深灰按钮底，与其余按钮一致、无突兀橙色块（`02`、`02_crop`）；再次点主按钮折叠回铅笔（`03`）；`logcat` 无 `FATAL EXCEPTION`。

## 12. 组 10 后续修订（2026-12-20，PC 端同步编辑态主按钮图标与配色）

- **反馈**：PC 端也同步组 9 的编辑态主按钮修改——展开态主按钮换成与 `ic_overlay_main.xml` 同源的三横线图标，去掉实心 `accent` 底，改为与普通可点击按钮同色。
- **改动**（`DesktopOverlayIcons.kt` / `DesktopOverlayToolbarView.kt` / `DesktopOverlayUiTest.kt` + 文档）：
  - `DesktopOverlayIcons` 新增 `MAIN` 枚举与 `paintMain()`：以 `Rectangle2D.Double(2,5.5/10.5/15.5,20,2)` + 1.5 描边复刻 `composeApp/src/main/res/drawable/ic_overlay_main.xml` 的三条横线路径；`EYE` 保留为历史枚举不再使用。
  - `DesktopOverlayToolbarView.paintButton()` 移除 `filledAccent` 与 `ON_ACCENT`：展开态主按钮底色 `#1F232C`、图标 `TEXT` `#F5F7FA`（与其余普通按钮同色）；折叠态保持 `#1F232C` 底 + `ACCENT` 铅笔；`iconOf(TOGGLE_PANEL, expanded)` 由 `EYE` 改为 `MAIN`。悬停/按下、拖动、tooltip 文案与点击行为均不变。
  - 新增单测 `expandedMainButtonUsesNormalButtonColorAndThreeLineIcon`（渲染到 `BufferedImage` 断言主按钮底色与普通按钮一致、三横线为 `text` 白色且有深色间隙、折叠态保留 `accent` 铅笔）；同步 `UI_DESIGN.md` 1.5.5 / 2.6 / 2.7 差异表与组件清单、`DEVICE_TEST_CHECKLIST.md` 第 11 节。
- **Windows 真机验证**（2560×1600 / 150% DPI）：开启共享与置顶批注层后，折叠态为普通深灰底 + 橙色铅笔（`screenshots/group10/01`）；点主按钮展开后主按钮为白色三横线 + 普通深灰底，无突兀实心橙色块，其余 6 键、画笔高亮与清空入口不变（`02_expanded_main_icon.png`、`02_full_screen_expanded.png`）；再次点击折叠回铅笔（`03`）；强停应用，未执行 git / 打包。
- **自动化验证**：`desktopTest --rerun-tasks --offline` **143 项全通过**（新增 1 项）；`AIRBOARD_RUN_REGRESSION=1` 全量 143 项全通过、回归 `✓ 全部通过：8 项` 与 `✓ 全部通过：14 项`；`:composeApp:assembleDebug --offline` 成功。

## 13. 组 11：PC 端 hover 二级子框（颜色 / 线宽选择）

- **范围**：仅 `desktopMain` + `desktopTest` + PC 文档；不改 Android / 浏览器 / 协议 / commonMain 逻辑与构建配置，不引入新依赖。
- **文件清单**：
  - 新增 `desktopMain/host/DesktopOverlayHoverUi.kt`（约 135 行）：`DesktopOverlayHoverState`、hover 触发/隐藏判定、子框尺寸/动态选侧/夹取纯函数、颜色/线宽持久化解析。
  - 新增 `desktopMain/overlay/DesktopOverlayHoverSubPanel.kt`（约 260 行）：AWT 自绘子框视图（6 色圆块 + 选中外环、2/4/8 线宽档位 + 圆点示意与数字、橡皮仅线宽行、点击回调、整体 90% alpha、按 scale 缩放）。
  - 新增 `desktopMain/overlay/DesktopOverlaySettingsStore.kt`（约 35 行）：`java.util.prefs` 同节点 `com/hpu/airboard/desktop-overlay`，键 `stroke_color` / `stroke_line_width`。
  - 修改 `desktopMain/overlay/DesktopOverlayToolbarView.kt`（+约 25 行）：`DesktopOverlayToolbarListener.onHoverToolChanged`、`setHoveredIndex` 统一上报 4 工具 hover、开放 `buttonRectFor` 与 `scaleFactor`。
  - 修改 `desktopMain/overlay/DesktopFloatingOverlay.kt`（+约 195 行）：子框 `JWindow` 生命周期、280ms 开/关定时器、动态选侧定位、非工具按钮/拖动/折叠/隐藏时关闭、颜色/线宽状态与 `submitLocalDrawStart` / `applyState` 联动。
  - 新增 `desktopTest/host/DesktopOverlayHoverUiTest.kt`（6 项）、`desktopTest/host/DesktopOverlayHoverSubPanelTest.kt`（2 项）。
  - 文档：`UI_DESIGN.md` 2.7、`DEVICE_TEST_CHECKLIST.md` 第 11 节。
- **关键决策**：
  - **hover 检测 = 方案 A（事件）**：工具栏 `mouseMoved/mouseExited` 经 `setHoveredIndex` 上报 4 工具 hover，子框 `mouseEntered/mouseExited` 取消/重启关闭定时器；比 `MouseInfo` 轮询更实时、无全局定时器开销。
  - **时序**：工具按钮进入 280ms 后打开；离开按钮/子框启动 280ms 关闭；进入子框取消关闭；点击色块/线宽保持打开；拖动、折叠、撤销/清空/主按钮点击、隐藏/关闭立即关闭。
  - **窗口方案**：与工具栏一致的独立不可聚焦 `alwaysOnTop` 透明 `JWindow`，与工具栏并排不重叠（间距 `6 × scale`），按工具栏中心与屏幕中心比较选侧（左半→右、右半→左），垂直对齐触发按钮并夹取在共享屏内（支持负原点副屏）。
  - **持久化**：`java.util.prefs` 复用 `com/hpu/airboard/desktop-overlay` 节点，键 `stroke_color`（`#RRGGBB`）、`stroke_line_width`（2/4/8）；非法颜色回退 `STROKE_COLOR_UI_DEFAULT` `#FF3B30`（与 Android `FloatingOverlaySettings.parseStored` 一致，而非协议 accent `#FF6B35`），非法线宽回退 4。
- **自动化验证**：`desktopTest --rerun-tasks --offline` **151 项全通过**（143 + 8 新增）；`AIRBOARD_RUN_REGRESSION=1` 基础 8 项 + `--edges` 14 项通过；`:composeApp:assembleDebug --offline` 成功。
- **Windows 真机验证**（2560×1600 / 150% DPI）：
  - 展开工具栏 → 悬停画笔 280ms 弹出子框（6 色 + 3 档，选中蓝 + 4），工具按钮 tooltip 不再与子框重叠（`screenshots/group11/01`）；
  - 点绿 → 点蓝 → 点线宽 8，每次点击后子框均保持打开且选中环/高亮即时更新（`02`、`03`）；鼠标离开按钮与子框 280ms 后子框关闭；
  - 画一笔为蓝色粗线，首页“标注预览 1 笔”，WS 观察者收到 `draw_relay start {"color":"#007AFF","lineWidth":8,"clientId":"desktop-overlay","strokeId":"desktop-overlay-4"}`（`05`、`18`）；
  - 悬停矩形后从按钮跨越空白区滑入子框，子框不消失（`06`、`07`）；悬停橡皮仅显示线宽行、宽度自适应收窄（`08`）；悬停撤销 / 清空 / 主按钮不弹出子框（`09_*`）；
  - 拖动工具栏到左半 → 子框弹在右侧（`10`、`11`）；拖到右半 → 弹在左侧（`01`、`03`）；靠顶时子框夹取在屏内不出屏（`12`、`13`）；拖动工具栏时子框隐藏；
  - 关闭再开启置顶批注层 → 蓝色与线宽 8 保持选中（`15`–`17`），`java.util.prefs` 键 `stroke_color` / `stroke_line_width` 已落盘；折叠态子框隐藏；控制台无异常（仅 SLF4J 无 provider 警告）。
  - 实测中发现并修复两处细节：① 指针从按钮进入子框时 `hoverTool=null` 导致颜色行误隐藏 → 增加 `subPanelTool` 作为子框工具来源；② 450ms 工具按钮 tooltip 与子框重叠 → 子框显示期间抑制工具按钮 tooltip。
- **与 UI_DESIGN.md 偏差**：无（仅按本批要求更新 2.7 节与验收清单；另按实测增加 tooltip 抑制细节，见 2.7 tooltip 说明）。
- **待确认项**：是否项目收尾；未执行 git / 打包，测试后已强停应用。

## 14. 组 12：PC hover 子框转移保持 / 多次选择 / 子框消失后作画

- **范围**：仅 `desktopMain` + `desktopTest` + PC 文档；不改 Android / 浏览器 / 协议 / commonMain 与构建配置，不引入新依赖。
- **问题根因**：
  1. 子框显示期间画布仍可开始新笔画，缺少“子框消失后才作画”的门槛；
  2. 保活只依赖 280ms 关闭定时器 + 子框 `mouseEntered`，指针慢速穿越按钮↔子框空白区时子框可能提前关闭；
  3. `applyState()` 对已显示窗口重复 `isVisible = true`，选择线宽等触发状态刷新时会把全屏置顶层抬到子框之上：子框看似仍显示，但点击被画布截获并直接落笔，也无法在子框上连续选择多项。
- **文件清单**：
  - `desktopMain/host/DesktopOverlayHoverUi.kt`：新增 `desktopOverlayHoverTriggerButtonBounds`、`desktopOverlayHoverTransferZoneContains`（触发按钮与子框并集矩形通道判定）。
  - `desktopMain/overlay/DesktopOverlayView.kt`：新增 `DesktopOverlayInputListener`；`mouseMoved/mouseEntered` 上报屏幕坐标；`mousePressed` 开始新笔画前调用 `onBeforeStrokeStart()` 同步收起子框。
  - `desktopMain/overlay/DesktopFloatingOverlay.kt`：记录触发按钮屏幕矩形；画布指针移出转移通道立即 `hideSubPanel()`、通道内取消关闭定时器；关闭定时器到期用 `MouseInfo` 复核是否仍在通道/子框；`applyState()` 仅在可见性真正变化时设置窗口可见性，子框可见时保持最前；开始新笔画前强制隐藏子框。
  - `desktopTest/host/DesktopOverlayHoverUiTest.kt`：新增 3 项（左右侧触发按钮↔子框通道判定含负坐标副屏、画布外判定、连续多次选择保持子框打开并应用最新配置）。
  - 文档：`UI_DESIGN.md` 2.7 / 差异表 / 组件清单、`DEVICE_TEST_CHECKLIST.md` 第 11 节；新增 `screenshots/group12/00–08`。
- **自动化验证**：`desktopTest --rerun-tasks --offline` **154 项全通过**（151 + 3 新增）；`AIRBOARD_RUN_REGRESSION=1` 基础 8 项 + `--edges` 14 项通过；`:composeApp:assembleDebug --offline` 成功。
- **Windows 真机验证**（2560×1600 / 150% DPI，修复后重启应用）：
  - 画笔子框连续点击线宽 8 → 绿 → 线宽 2 → 蓝 → 线宽 8：子框持续打开、各项选中态正确、无任何点击穿透或误落笔（`group12/00`、`01`）；
  - 矩形子框选绿 + 线宽 4 保持打开（`02`）；
  - 离开子框到画布时子框立即收起（`03`），再拖动绘制出生效的蓝色粗线（`04`）；
  - 矩形子框选绿 + 4 后立刻移入画布按下拖动：子框先收起，随后绘制绿色 4 号细线（`08`）；
  - 橡皮子框只显示线宽行且可连续选择（`05`）；
  - 工具栏拖到屏幕左半后子框弹在右侧，慢速停顿穿越空白通道不消失，连续选择黄 + 线宽 4 保持打开（`06`、`07`）；撤销 / 清空 / 主按钮悬停不弹出子框；控制台无异常，验证后强停应用，未执行 git / 打包。
- **与 UI_DESIGN.md 偏差**：无（仅按本轮反馈更新 2.7、差异表与检查清单）。
- **待确认项**：是否项目收尾。

## 15. 浏览器端全屏批次（组 1–4：全屏 / 横竖屏锁定 / 全屏悬浮工具栏 / 设置弹框 / 非编辑手势）

- 日期：2026-12-21
- 范围：浏览器接收端 `web/www/index.html` 新增全屏模式、横竖屏自动锁定、全屏悬浮工具栏、设置弹框与本地持久化、非编辑模式手势与坐标反变换；同步更新 `UI_DESIGN.md` 3.1–3.10 / 1.1 / 1.5.5 / 4 / 4.1 / 5 / 5.1 与 `DEVICE_TEST_CHECKLIST.md` 第 3.1 节 / 第 13 节
- 性质：组 1–3 仅改 `web/www/index.html`（未改 Android / PC / 协议 / 构建脚本，未引入外部依赖）；**组 4 只改文档与验收截图（另新增 `docs/screenshots/group16/`），未改代码**；未执行 git / 打包命令
- 结论：**通过（1 项非阻塞差异待确认，见第 4 节 TODO）**。154 项单测全绿、14 项协议回归通过、`assembleDebug` 成功；需求逐项落地并有 Chrome CDP 实测证据；停下等待最终视觉确认

### 15.1 验收基线

| 项目 | 结果 |
| --- | --- |
| `:composeApp:desktopTest --rerun-tasks --offline` | **BUILD SUCCESSFUL，154 项全通过，0 失败 / 0 跳过**（本批不改 Kotlin 与测试，数量保持 154） |
| `AIRBOARD_RUN_REGRESSION=1` 同轮重跑 | `KtorAirBoardServerIntegrationTest` 输出 `✓ 全部通过：8 项`（基础）与 `✓ 全部通过：14 项`（`--edges` 增量），总 154 项全通过 |
| `:composeApp:assembleDebug --offline` | **BUILD SUCCESSFUL** |
| 内联脚本语法检查 | 每个子批改前/改后提取 `web/www/index.html` 全部 `<script>` 执行 `node --check` 均通过；页面无外部依赖 |
| 浏览器实测 | Chrome 159 有界面 + CDP（`--disable-blink-features=UserActivationV2` + 焦点模拟使 `requestFullscreen()` 真实生效；mock WS/fetch/SVG 画面；`Input.dispatchTouchEvent` 模拟双指/单指/双击；`Page.captureScreenshot` 截图）；**全流程 0 条 `console.error` / 未捕获异常** |
| 文档自检 | `UI_DESIGN.md` 3.1–3.10 / 1.1 / 1.5.5 / 4 / 4.1 / 5 / 5.1 与 `index.html` 实现逐条对照；`DEVICE_TEST_CHECKLIST.md` 第 13 节与实现一致（发现 1 处细微差异，见 15.6） |

### 15.2 文件清单

**代码（组 1–3，已完成并验证）**：

| 组 | 文件 | 变更概要 |
| --- | --- | --- |
| 组 1 | `web/www/index.html` | +254 / −0 行（2633 → 2887 行）：顶栏右侧 44×44 全屏图标按钮；`document.documentElement.requestFullscreen()` + `fullscreenchange`（含 webkit/ms 前缀）切换 `.app.is-fullscreen`；全屏隐藏顶栏/底栏、舞台去边距/圆角并铺满；按 `frameAspect` 尝试 `screen.orientation.lock`，失败静默降级；右侧占位悬浮条（横竖屏转换/退出全屏） |
| 组 2 | `web/www/index.html` | +860 / −34 行（2888 → 3714 行，相对组 1）：替换占位条为竖排折叠/展开全屏悬浮工具栏（主按钮铅笔/眼睛、4 工具单选、撤销、设置、横竖屏转换、分隔线、退出全屏、拖动 8px 阈值 + 200ms 吸附左右、`airboard.overlay.position` 持久化、`@media (max-height:480px)` 紧凑）；设置弹框 `#settingsOverlay`（6 色 / 2·4·8 / 30–100% 步进 5 滑块 / 清空卡片内确认 / × 关闭 / 遮罩/Esc / 焦点陷阱 + inert）与 `airboard.overlay.settings` 持久化；颜色/线宽接入本地笔画与 `draw_start`；`fsPanelExpanded` 单真源同步编辑/非编辑 |
| 组 3 | `web/www/index.html` | +270 / −9 行（3714 → 3975 行，相对组 2）：`.stage-content` 包裹 `img + canvas` + CSS `translate(tx,ty) scale(s)`；手势路径（仅全屏折叠态：双指中点缩放 1–3x、单指平移、双击 ≤300ms/≤24px 还原 200ms 过渡、捏合抬指续接平移）；平移夹取 `tx∈[W(1−s),0]`；`pointFromEvent` 反变换（scale=1 与原逻辑等价）；进入/退出全屏复位、折叠/展开保留视角；`.board.gesture` 光标 |

**文档与截图（组 4 本组）**：

| 文件 | 变更 |
| --- | --- |
| `docs/UI_DESIGN.md` | 3.1 顶栏补全屏按钮、舞台补 `.stage-content`、补全屏态说明；3.3 补全屏隐藏顶栏；3.4 补全屏由悬浮工具栏接管；3.5 补手势模式光标与模式分流/坐标反变换；**新增 3.6 全屏模式、3.7 横竖屏自动锁定、3.8 全屏悬浮工具栏、3.9 设置弹框（对齐 2.9）、3.10 非编辑模式手势**；1.1 `overlay` 用途补浏览器设置弹框；1.5.5 补浏览器悬浮工具栏图标备注（展开态眼睛）；4 补全屏态布局补充；4.1 焦点顺序/焦点陷阱/Escape 补全屏与设置弹框；5 组件清单新增 `FullscreenButton`、`FullscreenToolbar`、`BrowserSettingsDialog` 并补 `ModalOverlay`/`Stage`；5.1 补全屏/横竖屏/工具栏按钮文案与关闭按钮 aria-label |
| `docs/DEVICE_TEST_CHECKLIST.md` | 3.1 补每组按第 13 节检查与降级说明；**新增第 13 节**（13.1 全屏进入/退出、13.2 横竖屏锁定、13.3 全屏悬浮工具栏、13.4 设置弹框与持久化、13.5 非编辑手势与坐标反变换、13.6 无回归与自动化），共 42 条可勾选项 |
| `docs/UI_ACCEPTANCE_PHASE5.md` | 新增本节（第 15 节）：验收基线、文件清单、需求对照表、最终验收截图、文档一致性、残留 TODO、目视确认项、收尾建议 |
| `docs/screenshots/group16/cross_platform_compare.png` | 新增跨端对比合成图（1320×920）：Android 折叠/展开 ↔ PC 折叠/展开 ↔ 浏览器全屏折叠/展开（纯 HTML 拼版 + 无头 Chrome 截图生成，源文件 `cross_platform_compare.html` 供复现） |
| `docs/screenshots/group16/overview.html` | 新增浏览器端全屏批次总览页（跨端对比 + 四端截图 + 浏览器全屏流程 14 步卡片，引用 group13/14/15 复用截图） |
| `docs/screenshots/group13` / `group14` / `group15` | 组 1 / 组 2 / 组 3 实测截图（本组复用，未重拍；截图目录按 `.gitignore` 不入库） |

### 15.3 需求对照表（浏览器端全屏批次组 1–4）

| 需求 | 状态 | 实现 / 证据 |
| --- | --- | --- |
| 顶栏“全屏”按钮 + 进入全屏 + 请求被拒提示 | ✅ | `#fullscreenBtn` 44×44 四角内联 SVG，不支持 Fullscreen API 时隐藏；`requestFullscreen()` 目标 `documentElement`（弹层留在全屏顶层内）；拒绝/异常 Toast“无法进入全屏”；`group13/01,02`、`group15/01` |
| 全屏态隐藏顶栏/底部横条、舞台铺满 | ✅ | `.app.is-fullscreen` 隐藏 `.topbar`/`.toolbar`、`.stage-area` 去内边距、`.stage` 去描边/圆角，按 `frameAspect` contain 铺满；桌面 1280×800 → 舞台 1280×720；移动端 390×844 同样验证（`group13/02,06`） |
| 退出全屏（Esc / 系统返回 / 展开态退出按钮） | ✅ | 浏览器原生 Esc/返回；展开态 `#fsExitBtn`（分隔线下方）；`fullscreenchange` 恢复顶栏/底栏并隐藏工具栏；`group14/10`、`group15/06`；`group13/03` |
| 横竖屏自动锁定（按画面宽高比、每次重判、失败降级、切换按钮） | ✅ | 进入全屏按 `frameAspect` 调 `screen.orientation.lock`；缺失/拒绝静默降级并禁用 `#fsRotateBtn`（title 说明）；每次进入重置降级标记重判；stub 实测 `lock:landscape → portrait → landscape` + 退出 `unlock`（`group13/04`）；桌面端按钮自动禁用；退出全屏 `unlock` |
| 全屏悬浮工具栏形态（竖排 9 键 / 折叠展开 / 主按钮整合 / 工具单选 / 撤销禁用 / 设置 / 横竖屏 / 退出全屏） | ✅ | `#fsToolbar` 仅全屏显示；折叠仅主按钮（铅笔 `accent` + `surfaceRaised`），展开眼睛 + 全部按钮；`fsPanelExpanded` 单真源同步编辑/非编辑；工具单选、撤销无笔画禁用、不可绘制禁用；`group14/01,02` |
| 面板样式与透明度 | ✅ | `rgba(14,16,20,0.90)`、1px border、圆角 14、按钮 52×44、间距 4、内边距 8；整体 `opacity = panelAlpha/100` 默认 0.90；矮视口 `max-height:480px` 压缩按钮 36 高、间距 2、内边距 6（844×390 展开 9 键高 358px 不出屏，`group14/11`） |
| 拖动 + 吸附左右边缘 + 位置持久化 | ✅ | Pointer Events 拖动 8px 阈值、捕获阶段吞掉拖动后的 click；松手按面板中心吸附最近左右边缘（200ms 过渡）；`localStorage airboard.overlay.position`（`edge`/`yRatio`，非法回退 right/0.5）；折叠/展开保持同侧；CDP 实测左缘 `left=12` 并持久化（`group14/07`），刷新恢复（`group14/09`） |
| 设置弹框（颜色 6 色 / 大小 2·4·8 / 透明度 30–100% 滑块 / 清空图层） | ✅ | `#settingsOverlay` 居中卡片 `min(360px,100vw−40px)` + `overlay` 遮罩 + 右上角 30×30 圆形 ×；色块 34px 选中 accent 外环；档位 44px；滑块 step 5 实时改变工具栏 opacity；`group14/04` |
| 清空二次确认（卡片内视图切换） | ✅ | 设置视图 ↔ 确认视图（“清空所有标注？此操作不可撤销”）；取消返回并保留选择；确认清空关闭弹框并发送 `clear_all`，`clear_ack` 后画布为空（像素 0）；`group14/05,08` |
| 关闭方式与焦点 | ✅ | 遮罩点击、×、Esc 关闭；点卡片内不关闭；背景 inert + 焦点陷阱，关闭回焦“设置”按钮；全屏 + 弹框按 Esc 时浏览器原生同时退出全屏（已实测并在 3.9/4.1 记录）；`group14` CDP 验证 `overlayClickClose`/`escClose` |
| 设置持久化与校验 | ✅ | `localStorage airboard.overlay.settings`（`{color,lineWidth,panelAlpha}`）；刷新重配对后设置 Ui 与工具栏 opacity 恢复、新笔画仍 `#007AFF/8`；非法存储 `#123456`/`5`/`5` → 红 `#FF3B30`/4/夹取 30%（opacity 0.3）；非法位置回退 right（`group14/09`） |
| 非编辑手势（双指缩放 1x–3x、单指平移、双击还原） | ✅ | 仅 `fullscreenActive && !fsPanelExpanded`；捏合 80→160 得 `matrix(2,0,0,2,-640,-360)`；偏心中点（cx−200）2x 得 `e=-440,f=-360`；向外夹 3x、向内夹回 1x 归零；单指拖 (−100,−60) 得 `translate(-740,-420)`；双击还原 `transform:none`（200ms 过渡）；手势全程无 draw 消息；`group15/01,02,03,05` |
| 平移夹取与视觉变换 | ✅ | `.stage-content` 包裹 `img+canvas` 同步变换，舞台 `overflow:hidden` 裁剪；`tx∈[W(1−s),0]`、`ty∈[H(1−s),0]` 始终铺满不留黑边；1x 时 `none`；`group15/02,03` |
| 坐标反变换（缩放/平移后画标注） | ✅ | `pointFromEvent` 按 `(client−origin−t)/s` 反变换再归一化并 `clamp01`；2x+平移后画线：`draw_start.point=(0.484375,0.493056)`、终点 `(0.5859375,0.576389)` 与逆算期望完全一致；canvas 对应像素区检出红色（红像素 58/采样区）且截图线条位于手指下方（`group15/04`）；s=1 与原逻辑等价 |
| 模式隔离（编辑态手势禁用 / 非全屏手势不生效 / 切换中断） | ✅ | 展开态双指捏合 transform 不变且发送 `draw_start/draw_move/draw_end`（走绘制）；非全屏双指捏合 transform 保持 `none` 且仍按原行为绘制；折叠⇄展开调用 `cancelViewGesture()` 保留视角；`group15` 结果 |
| 进入/退出全屏视角复位 | ✅ | 进入/退出全屏均 `resetViewTransform(false)`；2x 时展开→退出全屏后 `transform:none`、顶栏/底栏恢复；重新进入全屏 1x（`group15/06,07`）；离开全屏重进复位；标注不持久化视角 |
| 弹出配对遮罩时视角复位 | ⚠️ | 当前实现仅 `cancelViewGesture()` 中断手势并关闭设置/清空弹框，**未单独调用 `resetViewTransform`**（退出或重新进入全屏时归零）；与本批组 4 任务书 3.10 文案的细微差异，见 15.6 残留 TODO |
| 无回归 | ✅ | 154 项单测、8+14 项协议回归、`assembleDebug` 全通过；`node --check` 通过；页面 0 console error |

### 15.4 最终验收截图（浏览器端全流程 + 四端）

总览页：`docs/screenshots/group16/overview.html`（浏览器直接打开）。
跨端合成图：`docs/screenshots/group16/cross_platform_compare.png`。

| 流程步骤 | 截图（`docs/screenshots/`） | 验证要点 |
| --- | --- | --- |
| 非全屏初始 | `group13/01_normal.png`、`group15/00_nonfullscreen.png` | 顶栏右侧全屏按钮；底部横条；舞台 1109×624（带 1px 描边）；手势不生效 |
| 进入全屏（折叠） | `group13/02_fullscreen.png`、`group14/01_collapsed.png` | 顶栏/底栏隐藏、舞台 1280×720 铺满；仅铅笔主按钮；`lock` 序列验证见 `group13/04` |
| 全屏展开（编辑） | `group14/02_expanded.png` | 主按钮变眼睛、画笔高亮；工具单选；撤销禁用；9 键竖排 |
| 设置弹框 / 清空确认 | `group14/04_settings.png`、`group14/05_settings_confirm.png` | 6 色 / 2·4·8 / 滑块 / 清空图层；卡片内切换确认视图 |
| 选色后笔画 | `group14/06_blue_stroke.png` | 蓝 `#007AFF` + 线宽 8 新笔画生效；`group14/03` 为默认红 `#FF3B30` |
| 手势 2x 缩放 | `group15/02_2x_pinch.png` | `scale(2)` 以双指中点居中（`e=-640,f=-360`），无 draw 消息 |
| 平移 | `group15/03_panned.png` | `translate(-740,-420)`，画面仍铺满舞台 |
| 坐标反变换画标注 | `group15/04_zoomed_annotate.png` | 2x+平移后画线；协议点与逆算一致、canvas 红色像素与视觉位置一致 |
| 双击还原 | `group15/05_reset_1x.png` | `transform:none`，1x 居中；标注按原归一化位置显示 |
| 退出全屏 | `group15/06_after_exit.png`、`group14/10_after_exit.png` | 顶栏/底部横条恢复、全屏工具栏隐藏、视角 1x |
| 重进全屏 / 非全屏捏合 | `group15/07_reenter_1x.png`、`group15/08_nonfullscreen_pinch.png` | 重进从 1x 开始；非全屏捏合不缩放（按原行为画） |
| 移动端与横屏矮视口 | `group13/05_mobile_normal.png`、`group13/06_mobile_fullscreen.png`、`group14/11_landscape_compact.png` | 移动端 390×844 全屏铺满；844×390 展开 9 键全部在视口内（358px 高） |
| 跨端对比 | `group16/cross_platform_compare.png` | Android（真机）↔ PC（Windows @1.5x）↔ 浏览器全屏：折叠铅笔 / 展开（三横线 vs 眼睛）并排对照 |

### 15.5 与 `UI_DESIGN.md` 的最终一致性确认（文档自检）

| 规范章节 | 对照实现（`web/www/index.html`） | 结论 |
| --- | --- | --- |
| `3.1` 整体结构 | 顶栏右侧 `#fullscreenBtn` 44×44；`.stage-content` 包裹 `#frameImage`/`#board`；全屏隐藏顶栏/底栏（`.app.is-fullscreen .topbar/.toolbar display:none`） | 一致 |
| `3.2` 配对遮罩 | `showPairingOverlay` 中断手势/关闭设置弹框与清空确认（未单独重置视角，见 15.6）；配对遮罩引用 `overlay` 与 blur 8px | 一致（含已记录差异） |
| `3.3` 顶栏连接状态 | `onFullscreenChange` 切换顶栏显示；状态机与 `STATUS_META`/`setUiStatus` 未改；全屏下 `stageNotice` 仍显示重连/等待画面 | 一致 |
| `3.4` 工具栏 | 底部横条非全屏行为未改；全屏态 `.toolbar{display:none}` 由 `#fsToolbar` 接管，工具/撤销/快捷键共享状态 | 一致 |
| `3.5` 画布与指针反馈 | `onPointerDown/Move` 先判 `gestureModeActive()` 走手势，否则绘制；`pointFromEvent` 反变换；`.board.gesture` 光标；Toast/重连逻辑未改 | 一致 |
| `3.6` 全屏模式 | `fullscreenSupported`/`requestFullscreenMode`/`exitFullscreenMode`/`onFullscreenChange`/`initFullscreen`；`.app.is-fullscreen` 布局；拒绝 Toast“无法进入全屏”；退出按钮在 `#fsPanel` 底部 | 一致 |
| `3.7` 横竖屏自动锁定 | `orientationFromFrame`/`tryLockOrientationForFrame`/`lockOrientation`/`unlockOrientation`/`toggleFullscreenOrientation`/`updateFullscreenControls`；`fsOrientationUnavailable` 降级与 title | 一致 |
| `3.8` 全屏悬浮工具栏 | `#fsToolbar` DOM 顺序与 CSS 令牌（52×44、圆角 14、rgba(14,16,20,.90)、内边距 8、间距 4）；`@media (max-height:480px)` 压缩；`bindFsToolbarDrag` 8px/吸附/200ms；`loadOverlayPosition/saveOverlayPosition/layoutFsToolbar`；`applyPanelAlpha` | 一致 |
| `3.9` 设置弹框 | `#settingsOverlay`/`#settingsPanel` CSS（宽 min(360px,100vw−40px)、最大高、内边距 20、圆角 radiusLg、× 30×30）、`openSettingsDialog/closeSettingsDialog/openSettingsConfirmView/cancelSettingsConfirmView/confirmSettingsClear`、`onSettingsAlphaInput`、`loadOverlaySettings/saveOverlaySettings` 校验；`onGlobalKeydown` Esc 顺序与焦点陷阱 | 一致 |
| `3.10` 非编辑模式手势 | `gestureModeActive`、`clampViewTransform`（tx/ty 区间）、`applyViewTransform`、`resetViewTransform`、`startViewPinch`、`onGesturePointerDown/Move/End`（300ms/24px 双击、4px 清除候选、中点缩放）；`pointFromEvent` 反变换；`layoutStage` 后重新夹取 | 一致（配对遮罩处已记录差异） |
| `1.1` / `1.5.5` | `overlay` 用途补浏览器设置弹框；浏览器悬浮工具栏图标说明（展开态眼睛与 Android/PC 三横线各自独立） | 已同步 |
| `4` / `4.1` | 断点表下补全屏态布局说明；焦点顺序、焦点陷阱、Escape 行补全屏/设置弹框/退出全屏原生行为 | 已同步 |
| `5` / `5.1` | 新增 `FullscreenButton`、`FullscreenToolbar`、`BrowserSettingsDialog` 行；`ModalOverlay` 用途补设置弹框、`Stage` 补手势；5.1 补“全屏 / 无法进入全屏 / 切换横竖屏 / 主按钮 aria / 工具栏 title / 关闭按钮 aria-label” | 已同步 |
| `DEVICE_TEST_CHECKLIST.md` 第 3.1 节、第 13 节 | 13.1–13.6 共 42 条与实现逐项对应；每子批 `node --check`、154 项单测、8+14 回归、`assembleDebug` 写入 13.6 | 已同步 |

**文档自检发现**：

1. 配对遮罩弹出时视角未重置（与组 4 任务书 3.10 的“弹出配对遮罩 → 视角重置 1x 居中”不完全一致）：本组按“不改代码”约束未修改 `index.html`，`UI_DESIGN.md` 3.10 与验收清单按当前实现如实记录（仅中断手势；退出/重进全屏归零），并在下方残留 TODO 列出 1 行修复建议。
2. 浏览器全屏悬浮工具栏展开态主按钮为**眼睛**（组 2 用户确认造型），与 Android/PC 组 9–10 的三横线不同：已在 1.5.5 与 3.8 明确说明两端独立，不构成矛盾。
3. `UI_DESIGN.md` 3.4 既有“工具栏”“快捷键”与新增全屏态说明通过“全屏态替换/共享逻辑”衔接，未发现旧描述冲突；3.1 结构图顶栏补充 `⛶`，与 3.6 新按钮一致。

### 15.6 残留 TODO

| 项 | 说明 | 建议时机 |
| --- | --- | --- |
| 配对遮罩弹出时重置视角 | 任务书 3.10 要求“弹出配对遮罩 → 视角重置 1x 居中”；当前 `showPairingOverlay` 仅 `cancelViewGesture()`（中断手势）并关闭弹框，未调用 `resetViewTransform(false)`；退出/重新进入全屏与刷新均已归零 | 如需严格对齐：在 `showPairingOverlay` 增 1 行 `resetViewTransform(false);` 并回归 `group15` 用例；本批未改代码，待确认 |
| Esc 在全屏 + 设置弹框打开时同时退出全屏 | 浏览器原生行为，`preventDefault()` 无法阻止；已在 3.9 / 4.1 / 第 13 节记录；如需避免，只能不在全屏内提供 Esc 关闭或改交互（不推荐） | 保持现状（已文档化） |
| 桌面端无触屏时无法双指捏合 | 单指拖动平移与双击还原可用鼠标完成；双指缩放需触屏/多点触控设备；触控板捏合默认是浏览器页面缩放，不产生双指 Pointer Events | 设计限制，文档已说明（3.10） |
| 横竖屏锁定平台差异 | `screen.orientation.lock` 仅部分浏览器全屏支持（Android Chrome 等）；iOS Safari 无 API、桌面 Chrome 拒绝，均静默降级（按钮禁用） | 已按降级验收；发布移动端时真机复测 |
| 折叠态无显式“退出全屏”按钮 | 退出按钮位于展开面板最底部（组 2 确认布局）；折叠态用 Esc / 系统返回退出全屏 | 设计如此 |
| 方案 A 已知副作用（既有） | Android / PC 悬浮工具栏会被采入 `/frame.jpg`（`FLAG_SECURE` 会使整屏变黑）；浏览器端全屏工具栏为浏览器自身 UI，不会被采入 | 既有记录，不阻塞 |

### 15.7 需用户目视确认的关键项（最多 5 条）

1. **跨端对比图** `docs/screenshots/group16/cross_platform_compare.png`：Android / PC / 浏览器全屏悬浮工具栏折叠与展开并排（折叠铅笔；展开 Android/PC 三横线、浏览器眼睛；浏览器末尾多分隔线 + 退出全屏）。
2. **浏览器全屏折叠/展开** `group14/01_collapsed.png`、`group14/02_expanded.png`：面板底色/圆角/按钮尺寸/图标/选中态是否满意；是否接受展开态主按钮为眼睛（与 Android/PC 不同）。
3. **设置弹框与清空确认** `group14/04_settings.png`、`group14/05_settings_confirm.png`：6 色一行、2/4/8 档位、透明度滑块、右上角 ×、卡片内确认视图是否与 Android 2.9 观感一致。
4. **缩放后画标注** `group15/02_2x_pinch.png` → `group15/04_zoomed_annotate.png`：2x 捏合 + 平移后画出的红线是否落在手指下方、标注是否随画面缩放/还原。
5. **横屏矮视口与移动端全屏** `group14/11_landscape_compact.png`、`group13/06_mobile_fullscreen.png`：844×390 展开 9 键是否全部可见、移动端全屏工具栏位置是否合适。

### 15.8 是否建议进入“项目收尾”

**结论：已进入项目收尾（2026-12-21，用户确认按本节建议收尾）。**

- 浏览器端全屏批次 4 组全部完成：全屏 / 横竖屏锁定 / 全屏悬浮工具栏 / 设置弹框与持久化 / 非编辑手势 / 坐标反变换逐项有实现与实测证据；
- 质量门禁：154 项单测 0 失败、协议回归 8+14 项通过、`assembleDebug` 成功、`node --check` 通过、Chrome 全流程 0 console error；
- 本组未改任何代码/协议/依赖；1 项非阻塞差异（配对遮罩弹出时未单独重置视角）已如实记录并给出 1 行修复建议，本次收尾**维持现状、暂不补修**，留作后续可选改动；
- 15.7 的 5 条目视确认点不再阻塞收尾；如后续视觉复核发现问题，可按对应截图与章节定位回归。

---

## 16. 浏览器接收端显示微调（组 17，收尾后增量）

> 用户于 2026-12-21 在“已进入项目收尾”后提出 4 项浏览器接收端小显示/交互调整。本批仅修改浏览器端 `web/www/index.html` 与文档，不改协议、不改 Android / PC / Kotlin 代码、不引入依赖，未执行 git / 打包。

### 16.1 需求对照表

| 需求 | 状态 | 实现与实测证据 |
| --- | --- | --- |
| 主悬浮按钮非编辑模式与应用端区分：小手图标（可拖动） | ✅ | `#fsMainBtn` 折叠态显示 `.fs-icon-hand`（Lucide hand 风格张开小手，22×22 / 24 viewBox / 1.8 描边，`accent` + `surfaceRaised` 底），展开态仍为眼睛；`aria-label="拖动工具栏或进入编辑（展开工具栏）"`、`title="拖动 / 编辑（展开）"`；Android / PC 折叠态仍为铅笔、展开三横线（1.5.5 / 3.8 已注明三端独立）。`group17/03`、`05` |
| 全屏模式支持鼠标滚轮放大缩小 | ✅ | `onStageWheel` 监听 `el.stage` 的 `wheel`（`passive:false`），仅 `gestureModeActive()`（全屏 + 折叠态）拦截；以指针为缩放原点按 `scale × exp(−deltaY × 0.0015)` 平滑缩放，夹取 1x–3x 并保持平移夹取（画面铺满、不留黑边）；编辑态与非全屏不拦截。实测 CDP deltaY −100 → `scale(1.2523)` `translate(-113.04px, -72.67px)`；−500 → 3x 上限；+3000 → 1x 下限；编辑态/非全屏滚轮 `transform: none`。滚轮缩放后切编辑态画线 `draw_start.point=(0.387430, 0.444362)` 与反变换期望 `(0.387437, 0.444371)` 一致 |
| 主按钮位置保存不变、向下展开；下方不足上移；仍放不下等比缩小 | ✅ | `layoutFsToolbar` 以**折叠态主按钮顶边**为 `yRatio` 锚点：`yRatio=0.2` 时折叠/展开主按钮 `top` 均为 `163.67px`（Δ=0），面板向下展开；`yRatio=0.85` 时展开主按钮上移到 `342.67px`、面板底 `788.33px = 800−12px`；1280×300 极矮视口应用 `scale(0.7709)`，面板 `top=12 / bottom=288.24 = 300−12`、9 键全部可见；按吸附侧 `transform-origin: top right / top left`，缩放态拖动坐标换算回样式坐标，左右视觉边距保持 12px |
| 非全屏下方按钮「线宽」后跟颜色选择 | ✅ | 底部横条线宽组后新增 1px 分隔 + 6 色圆形色块 `.tool-swatch`（24px 色块 / 44×44 触摸区 / 选中 2px `accent` 外环），与设置弹框共享 `strokeColor`、`selectStrokeColor`、`updateControls` 与 `airboard.overlay.settings`；实测点蓝后底部色块与设置弹框同步高亮 `#007AFF`、存储写入 `{"color":"#007AFF","lineWidth":4,"panelAlpha":90}`。`group17/01`、`02` |

### 16.2 文件清单

| 文件 | 变更 | 说明 |
| --- | --- | --- |
| `web/www/index.html` | 相对组 3 基线净增 111 行至 4086 行（累计相对 HEAD +130 / −18，LF） | CSS `.tool-swatch`、`.fs-toolbar` 缩放锚点、主按钮小手图标；DOM 底部颜色组、`#fsMainBtn` 小手 SVG；JS 滚轮缩放 `onStageWheel`、主按钮锚点 `layoutFsToolbar` / `fsNaturalHeight`、拖动缩放坐标换算、色块绑定与 `updateControls` 同步 |
| `docs/UI_DESIGN.md` | 1.5.5 / 3.4 / 3.8 / 3.10 / 4.1 / 5 / 5.1 同步 | 小手图标、底部颜色组、滚轮缩放、主按钮锚点与等比缩小、焦点顺序与文案基线 |
| `docs/DEVICE_TEST_CHECKLIST.md` | 13.1 / 13.3 修订 + 新增 13.7（8 条） | 第 13 节增至 50 条可勾选项 |
| `docs/UI_ACCEPTANCE_PHASE5.md` | 新增第 16 节 | 本验收汇总 |
| `docs/screenshots/group17/` | 8 张 PNG | `01_nonfullscreen_color`、`02_nonfullscreen_blue`、`03_collapsed_hand`、`04_wheel_zoom_in`、`05_expanded_eye`、`06_anchor_expand_down`、`07_anchor_shift_up`、`08_short_viewport_scale`（该目录被 .gitignore 忽略） |

### 16.3 验证结果与目视确认

- **语法与页面**：两段内联 `<script>` `node --check` 通过；Chrome CDP 全流程 0 条 `console.error` / 未捕获异常。
- **质量门禁**：`:composeApp:desktopTest --rerun-tasks --offline` 154 项 0 失败；`AIRBOARD_RUN_REGRESSION=1` `全部通过：8 项` + `全部通过：14 项`；`:composeApp:assembleDebug --offline` `BUILD SUCCESSFUL`。
- **目视确认建议**：`group17/02`（底部线宽后颜色组观感）、`03`（小手图标辨识度）、`04`（滚轮缩放位置）、`06`/`07`/`08`（展开锚点不跳 / 上移贴底 / 极矮视口等比缩小观感）。
- **残留 TODO**：沿用 15.6（配对遮罩弹出时不单独重置视角，维持现状）；其余无新增阻塞项。

---

## 17. 组 18：批注层/工具栏拆开 + 隐藏批注层跨端同步（文档更新 + 最终验收，2026-12-22）

> 前置：组 18 组 1（协议 + 服务端 + 浏览器）、组 2（Android）、组 3（PC）全部完成。本组只更新文档与验收截图，**不改代码、不执行 git / 打包命令**；如发现规范与实现不一致，仅报告不擅自改代码。

### 17.1 验收基线

| 项目 | 结果 |
| --- | --- |
| `:composeApp:desktopTest --rerun-tasks --offline` | **171 项，0 失败 / 0 错误 / 0 跳过**（组 2 基线 163 + 组 3 新增 4 + 验收后地址字号新增 4） |
| `AIRBOARD_RUN_REGRESSION=1`（`*KtorAirBoardServerIntegrationTest*`） | **全部通过：8 项** + **全部通过：14 项** |
| `:composeApp:assembleDebug --offline` | `BUILD SUCCESSFUL` |
| 真机 / 桌面 / 浏览器实测 | 0 崩溃；Android 17 张 + PC 12 张 + 浏览器 6 张截图，WS 权限广播实测一致 |
| 文档自检 | `UI_DESIGN.md` 2.5–2.9、1.5.5、3.11、5 / 5.1 与实现一致；`DEVICE_TEST_CHECKLIST.md` 第 11 / 12 节修订 + 新增第 14 节与实现一致；`protocol/PROTOCOL.md` 5.6 与组 1 实现一致 |

### 17.2 文件清单

| 文件 | 行数 | 本轮变更 |
| --- | ---: | --- |
| `docs/UI_DESIGN.md` | 779（+45） | 1.5.5 图标清单增 `ic_overlay_eye_off`↔`ic_overlay_eye` / `EYE_OFF`↔`EYE`；2.5–2.7 双开关、8 键工具栏、置灰、Windows 不白屏约束、横屏压缩与滚动兜底；2.8 通知栏 4 状态改为围绕悬浮工具栏；2.9 隐藏批注层时设置置灰；新增 3.11 浏览器隐藏同步；第 5 / 5.1 节组件清单与文案基线 |
| `docs/DEVICE_TEST_CHECKLIST.md` | 585（+54） | 顶部增版本覆盖说明；修订第 11 节（PC 8 键 / 双开关 / 不白屏 / 167 项）、第 12 节（通知栏 4 状态围绕工具栏）；新增第 14 节（14.1–14.8 共 21 条可勾选项） |
| `docs/UI_ACCEPTANCE_PHASE5.md` | 520（+74） | 新增第 17 节最终验收汇总 |
| `docs/screenshots/group18/overview.html`、`00_cross_platform_compare.png` | 新增 | 四端验收总览画廊与 Android / PC / 浏览器隐藏同态对比图 |
| `protocol/PROTOCOL.md` | 659（未改） | 5.6 `annotationsVisible` 可选字段、有效可标注、隐藏期补发 `permission_update` 已由组 1 更新，确认一致 |

代码文件（组 1–3 已交付，本组未改）：`protocol/protocol.json`、`protocol/relay.js`、`web/www/index.html`、`composeApp/src/commonMain/.../FloatingOverlayDraw.kt`、`OverlayNotificationUi.kt`、`FloatingOverlayUi.kt`、`AndroidFloatingOverlay.kt`、`OverlayToolbarView.kt`、`PlatformFloatingOverlayEntry.android.kt`、`ScreenCaptureService.kt`、`DesktopFloatingOverlay.kt`、`DesktopOverlayToolbarView.kt`、`DesktopOverlayView.kt`、`DesktopOverlayIcons.kt`、`DesktopOverlayUi.kt`、`PlatformSharingControls.desktop.kt` 及对应测试。

### 17.3 需求对照表（组 18 全部需求）

| 需求 | 状态 | 实现与实测证据 |
| --- | --- | --- |
| 首页两个独立 Switch（Android + PC，均不持久化，保留关闭按钮） | ✅ | `floatingOverlayEntryUi` / `desktopOverlayEntryUi` 双开关；`group18b/01`、`group18c/01`、`group18b/17`、`group18c/12` |
| 工具栏新增「隐藏批注层」按钮（眼睛斜线↔眼睛、撤销后） | ✅ | Android 8 键（撤销→隐藏批注层→设置，`ic_overlay_eye_off`）；PC 8 键（撤销→隐藏批注层→清空，`EYE_OFF`）；`group18b/02`、`group18c/02` |
| 置灰规则 + 主按钮只折叠/展开 + 设置按钮置灰 | ✅ | commonMain `overlayToolbarAvailability`（`opacity 0.38`、`settingsEnabled=false`）；`group18b/03`、`04`、`group18c/03` |
| 隐藏批注层跨端同步（浏览器隐藏 + 只读徽标 + 恢复） | ✅ | `permission_update.annotationsVisible` + `/status`；浏览器隐藏 canvas 保留 strokes、只读徽标、隐藏期补发；WS 实测与 `group18/02`、`03`、`05` |
| 隐藏工具栏（批注层保留、退出编辑、通知栏/首页恢复） | ✅ | `isDrawing = panelExpanded && !annotationsHidden && !toolbarHidden`；Android `group18b/09`、PC `group18c/05`、`07`、`08`、`10`、`11` |
| 通知栏 4 状态围绕悬浮工具栏 | ✅ | `OverlayNotificationUi.kt` + `group18b/10`–`13` |
| 横屏压缩（可用高度 < 480dp → 36dp）与极小屏滚动兜底 | ✅ | `overlayToolbarMetrics` / `overlayToolbarMaxScroll`；`group18b/14`、`15`、`16` |
| 不持久化（force-stop / 重启恢复默认） | ✅ | 两开关进程内状态；`group18b/17`、`group18c/12` |
| PC 隐藏批注层不白屏（Windows AWT 透明窗口约束） | ✅ | 保持置顶层窗口可见 + 抑制画布渲染；`group18c/03`、`04` |

### 17.4 四端截图汇总

- **四端总览画廊**：`docs/screenshots/group18/overview.html`（含 `00_cross_platform_compare.png` 三端隐藏同态对比）。
- **Android（17 张）**：`docs/screenshots/group18b/`（首页两开关、8 键眼睛/眼睛斜线、置灰、标注消失/恢复、隐藏工具栏、通知栏 4 状态、横屏压缩、滚动兜底、重启默认）。
- **PC（12 张）**：`docs/screenshots/group18c/`（首页两 Switch、8 键眼睛斜线、置灰态、隐藏/恢复标注、隐藏工具栏、双开关组合、重启默认）。
- **浏览器（6 张）**：`docs/screenshots/group18/`（`01_connected_visible` → `02_hidden_readonly` → `03_restored_visible` → `04_readonly_visible` → `05_reconnect_hidden` → `06_reconnect_restored`）。

### 17.5 与 `UI_DESIGN.md` 一致性自检与规范歧义说明

- 2.5–2.9、1.5.5、3.11、5 / 5.1 已按实现逐项同步（含按钮顺序、8 键高度、通知栏文案、PC 不白屏约束、浏览器不新增按钮）。
- **通知栏 Action 文案微调（验收后）**：「开启悬浮批注层」→「开启批注层」、「隐藏悬浮工具栏」→「隐藏工具栏」、「显示悬浮工具栏」→「显示工具栏」（ContentText 与首页按钮文案不变）；`UI_DESIGN.md` 2.8 / 5.1、`DEVICE_TEST_CHECKLIST.md` 第 12 / 14.4 / 14.5 节与 `OverlayNotificationUiTest` 已同步，167 项单测 + 8/14 项回归 + assembleDebug 全绿。
- **首页局域网地址去框与自适应字号（验收后）**：移除地址胶囊的 `surfaceRaised` 底与 1px 描边；URL 独占一行、等宽字宽屏 18sp / 窄屏按可用宽度反推（下限 11sp），`softWrap=false` + `maxLines=1` 保证不换行；`UI_DESIGN.md` 2.2 已同步，新增 `AppAddressUiTest` 4 项（现 171 项），8/14 项回归 + assembleDebug 全绿。
- **规范歧义（按约束不改代码，仅报告）**：
  1. 任务书 2.6 写 Android 展开顺序含「横竖屏 → 退出全屏」（共 10 键），实际 Android 实现为 8 键（主 → 4 工具 → 撤销 → 隐藏批注层 → 设置）；「横竖屏转换 / 退出全屏」属于浏览器全屏悬浮工具栏（3.8）。文档已按实现写为 8 键并注明差异。
  2. 任务书 2.6 写压缩为「44→36、间距 4→2、内边距 8→6」，实际组 6 紧凑基线已是 44×38 / 间距 3 / 内边距 5，压缩态为 44×36 / 间距 2 / 内边距 6；文档按实现记录为 38→36、3→2、5→6，与浏览器 36/6/2 对齐。

### 17.6 残留 TODO

- 沿用 15.6：浏览器弹出配对遮罩时不单独重置缩放/平移视角（仅中断手势），维持现状。
- macOS / Linux PC 透明区域点击穿透按能力降级，尚未在对应平台实测（沿用既有 TODO）。
- PC 绘制态全屏拦截鼠标（拖动方式未改），编辑态下无法用鼠标点击首页开关；「隐藏工具栏时退出编辑」由 commonMain 状态机与单测保证，PC 真机通过展开态保留 + 工具栏隐藏时不落笔 + 恢复回到展开态验证。
- `group18b/10`–`13` 通知栏截图仍显示微调前的 Action 文案（含「悬浮」二字），如需截图与实现一致需真机补拍。
- 首页截图仍显示去框前的地址胶囊（14sp），如需与实现一致需 Android / PC 补拍。

### 17.7 需用户目视确认的关键项（最多 5 条）

1. `group18/00_cross_platform_compare.png`：三端「隐藏批注层」同态观感（Android / PC / 浏览器）。
2. `group18b/02` 与 `group18c/02`：眼睛斜线图标与 8 键排布（撤销 → 隐藏批注层 → 设置/清空）。
3. `group18b/03`、`group18c/03`：置灰态透明度、眼睛高亮与标注消失效果。
4. `group18b/10`–`13`：通知栏 4 状态围绕「悬浮工具栏」的新文案。
5. `group18c/04`：PC 隐藏再恢复批注层后无白屏、标注完整回来。

### 17.8 是否建议进入“项目收尾”

**建议进入项目收尾**：组 18 四批已全部完成，167 项单测、8+14 项回归、assembleDebug 与四端真机/浏览器实测全绿，文档与验收截图已统一；仅剩上述既有降级 TODO 与规范歧义说明，无阻塞项。待用户最终目视确认。

## 18. 组 19：配对二维码 + 浏览器导出 PNG（文档更新 + 导出所见即所得 + 最终验收，2026-12-23）

> 前置：组 19 组 1（二维码 + 浏览器 `?code=` 自动配对）、组 2（浏览器导出 PNG）已完成。本组 = 1 个小代码修复（导出「所见即所得」）+ 三份文档更新 + 最终验收截图；不改 Android / PC 其他功能、不改协议、不执行 git / 打包命令。

### 18.1 验收基线

| 项目 | 结果 |
| --- | --- |
| `node --check`（抽取两段内联脚本，改前 / 改后） | 全部通过 |
| `:composeApp:desktopTest --rerun-tasks --offline` | **175 项，0 失败 / 0 错误 / 0 跳过**（组 18 基线 171 + 组 19 `PairingQrTest` 4 项） |
| `AIRBOARD_RUN_REGRESSION=1`（`*KtorAirBoardServerIntegrationTest*`） | **全部通过：8 项** + **全部通过：14 项** |
| `:composeApp:assembleDebug --offline` | `BUILD SUCCESSFUL` |
| Chrome CDP 实测（组 2 导出 16/16；组 3 所见即所得 6/6） | **22/22 通过**，0 JS 错误；PNG 尺寸 / 像素采样 / 文件名 / busy / 无画面禁用 / 隐藏与恢复均验证 |
| 真机 / 桌面实测（组 1） | Android HWI-AL00 + PC + Chrome 自动配对与错误码降级通过；Android 二维码弹窗关闭前后截图字节一致 |
| 文档自检 | `UI_DESIGN.md` 2.1–2.2 / 2.5 / 2.7 / 3.12 / 3.13 / 4.1 / 5 / 5.1 与实现一致；`DEVICE_TEST_CHECKLIST.md` 新增第 15 节与实现一致 |

### 18.2 文件清单

| 文件 | 行数 | 本轮变更 |
| --- | ---: | --- |
| `web/www/index.html` | 4328（本组 +2） | 3.1 小修：`composePngBlob` 中标注层绘制包入 `if (annotationsVisible)`，实现导出「所见即所得」 |
| `docs/UI_DESIGN.md` | 814（+34） | 2.1 布局图与 2.2 增「配对二维码入口（组 19）」及 zxing 依赖；2.5 / 2.7 二维码入口与弹窗；3.2 交叉引用；新增 3.12 扫码自动配对、3.13 导出 PNG（含所见即所得）；4.1 焦点顺序；第 5 / 5.1 节组件清单与文案基线 |
| `docs/DEVICE_TEST_CHECKLIST.md` | 620（+35） | 新增第 15 节（15.1 二维码、15.2 自动配对、15.3 导出 PNG、15.4 无回归，共 24 条可勾选项） |
| `docs/UI_ACCEPTANCE_PHASE5.md` | 599（+75） | 新增第 18 节最终验收汇总、需求对照表、截图汇总、自检、残留 TODO 与目视确认项 |
| `docs/screenshots/group19b/` | 新增 4 张 | `07_export_visible`、`08_export_hidden`、`09_export_restored`、`10_wysiwyg_compare`（左右对比图）；连同组 2 的 6 张共 10 张 |

代码文件（组 1 / 组 2 已交付，本组未改）：`gradle/libs.versions.toml`、`composeApp/build.gradle.kts`、`PairingQr.kt`、`PairingQrCodeImage.kt` 及两平台 actual、`App.kt`、`PairingQrTest.kt`、`web/www/index.html`（组 1 / 组 2 改动部分）；协议未改。

### 18.3 需求对照表（组 19 全部需求）

| 需求 | 状态 | 实现与实测证据 |
| --- | --- | --- |
| 二维码生成（180dp、白底黑码、4 模块静区）与依赖 `com.google.zxing:core:3.5.3` | ✅ | `expect/actual` 输出 `Bitmap` / `BufferedImage`；`group19/02_android_qr_visible.png`、`05_pc_qr_visible.png` |
| 首页二维码入口与弹窗（共享中、48dp 触摸目标、AlertDialog + URL 文案） | ✅ | `App.kt` 地址行「复制」左侧「二维码」芯片 +「扫码配对」弹窗；未共享无入口 |
| 切换不跳动（方案 B 弹窗，卡片高度/按钮位置不变） | ✅ | Android 弹窗关闭前后截图字节一致（193716 B）；`group19/01`、`03`、`04`、`06` |
| 浏览器 `?code=` 自动配对（成功清参、失败降级、非 6 位忽略、`authenticated` 判据） | ✅ | `autoPairCodeFromUrl` / `history.replaceState` / `authenticated`；`group19/07_browser_auto_pair.png`、`08_browser_bad_code.png` |
| `showPairingOverlay()` 补 `resetViewTransform(false)` | ✅ | 已实现并写入文档 3.2 / 3.12；关闭 17.6 第 1 条 TODO |
| 导出 PNG 两处按钮（底部横条 + 全屏展开态） | ✅ | 底部颜色组后独立「导出」组；全屏撤销与设置之间；`group19b/01`、`04` |
| 全屏折叠态导出保持现状（文档注明） | ✅ | 折叠态无导出入口；文档 3.13 与 5.1 说明退出全屏或展开后导出 |
| 导出内容（帧原始分辨率 + 全部标注、忽略缩放/平移、空标注） | ✅ | 两层离屏 canvas + `drawStrokeTo` 共用；16/16 CDP 像素采样；`group19b/02`、`03`、`05` |
| **导出所见即所得（隐藏批注层不含标注，恢复后保留 strokes）** | ✅ | 3.1 `if (annotationsVisible)` 包裹标注层绘制；6/6 CDP 验证；`group19b/07`–`10` |
| 无画面禁用、文件名、busy 防连点、移动端降级、无 console error | ✅ | `airboard-YYYYMMDD-HHMMSS.png`；`exportBusy` + spinner；iOS 新标签 +「长按图片保存」；`group19b/06` |

### 18.4 四端截图汇总

- **Android（组 19，3 张）**：`docs/screenshots/group19/01_android_qr_hidden.png`、`02_android_qr_visible.png`、`03_android_qr_hidden_after.png`（入口隐藏 / 弹窗 / 关闭后卡片不变）。
- **PC（组 19，3 张）**：`docs/screenshots/group19/04_pc_qr_hidden.png`、`05_pc_qr_visible.png`、`06_pc_qr_hidden_after.png`。
- **浏览器（组 19，2 张）**：`docs/screenshots/group19/07_browser_auto_pair.png`、`08_browser_bad_code.png`；总览画廊 `group19/overview.html`。
- **浏览器导出（组 19b，10 张）**：`docs/screenshots/group19b/` `01` 底部按钮、`02` 有标注导出、`03` 空标注导出、`04` 全屏工具栏、`05` 缩放后导出、`06` 无画面禁用、`07`–`09` 可见/隐藏/恢复导出、`10_wysiwyg_compare.png` 左右对比。

### 18.5 与 `UI_DESIGN.md` 一致性自检与关键决策

- **关键决策 1（所见即所得实现）**：`composePngBlob` 在 `annotationsVisible=false` 时跳过标注层绘制（只导出画面），`true` 时正常重绘全部 strokes；仅影响导出渲染，不影响本地 `strokes` 数据；文档 3.13 与 5.1 同步注明。
- **关键决策 2（全屏折叠态导出）**：保持现状不改代码；文档 3.13 注明「全屏折叠态想导出可按 Esc / 返回退出全屏后在底部横条操作，或点主按钮展开后导出」。
- **文档结构**：二维码入口/弹窗写入 2.1 / 2.2 / 2.5 / 2.7（含 `com.google.zxing:core:3.5.3` 依赖）；自动配对独立为 3.12；导出 PNG 独立为 3.13；4.1 焦点顺序、第 5 节组件清单（`QrEntryChip` / `QrDialog` / `ExportButton`）与 5.1 文案基线同步更新。
- **规范歧义**：无新增；组 1 以页面内 `authenticated` 而非 `sessionStorage.clientId` 作为已配对判据（clientId 页面首次加载即写入），已按实现写入文档 3.12。

### 18.6 残留 TODO

> 本节为当前有效汇总（与 `README.md` 第 12 节「已知限制与残留 TODO」一致）；15.6 / 17.6 / 第 4 节均为历史批次记录，事实描述不回溯修改。

- 17.6 第 1 条「浏览器弹出配对遮罩时不单独重置缩放/平移视角」**已由组 19 组 1 补修关闭**（`resetViewTransform(false)`）。
- macOS / Linux PC 透明区域点击穿透按能力降级、尚未在对应平台实测。
- iOS 实体机下载降级未实测（按 UA 判定 + `window.open` / `<a download>` 双降级，桌面 Chrome 的 `a.download` 路径已验证）。
- PC 编辑态全屏拦截鼠标（预期行为；「隐藏工具栏时退出编辑」由 commonMain 状态机与单测保证）。
- 横竖屏 lock 在 iOS Safari / 桌面浏览器静默降级（平台限制，按钮禁用）。
- H.264 / WebRTC 低延迟推流评估结论「以后再说（当前不实现）」，见 `docs/H264_WEBRTC_EVAL.md`。
- 方案 A 二次渲染为已知设计（web 端去重方案 B 仅设计未实施，见 `docs/WEB_DEDUP_DESIGN.md`）。
- `group18b/10`–`13` 通知栏截图仍显示微调前 Action 文案、首页截图仍显示去框前地址胶囊，如需与实现一致需补拍。
- 桌面安装包/便携包未签名、未公证，仅用于本地验证与自用分发。

### 18.7 需用户目视确认的关键项（最多 5 条）

1. `group19/02_android_qr_visible.png` 与 `03_android_qr_hidden_after.png`：Android「扫码配对」弹窗与关闭后卡片/按钮位置不变。
2. `group19/05_pc_qr_visible.png` 与 `06_pc_qr_hidden_after.png`：PC 二维码弹窗与关闭后不跳动。
3. `group19b/01_bottom_toolbar_export.png` 与 `04_fullscreen_toolbar_export.png`：两处导出按钮位置与图标。
4. `group19b/10_wysiwyg_compare.png`：隐藏批注层导出（左，仅画面）vs 恢复后导出（右，含标注）对比。
5. `group19/07_browser_auto_pair.png` 与 `08_browser_bad_code.png`：扫码自动配对成功与错误码降级。

### 18.8 是否建议进入“项目收尾”

**建议进入项目收尾**：组 19 三组已全部完成，175 项单测、8+14 项回归、assembleDebug、`node --check`、Chrome CDP 22/22 与 Android / PC / Chrome 真机实测全绿；文档与四端截图已统一，无阻塞项。待用户最终目视确认。

**收尾状态（2026-12-23）**：版本号 `1.0.0` 单一来源与 macOS 特例清理完成，README 定稿、文档与残留 TODO 已同步；详见 `README.md` 第 12 节与本文件 18.6，可提交。
