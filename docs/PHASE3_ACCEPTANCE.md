# Phase 3-1 验收记录（Android 全屏悬浮批注层 · 观看模式）

> 记录日期：2026-12-17
> 验收对象：Phase 3-1 首版实现 + “Android 9 降级 + Android 10+ 保留”修复 + **P3-1 修复（移除 `FLAG_SECURE`，采用方案 A）**
> 设备：`HUAWEI HWI-AL00`（HWI_AL00），Android 9 / API 28，EMUI 9.1.0.219，1080×2160 @480dpi
> Android 14 设备：**本轮无可用设备**（`adb devices` 仅连接上述 Android 9 设备），Android 10+ 的 `FLAG_SECURE` 行为**待 Android 14 真机复测**。

---

## 1. 首轮验收结果（修复前）

按 `docs/DEVICE_TEST_CHECKLIST.md` 第 8 节原 16 项执行（adb + PC 脚本自动化辅助；证据在 `composeApp/build/verify_p31/`）：

**通过 10 项 / 待人工确认 4 项 / 失败 1 项 / 跳过 1 项**

| 序号 | 验收项 | 结果 | 说明 |
| --- | --- | --- | --- |
| 1 | 未授权引导 | 通过 | 卡片“未授权”+“去系统设置开启”，进入首页不自动跳转 |
| 2 | 授权跳转与返回刷新 | 通过 | 跳转系统悬浮窗设置页；`appops allow` 后返回首页自动变为“未开启” |
| 3 | 未授权直接开启提示不崩溃 | 通过 | 提示“尚未授予悬浮窗权限…”，无崩溃 |
| 4 | 未共享不可开启 | 通过 | 按钮禁用并提示先开始共享 |
| 5 | 开启观看模式悬浮层 | 待人工（部分） | 状态机与全透明无 chrome 逻辑正常，但 Android 9 上 `screencap` 被 `FLAG_SECURE` 阻断（输出 0 字节），悬浮层本身视觉需目视确认 |
| 6 | 触摸穿透 | 通过 | 悬浮层显示期间点击桌面时钟图标可正常打开时钟应用 |
| 7 | 观看模式实时渲染 | 待人工（部分） | 脚本发送 pen/rect/arrow/eraser 共 4 笔，首页“标注预览 4 笔”且应用内预览几何正确；悬浮层本身实时视觉待目视确认 |
| 8 | FLAG_SECURE 隔离（核心） | **失败** | 见第 2 节 |
| 9 | 旋转 / 分辨率自适应 | 待人工（部分） | 旋转后采集帧尺寸 1080×2160 → 2160×1080 并恢复；悬浮层标注随方向适配的视觉待目视 |
| 10 | 退到后台保留 | 通过 | Home 后共享继续（`frameSeq` 215→220），后台标注后回应用“标注预览 2 笔” |
| 11 | 隐藏悬浮层开关（方案 C） | 待人工（部分） | 隐藏后 `/frame.jpg` 恢复约 26,632 字节；再显示又变黑（3,394 字节）；标注未丢失；视觉待目视 |
| 12 | 关闭悬浮层 | 通过 | 关闭后状态回到“未开启”，共享继续 |
| 13 | 停止共享自动移除 | 通过 | 首页“停止共享”与通知栏停止两条路径均自动移除悬浮层；通知停止后首页显示“屏幕共享已停止” |
| 14 | 系统结束投影 | 跳过（需人工） | 代码路径已确认（`MediaProjection.Callback.onStop → onSystemStop → stopSelfSafely → onDestroy → AndroidFloatingOverlay.onSharingStopped()`）；状态栏“正在投射”无停止框、`appops PROJECT_MEDIA deny` 无法中止投影，需人工按系统入口验证 |
| 15 | 权限中途收回 | 通过 | `appops deny` 后回首页自动移除并恢复“未授权”，共享仍正常（HTTP 200） |
| 16 | 无回归 | 通过 | 70 项单测 + 基础 8 / `--edges` 14 项回归全部通过 |

---

## 2. 失败项根因（第 8 项 FLAG_SECURE，Android 9）

**现象**：悬浮层开启（全屏透明 + `FLAG_SECURE`）后，MediaProjection 采集的 `/frame.jpg` 几乎全黑：
- 约 3,218 字节，平均像素 ≈ (0.1, 0.1, 0.1)，仅状态栏残留少量像素；
- 开启悬浮层前后 / 标注前后帧 diff = 0；
- `adb shell screencap` 报 `SurfaceFlinger: FB is protected: PERMISSION_DENIED` 且输出 0 字节；
- 通过“隐藏悬浮层”把视图置 `GONE` 后帧恢复正常（26,632 字节），再次显示又变黑（3,394 字节）。

**根因**：`AndroidFloatingOverlay.kt` 的 `FLAG_SECURE` 被加在 `MATCH_PARENT` 全屏悬浮窗上。Android 9 上 `FLAG_SECURE` 保护作用于整屏合成而非仅该悬浮窗，导致 MediaProjection 整帧被替换为黑屏，方案 A 在 Android 9 上不成立。

---

## 3. 本轮修复（Phase 3-1 修复：Android 9 降级 + Android 10+ 保留）

### 3.1 版本分流

- `commonMain/host/FloatingOverlayUi.kt`：新增 `FLOATING_OVERLAY_MIN_API = 29`、`isFloatingOverlaySupported(apiLevel) = apiLevel >= 29`、`FLOATING_OVERLAY_UNSUPPORTED_MESSAGE`；`FloatingOverlayEntryStatus` 新增 `UNSUPPORTED`，`floatingOverlayEntryUi` 新增 `supported` 参数且 `UNSUPPORTED` 优先于所有状态（不显示开启按钮、隐藏开关，文案明确“悬浮批注层需要 Android 10 及以上系统”）。
- `androidMain/overlay/AndroidFloatingOverlay.kt`：`FloatingOverlayState.supported` 默认按 `Build.VERSION.SDK_INT` 初始化；`show()` 在 API ≤ 28 时安全拒绝（返回 false + 提示，不 `addView`、不抛异常、不崩溃）；`refreshPermission()` 低版本直接标记不支持并清理；`setHidden()` 低版本直接返回；`buildLayoutParams()` 仅 API 29+ 添加 `FLAG_SECURE`（纵深防御）。
- `androidMain/host/PlatformFloatingOverlayEntry.android.kt`：传入 `supported`；`UNSUPPORTED` 时仅展示“不支持”状态与说明文案，不渲染主按钮与隐藏开关。
- **不新增 expect/actual**：悬浮层仅 Android 存在，Desktop actual 本为空实现；版本阈值收敛为 commonMain 纯函数以便 desktopTest 覆盖，`Build.VERSION.SDK_INT` 只在 Android 控制器读取。理由见 `docs/ARCHITECTURE.md` 10.7。

### 3.2 文档与长期方案

- 更新 `docs/ARCHITECTURE.md`（2.2、第 10 节，新增 10.7 版本分流策略，记录 Android 9 实测现象与 Android 14 待验证）、`docs/DEVICE_TEST_CHECKLIST.md`（第 8 节拆分为 8.1 Android 10+ / 8.2 Android 9 及以下）、`README.md`（第 4.1 节“系统要求”、权限表、路线图、文档索引）、`docs/UI_DESIGN.md`（2.5 节新增“不支持”状态）。
- 新增 `docs/WEB_DEDUP_DESIGN.md`：放弃 `FLAG_SECURE` 的长期备选方案（web 端去重渲染，候选方案 X/Y/Z、一致性风险与建议），**仅设计，未实施，未改动 protocol/ 与 web/**。

---

## 4. 修复后验证

### 4.1 自动化

| 项目 | 命令 | 结果 |
| --- | --- | --- |
| 单元测试 | `./gradlew :composeApp:desktopTest --rerun-tasks --offline` | **BUILD SUCCESSFUL，72 项全部通过**（原 70 项 + 新增 2 项：`isFloatingOverlaySupported` API 28/29/34、`UNSUPPORTED` 入口状态优先级） |
| 协议回归 | `AIRBOARD_RUN_REGRESSION=1 ./gradlew :composeApp:desktopTest --rerun-tasks --offline` | **BUILD SUCCESSFUL，72 项通过，0 跳过**；集成输出 `全部通过：8 项`（基础）与 `全部通过：14 项`（`--edges`） |
| Android 构建 | `./gradlew :composeApp:assembleDebug --offline` | **BUILD SUCCESSFUL**，产出 `composeApp/build/outputs/apk/debug/composeApp-debug.apk` |

### 4.2 Android 9 真机验证（HUAWEI HWI-AL00，API 28，新版 APK）

证据目录：`composeApp/build/verify_p31_fix/`

| 验证项 | 结果 | 证据 |
| --- | --- | --- |
| 安装并启动新版 APK | 通过（`Success`） | — |
| 卡片“不支持”状态 UI | 通过：状态“不支持”，说明文案完整（含“需要 Android 10 及以上系统”）；不显示“开启悬浮批注层 / 去系统设置开启”按钮与隐藏开关 | `ui_fix_home2.xml`、`s02_home_unsupported_scrolled.png` |
| 版本判断优先于授权/共享状态 | 通过：`SYSTEM_ALERT_WINDOW=allow` 且共享中时卡片仍为“不支持” | `s06_sharing_annotated_card.png`、`appops` 输出 |
| 点击不崩溃 | 通过：对卡片区域连续点击 6 次无反应；进程存活（pid 20751）；`logcat` 无 `FATAL EXCEPTION` | `s03_after_tap_card.png` |
| 无悬浮窗残留 | 通过：`dumpsys window windows` 中 AirBoard 仅 `MainActivity`，无 `TYPE_APPLICATION_OVERLAY` 悬浮窗 | 本轮命令输出 |
| 开始共享 / 状态接口 | 通过：授权“立即开始”后 `/status` 返回 `running=true, sharing=true, frameAvailable=true, frameWidth=480, frameHeight=960` | — |
| 浏览器访问与画面非黑屏 | 通过：`/` 返回 200 并提取帧 token；`/frame.jpg` 31,590 字节，480×960，平均像素 (29.0, 29.4, 36.3)（不再是整屏黑屏） | `index_fix.html`、`frame_fix.jpg`、`frame_fix.hdr` |
| 标注回传与 App 内 Canvas | 通过：脚本模拟浏览器发送 pen + rect 两笔，首页显示“标注预览 2 笔”，预览中画笔直线与矩形位置正确 | `s07_canvas_annotated.png`、`ui_fix_sharing2.xml` |
| 停止共享 | 通过：点击“停止共享”后本地服务停止，卡片仍为“不支持” | `s08_after_stop.png`、`ui_after_stop.xml` |
| 崩溃统计 | **0 次 `FATAL EXCEPTION`** | `logcat -s AndroidRuntime:E` |

### 4.3 Android 10+ / Android 14 复测

- 本轮 `adb devices` 仅有 `TPG5T18305007049`（HUAWEI HWI-AL00，API 28），**无 API ≥ 34 设备**，未执行 Android 14 复测。
- 因此 `docs/ARCHITECTURE.md` 与 `docs/DEVICE_TEST_CHECKLIST.md` 8.1 均标注：**Android 10+ 的 `FLAG_SECURE` 行为待 Android 14 真机验证**。
- 复测流程：连接 Android 14 设备并征得确认后，按 `docs/DEVICE_TEST_CHECKLIST.md` 8.1 原 16 项重跑，重点记录第 8 项 `FLAG_SECURE` 是否整屏黑屏或按窗口隔离；同时补做首轮待人工的 5 / 7 / 9 / 11 / 14 项。

---

## 5. 遗留与待确认

- **Android 14 真机复测**：待有设备后执行 8.1 全部 16 项（重点第 8 项）；若 Android 14 上 `FLAG_SECURE` 同样导致整屏黑屏，需要决定是继续按版本降级，还是启动 `docs/WEB_DEDUP_DESIGN.md` 的 web 端去重渲染长期方案。
- **首轮待人工项**（Android 10+ 设备上目视）：5 悬浮层全透明无 chrome、7 四工具实时渲染、9 旋转自适应、11 隐藏/恢复画面、14 系统结束投影。
- 未修改 `protocol/`、`web/www/index.html`、`relay-regression.js`、`KtorAirBoardServer` 协议语义；未执行 git / 打包命令。

---

## 6. 补充复测（2026-12-17，MuMu 模拟器 Android 15 / API 35）

> 设备：`192.168.31.57:5555`（model `SM-S9080`，Android 15 / API 35，900×1600）。该模拟器为本轮 Phase 3-2 验证设备，同时顺带复核 Phase 3-1 的版本分流与 `FLAG_SECURE` 行为。

### 6.1 版本分流 UI（Phase 3-1 修复）

- 首页“悬浮批注层”卡片显示“未开启”（非“不支持”），说明 Android 10+ 走支持分支；授予 `SYSTEM_ALERT_WINDOW=allow` 与开始共享后可点击“开启悬浮批注层”，卡片变为“显示中”，出现“隐藏悬浮层”开关与“关闭悬浮批注层”按钮。

### 6.2 `FLAG_SECURE` 隔离实测（Android 15 模拟器：**仍整屏黑屏**）

| 状态 | `/frame.jpg` 字节数 | 平均像素 (R,G,B) | 备注 |
| --- | --- | --- | --- |
| 基线（悬浮层未开启） | 19,231 | (29.9, 22.6, 24.8) | 画面正常（540×960） |
| 开启悬浮批注层（无标注） | 5,731 | (1.2, 0.6, 0.5) | **几乎全黑**，与 Android 9 现象一致 |
| 打开“隐藏悬浮层”开关（视图 GONE） | 29,914 | (27.0, 26.8, 33.6) | 画面恢复 |

结论：至少在 MuMu Android 15 模拟器环境，`FLAG_SECURE` 方案 A 仍导致 MediaProjection 整屏变黑而非仅隔离悬浮层；Android 14/15 **真机**行为仍待验证，但方案 A 的可靠性存疑，建议尽快决策是否切换到 `docs/WEB_DEDUP_DESIGN.md` 的 web 去重渲染方案，或调整隔离策略。本次未修改 Phase 3-1 实现，仅记录现象供确认。

### 6.3 Phase 3-2 验证摘要（同设备）

- 单测 81 项全通过（新增 9 项：变化检测 + 推帧状态机 + 常量）；回归基础 8 / `--edges` 14 通过；
- 静态画面 `/status` 轮询 3.4 秒 `frameSeq` 冻结在 4；滑动屏幕后升至 10→12 并再次稳定；
- 无客户端 16 秒空闲期间滑动屏幕，首次 `/status` 仍返回 12（暂停生效），随后 1 秒内恢复并升至 13；
- WS 客户端保持连接 17 秒无 HTTP 期间滑动屏幕，`frameSeq` 13→16（WS 客户端阻止暂停）；
- 无头 Chrome 真实页面：静态 4 秒 `/status` 8 次、`/frame.jpg` 0 次；滑动后 2.5 秒 `/status` 6 次、`/frame.jpg` 2 次；
- 进程 CPU（`/proc/<pid>/stat` 5 秒均值）：暂停 ≈1.4%、活跃静态 ≈3.9%、动态 ≈30.2%；`logcat` 0 次 `FATAL EXCEPTION`。证据目录：`composeApp/build/verify_p32/`。

---

## 7. Phase 3-1 修复：移除 `FLAG_SECURE` + 方案 A（2026-12-17）

### 7.1 决策与实现

- 用户决策：**放弃 `FLAG_SECURE`，采用方案 A**（接受悬浮层标注被采集进 `/frame.jpg`，浏览器端二次渲染），恢复 Android 10+ 悬浮层可用；**Android 9 及以下降级暂时保留不动**（是否恢复待用户决定）。
- 代码变更：
  - `AndroidFloatingOverlay.buildLayoutParams()`：不再添加 `FLAG_SECURE`（原“仅 API 29+ 添加”逻辑删除），改为读取 commonMain 纯函数 `floatingOverlayWindowFlags(apiLevel)`（`FloatingOverlayWindowFlags.secure` 恒为 `false`），其余标志（`FLAG_NOT_FOCUSABLE`、`FLAG_NOT_TOUCHABLE`、`FLAG_LAYOUT_IN_SCREEN`、`FLAG_LAYOUT_NO_LIMITS`、`FLAG_HARDWARE_ACCELERATED`、`TYPE_APPLICATION_OVERLAY`、`MATCH_PARENT`、透明）不变；
  - `FloatingOverlayUi.kt`：新增 `FloatingOverlayWindowFlags` / `floatingOverlayWindowFlags`；`ACTIVE` 状态文案改为“标注也会随屏幕被采入共享画面（浏览器端本地渲染与画面中的标注重合，属当前已知设计）”；
  - 新增单测 `FloatingOverlayUiTest.windowFlagsNeverRequestSecureOnAnyApiLevel`（API 26/28/29/30/34/35 均不含 `FLAG_SECURE`）；
  - **未改动** `protocol/`、`web/www/index.html`、`relay-regression.js`、`KtorAirBoardServer` 协议语义；未调整浏览器本地 canvas 线宽（视觉验证认为无需补偿）。

### 7.2 自动化验证

| 项目 | 结果 |
| --- | --- |
| `:composeApp:desktopTest --rerun-tasks --offline` | **BUILD SUCCESSFUL，82 项全通过**（原 81 + 新 1），0 跳过 |
| `AIRBOARD_RUN_REGRESSION=1` 回归 | 82 项通过，输出 `全部通过：8 项` 与 `全部通过：14 项` |
| `:composeApp:assembleDebug --offline` | **BUILD SUCCESSFUL** |

### 7.3 Android 15 模拟器验证（MuMu，`192.168.31.57:5555`，API 35，900×1600，新版 APK）

- **窗口标志**：`dumpsys window windows` 中 AirBoard 悬浮窗为 `ty=APPLICATION_OVERLAY fmt=TRANSLUCENT fl=NOT_FOCUSABLE NOT_TOUCHABLE LAYOUT_IN_SCREEN LAYOUT_NO_LIMITS HARDWARE_ACCELERATED`，**无 `SECURE`**；
- **不再黑屏**：开启悬浮层后 `/frame.jpg` 25,149 字节、平均像素 (21.9, 22.4, 28.5)（基线 34,434 字节、(29.2, 29.0, 36.3)；页面内容不同故均值略有差异，非黑屏）；`screencap` 恢复正常输出；
- **标注进入采集帧**：在系统桌面下（排除 App 内标注预览干扰）、悬浮层开启且无标注时取基线帧（seq 30，60,989 字节），浏览器真实页面（无头 Chrome + CDP）选择矩形工具绘制 0.2–0.8 × 0.3–0.72、线宽 4 后，`/frame.jpg` 更新为 seq 34、64,208 字节且出现该矩形；`logcat` 0 次 `FATAL EXCEPTION`。

### 7.4 方案 A 二次渲染视觉对比（关键）

| 指标 | 浏览器本地 canvas | `/frame.jpg`（540×960） | 结论 |
| --- | --- | --- | --- |
| 归一化包围盒 (x0, y0, x1, y1) | (0.196, 0.298, 0.804, 0.723) | (0.193, 0.294, 0.822, 0.725) | 左/上/下边界偏差 ≤ 0.004；右边界为阈值/JPEG 噪声 |
| 重合度 | 本地标注像素 **100%** 落在采集帧标注 2px 膨胀范围内；采集帧标注 **99.7%** 落在本地标注 2px 膨胀范围内（原始 IoU 0.73，差异主要来自 JPEG 边缘） | — | 位置重合 |
| 线宽（竖边中点） | 3px（换算到 540×960 画面 ≈ 4.6px） | 6px（含 JPEG 光晕，实际笔画 ≈ 4px） | 无可见加粗/重影 |
| 视觉观感 | 矩形位置、尺寸、颜色一致；约 250ms 后画面刷新为含标注帧，位置无位移 | — | **方案 A 视觉可接受** |

结论：**不需要进入方案 B（协议扩展去重）**，也不需要调整浏览器本地 canvas 线宽；已知副作用为二次渲染带来的短暂“先本地、后画面”更新（约 250ms）与 JPEG 清晰度差异。

证据目录：`composeApp/build/verify_p31_planA/`（`frame_token.txt`、`frame4_before.jpg`、`frame4_after.jpg`、`web4_base.png`、`web4_local_only.png`、`web4_after_frame.png`、`web4_meta.json`、`mask4_local.png`、`mask4_frame.png`、`visual_verify4.js`）。

### 7.5 未覆盖 / 待确认

- Android 9 真机（HWI-AL00）本批未重装复测：版本分流判断与 `UNSUPPORTED` 文案未改动，降级路径代码未改；如需可后续重装确认。
- 首轮待人工项（5 悬浮层全透明无 chrome 目视、7 四工具实时渲染、9 旋转自适应、11 隐藏/恢复画面、14 系统结束投影）中，本批已验证桌面下悬浮层矩形显示与 `/frame.jpg` 非黑屏；其余仍建议真机目视。

### 7.6 后续修复（Phase 3-2 子批次 0）：恢复 Android 8.0+（API 26+）悬浮层支持

- 背景：方案 A 移除 `FLAG_SECURE` 后，原因整屏黑屏临时设置的“仅 Android 10+ 启用”分流已无依据；用户同意恢复 Android 9 支持。
- 代码变更：
  - `FloatingOverlayUi.kt`：`FLOATING_OVERLAY_MIN_API` 29 → 26（与 manifest `minSdk 26` 一致），`isFloatingOverlaySupported` 阈值同步；新增 `FloatingOverlayWindowType` / `floatingOverlayWindowType(apiLevel)`（API 26+ 一律 `APPLICATION_OVERLAY`，仅 API < 26 回退 `PHONE`）；`UNSUPPORTED` 文案改为“当前系统版本低于 Android 8.0，不支持悬浮批注层…”“仅支持 Android 8.0+”，`FLOATING_OVERLAY_UNSUPPORTED_MESSAGE` 同步为“需要 Android 8.0 及以上系统”。
  - `AndroidFloatingOverlay.kt`：`buildLayoutParams()` 改用 `floatingOverlayWindowType`；版本守卫仅保留为 API < 26 安全兜底（minSdk 26 下不可达）；KDoc 同步。
  - `PlatformFloatingOverlayEntry.android.kt`：注释同步；`UNSUPPORTED` 分支仅作 API < 26 兜底。
  - 单测：新增 `windowTypeUsesApplicationOverlayFromApi26`；更新 `supportThresholdMatchesMinSdkAndroid8` 与 `unsupportedEntryShowsUnsupportedStatusWithoutOpenAction`。
- 注意：任务描述中“API 26–27 用 `TYPE_PHONE`、API 28+ 用 `TYPE_APPLICATION_OVERLAY`”与 Android 实际行为不符：`TYPE_APPLICATION_OVERLAY` 自 API 26 起可用，且 targetSdk ≥ 26 时 `TYPE_PHONE` 在 Android 8.0+ 会抛 `BadTokenException`。实现保持 **API 26+ 一律 `TYPE_APPLICATION_OVERLAY`**，`TYPE_PHONE` 仅作为 API < 26 的不可达兜底。
- 自动化：`:composeApp:desktopTest --rerun-tasks --offline` **83 项全通过**；回归基础 8 项 + `--edges` 14 项通过；`:composeApp:assembleDebug --offline` 成功。
- Android 9 真机验证（HUAWEI HWI-AL00，Android 9 / API 28，新版 APK）：
  - 共享中首页“悬浮批注层”卡片显示“未开启”（非“不支持”），可见“开启悬浮批注层”按钮（`ui_android9_overlay_card.xml`、`s04_android9_overlay_card.png`）；
  - 点击开启后卡片变为“显示中”，出现“隐藏悬浮层”开关与“关闭悬浮批注层”按钮（`ui_android9_overlay_active.xml`）；
  - `dumpsys window windows`：`ty=APPLICATION_OVERLAY`、`fmt=TRANSLUCENT`、`fl=NOT_FOCUSABLE NOT_TOUCHABLE LAYOUT_IN_SCREEN LAYOUT_NO_LIMITS HARDWARE_ACCELERATED`，无 `SECURE`（`window_android9.txt`）；
  - 开启悬浮层后 `/frame.jpg` 480×960、21,985 字节、平均像素 (17.9, 19.0, 23.9) 非黑屏（`frame_android9_on.jpg`）；
  - WS 模拟浏览器绘制矩形 0.2–0.8 × 0.3–0.7、线宽 4 后：屏幕截图中悬浮层显示橙色矩形（`s05_android9_overlay_rect.png`），`/frame.jpg` 同步含该矩形（`frameSeq` 15→17，`frame_android9_rect.jpg`）；`logcat` 0 次 `FATAL EXCEPTION`。
- 文档同步：`ARCHITECTURE.md` 2.2/10.1/10.2/10.3/10.5/10.7、`DEVICE_TEST_CHECKLIST.md` 第 8 节（8.1 通用、8.2 改为 Android 8–9 恢复支持复验）与第 9 节、`UI_DESIGN.md` 2.5、`README.md` 4.1/权限表/路线图/文档索引、`WEB_DEDUP_DESIGN.md` 状态说明。
- 证据目录：`composeApp/build/verify_p32_sub0/`。
