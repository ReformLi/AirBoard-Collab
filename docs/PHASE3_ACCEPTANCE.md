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

---

## 8. Phase 3-2 子批次 1：悬浮层触摸绘制 + 模式切换 + 回传（2026-12-17）

### 8.1 目标与范围

- 把 Android 悬浮批注层从“观看模式”升级为“读 + 写”：用户可在悬浮层直接绘制并回传给浏览器；
- 约束：不执行 git / 打包；不引入新依赖；不修改 `web/www/index.html`；不改变既有 WS 协议消息/字段（仅补充协议说明 5.9 节）；进入/退出绘制模式必须由用户显式操作；绘制模式不拦截返回键/主页键；
- 平台差异隔离：纯逻辑与窗口策略放 `commonMain`（`FloatingOverlayDraw.kt`、`FloatingOverlayUi.kt`），触摸与视图、工具栏窗口放 `androidMain`，commonMain 不出现 `if (isAndroid)`。

### 8.2 技术选型（T1–T5）

| 编号 | 选项 | 决策 | 理由 |
| --- | --- | --- | --- |
| T1 | 工具栏窗口方案 | **(a) 独立小 `WindowManager` 窗口** | 贴右下角、`TYPE_APPLICATION_OVERLAY + FLAG_NOT_FOCUSABLE + FLAG_NOT_TOUCH_MODAL + FLAG_LAYOUT_NO_LIMITS`；用户在任何 App 上都能切换模式；与主悬浮层 `FLAG_NOT_TOUCHABLE` 解耦，绘制模式下点击工具栏不会穿透到下层 App 也不传入 `BoardOverlayView`；生命周期（附加/移除/重定位）在 `AndroidFloatingOverlay` 内集中管理，复杂度可控 |
| T2 | 工具栏内容（最小集） | 两行：模式键（编辑/完成）+ 4 工具（画笔/矩形/箭头/橡皮）；2 / 4 / 8 线宽 + 撤销 + 清空 | 遵循 `UI_DESIGN.md` 令牌（`#0E1014` 90% 透明面板、`#FF6B35` 强调色、圆角 14dp），按钮 52×44dp（满足 ≥44px 触摸目标）；**已知副作用：工具栏是独立悬浮窗口，会被采入 `/frame.jpg`，浏览器端能看到工具栏，这是方案 A 的已知表现** |
| T3 | 本地提交入口与 clientId | `AirBoardController` 新增 `submitLocalDrawStart / Move / End / Undo / Clear`，经 `Channel` 单消费者协程串行调用 `AirBoardServer` 新方法；固定 `clientId = "android-overlay"`，`strokeId = "android-overlay-<序号>"` | 原先 controller 无本地客户端入口；新入口与 WS 路径共用 `StrokeStore` 状态机与广播（`draw_relay / undo_ack / clear_ack`），不经 WS 解包；`android-overlay` 不参与 WS 会话分配，不会触发 `SUPERSEDED`；浏览器 `hello` 声明该 ID 会被重新分配随机 `c-xxxxxxxx` 防冒用；撤销只删自己最近一条已完成笔画 |
| T4 | 渲染策略 | **(a) 始终从 `StrokeStore` 渲染** | 悬浮层订阅 `controller.strokes`（30fps 节流），提交后由 `StrokeStore` 快照触发重绘；几十毫秒延迟可接受（浏览器方案 A 二次渲染约 250ms），避免乐观渲染的本地/广播去重复杂度 |
| T5 | `permission_update` 语义 | **仅作用于 WS 客户端（浏览器）；发起端本地绘制不受限** | 发起端即共享源，本地绘制是用户主动操作，不应被“禁止浏览器标注”误伤；已在 `PROTOCOL.md` 5.6 节补说明并新增 5.9 节“发起端本地提交” |

### 8.3 实现要点

- **模式切换**（`AndroidFloatingOverlay.setDrawingMode`）：不重建窗口，仅更新 `WindowManager.LayoutParams.flags` + `updateViewLayout`；观看模式 `NOT_TOUCHABLE`，绘制模式移除 `NOT_TOUCHABLE`，`FLAG_NOT_FOCUSABLE` 始终保留（不抢焦点、不拦截返回/主页）；窗口 flags 由 commonMain `floatingOverlayWindowFlags(apiLevel, drawing)` 纯函数决定；
- **触摸 → 笔画**（`BoardOverlayView.onTouchEvent`）：仅绘制模式处理；只跟踪首个 pointer（多指忽略）；`ACTION_DOWN` 归一化并 `onStrokeStart(point, tool, lineWidth)`，`ACTION_MOVE` 遍历 `event.historySize` 历史采样 + 当前点，经 `shouldAppendOverlayPoint`（最小距离 `AppConfig.MIN_POINT_DISTANCE = 0.0015`，与浏览器一致）过滤微小移动，`ACTION_UP / ACTION_POINTER_UP / ACTION_CANCEL` 结束笔画；坐标经 `normalizeOverlayPoint` 裁剪到 `[0,1]`；几何规划复用 `BoardStrokeRenderer.plan`（单点圆点、矩形最小尺寸、箭头翼长与浏览器一致）；
- **工具栏交互**（`OverlayToolbarView`）：模式键“编辑/完成”高亮切换；工具/线宽选中态 `COLOR_ACCENT_SOFT + COLOR_ACCENT`；撤销调 `submitLocalUndo()`，清空先 `finishActiveGesture()` 再 `submitLocalClear()`；面板空白区域消费触摸；
- **本地提交串行**：controller 用 `Channel.UNLIMITED` + 单消费者协程，仅在 `ServerState.Running` 时提交；server 侧在 `stateMutex` 内调用 `store` 并广播；undo 无对象时不广播；
- **生命周期**：关闭/停止共享时退出绘制模式、结束未完成手势、分离工具栏；隐藏悬浮层时工具栏一并移除、恢复时重新附加；旋转时绘制模式保持、按新屏幕尺寸重定位工具栏；
- **Android 14+ 旋转采集修复**（`ScreenCapture.android.kt`）：原 `resizeInternal()` 在同一 MediaProjection token 上再次 `createVirtualDisplay` 被系统拒绝（`Reusing token: Throw exception due to invalid projection`）并停止整个投影；改为复用现有 `VirtualDisplay`：`existingDisplay.resize(w, h, densityDpi)` + `existingDisplay.surface = newReader.surface`，再替换 reader 并关闭旧 reader。

### 8.4 自动化验证

| 项目 | 结果 |
| --- | --- |
| `:composeApp:desktopTest --rerun-tasks --offline` | **BUILD SUCCESSFUL，92 项全通过**（原 83 + 新增 9：`OverlayDrawTest` 5 项、`OverlayLocalSubmitTest` 4 项） |
| `AIRBOARD_RUN_REGRESSION=1` 回归 | 92 项通过，输出 `✓ 全部通过：8 项` 与 `✓ 全部通过：14 项` |
| `:composeApp:assembleDebug --offline` | **BUILD SUCCESSFUL**（含旋转修复重建 11,667,307 字节） |
| 新增单测覆盖 | 模式切换状态机、工具/线宽纯函数、归一化坐标裁剪、最小点距过滤、窗口 flags 绘制模式移除 `NOT_TOUCHABLE`、本地笔画写 store + 广播 WS、本地撤销只删自己、本地清空 + `clear_ack`、浏览器 hello 不能冒用 `android-overlay` |

### 8.5 Android 15 模拟器验证（MuMu，`192.168.31.57:5555`，API 35，900×1600，新版 APK）

- **窗口状态**：观看模式主悬浮层 `fl=NOT_FOCUSABLE NOT_TOUCHABLE LAYOUT_IN_SCREEN LAYOUT_NO_LIMITS HARDWARE_ACCELERATED`，工具栏窗口 `(280,1234)(595x221) fl=NOT_FOCUSABLE NOT_TOUCH_MODAL LAYOUT_IN_SCREEN LAYOUT_NO_LIMITS HARDWARE_ACCELERATED`，均为 `TYPE_APPLICATION_OVERLAY`、无 `SECURE`；点“编辑”后主悬浮层 flags 移除 `NOT_TOUCHABLE`；
- **四工具 + 广播**：WS 观察日志（`ws_observer.log`）确认画笔 `draw_relay start (android-overlay-1, tool=pen, lineWidth=4)` → 多次 move → end（rev 33）；矩形 `android-overlay-2 (rect)`、箭头 `android-overlay-3 (arrow)`、橡皮 `android-overlay-4 (eraser)` 工具字段正确；截图 `m03`–`m06` 显示四工具渲染正常；`status` 显示 `frameSeq` 更新且 `frame_pen.jpg` 含该笔画；
- **撤销 / 清空**：`undo_ack {removedStrokeId: "android-overlay-4", clientId: "android-overlay", revision: 128}`，橡皮笔画从悬浮层移除（`m07`）；`clear_ack {by: "android-overlay", revision: 129}`，全部清空（`m08`）；
- **浏览器端同步（无头 Chrome 真实页面 + CDP）**：`web_canvas_result.json` 中 canvas 橙色像素 基线 1741 → 本地画笔后 5042 → 本地撤销后 1741 → 再画 4192 → 本地清空后 0；截图 `b02` 可见浏览器页面中本地笔画与工具栏（方案 A 二次渲染）；
- **模式退出 / 触摸穿透**：点“完成”后主悬浮层恢复 `NOT_TOUCHABLE`；观看模式下点击下层首页开关成功触发“已隐藏”，工具栏一并消失，再次点击开关后恢复；
- **隐藏 / 恢复联动**：隐藏时两个窗口均不可见（`OVERLAY_WINDOWS=False`、主窗口 `vis=GONE`），恢复后两窗口 `VISIBLE` 且工具栏回原位；
- **旋转**：修复前 `user_rotation 1` 会因 `Reusing token` 停止投影；修复后横屏 `sharing=true`、`frameWidth=960, frameHeight=540`，绘制模式保持，工具栏重定位 `(980,534)(595x221)`；横屏绘制笔画显示正常；转回竖屏工具栏回 `(280,1234)(595x221)`，标注按归一化坐标适配；
- **稳定性**：`logcat` 0 次 `FATAL EXCEPTION`。

### 8.6 Android 9 真机验证（HUAWEI HWI-AL00，Android 9 / API 28，1080×2160，新版 APK）

- 开启悬浮层：工具栏 `(156,1614)(887x329)`、主悬浮层 `fl=NOT_FOCUSABLE NOT_TOUCHABLE ...` 均 `TYPE_APPLICATION_OVERLAY` 无 `SECURE`（`h01_android9_viewing.png`）；
- 点“编辑”（258,1704）后主悬浮层移除 `NOT_TOUCHABLE`；画笔滑动（250,700→800,1050）后截屏可见橙色笔画与高亮“完成/画笔”（`h02_android9_pen_stroke.png`）；`/frame.jpg`（`frame_huawei_pen2.jpg`，43,258B，`frameSeq=10`）含该笔画与工具栏；
- 点“完成”退出绘制模式，flags 恢复含 `NOT_TOUCHABLE`（`window_huawei_viewing2.txt`）；`logcat` 0 次 `FATAL EXCEPTION`；未发现 Android 9 兼容问题。

### 8.7 证据与文档

- 证据目录：`composeApp/build/verify_p32_sub1/`（窗口 dumpsys、UI dump、截图、WS 观察日志、`/frame.jpg`、无头 Chrome canvas 校验结果、Android 9 证据）；
- 文档同步：`protocol/PROTOCOL.md`（5.6 补 bullet + 新增 5.9 节，无消息/字段变更）、`docs/ARCHITECTURE.md`（10.2 触摸/焦点行 + 新增第 12 节）、`docs/UI_DESIGN.md`（2.5 文案 + 新增 2.6 工具栏规范）、`docs/DEVICE_TEST_CHECKLIST.md`（第 8 节前置 + 第 9 节单测数 + 新增第 10 节 16 项验收）、`README.md`（4.1 / 权限表 / 路线图 / 文档索引）；
- 已知副作用：工具栏为独立悬浮窗口会被采入 `/frame.jpg`（方案 A 已知表现）；`FLAG_NOT_FOCUSABLE` 在部分系统上会使悬浮窗 alpha 被限制为 0.8（MuMu Android 15 观察到，不影响功能）。

## 9. Phase 3-3：PC 桌面透明置顶批注层（2026-12-17）

### 9.1 目标与范围

- PC 发起端在“当前屏幕之上”显示全透明置顶批注层，实时渲染浏览器 / Android 回传标注，并支持鼠标绘制回传；
- 约束：不执行 git / 打包命令；不修改 `protocol/` 语义（5.9 本地提交语义已适用）；不引入新依赖（无 JNA）；不修改 Android 端代码；平台差异用 `desktopMain` actual 隔离；置顶层必须由用户点击“开启置顶批注层”后才出现。

### 9.2 技术选型与关键决策

| 编号 | 选项 | 决策 | 理由 |
| --- | --- | --- | --- |
| T1 | 置顶窗口技术 | **AWT `JWindow`**（per-pixel 透明 + 自绘 `JPanel`），不用 Compose 透明 `Window` | Compose 1.7.3 在 Windows 会把面板背景设为 `Color(0,0,0,1)` 且 `isOpaque=true`（`Utils.desktop.kt`），**主动阻止**透明像素点击穿透；AWT 分层窗口 `alpha=0` 像素不参与命中，实测可穿透 |
| T2 | 点击穿透方案 | **(a)+(e)**：观看模式背景 alpha=0（透明区穿透）、绘制模式 alpha=1（视觉全透明但整窗命中） | 无需 JNA；Windows 实测三项均成立；macOS/Linux 预期穿透不可用，按 13.3 降级；JNA 方案（b）列为后续可选增强，本批不引入 |
| T3 | 工具栏 | **AWT 自绘独立 `JWindow`**，复用 `UI_DESIGN.md` 2.6 规范 | 与置顶层同一套技术，避免 Compose 透明窗口限制；视觉与 Android 完全一致（292×108、52×44、圆角 14/10、`#0E1014` 90%、`accentSoft` 选中、实心 `accent` 完成） |
| T4 | clientId | 新增 `desktop-overlay` / `desktop-overlay-` 前缀；`submitLocalDraw*` 增加 `clientId` 参数（默认 `android-overlay`） | 与 Android 悬浮层隔离，撤销归属清晰；Android 现有调用零改动；`hello` 对两个本地 ID 均做冒用防护 |
| T5 | 渲染策略 | 订阅 `controller.strokes` 快照，30fps 节流；离屏 ARGB 图层 + `AlphaComposite.Clear` 实现橡皮擦 | 与 Android 一致（无本地乐观图层），橡皮擦只擦标注层、不擦穿下层画面；绘制模式下被擦区域仍保持 alpha=1 可命中 |

### 9.3 调研探针结论（实施前）

环境：Windows 11 Home China（build 26300），JDK 17.0.1（Gradle `JAVA_HOME`）/ JDK 21.0.6，屏幕 1707×1067 逻辑像素 @1.5x。

| 探针 | 结论 |
| --- | --- |
| `GraphicsDevice.isWindowTranslucencySupported(PERPIXEL_TRANSPARENT / TRANSLUCENT / PERPIXEL_TRANSLUCENT)` | 三项均为 `true`；`JWindow.setBackground(Color(0,0,0,0))` 成功 |
| 透明 | 置顶层覆盖纯蓝窗口，中心像素 `rgba(0,0,255,255)`（透出下层），笔画像素 `rgba(255,107,53,255)` |
| 置顶 | 另一窗口 `toFront()` 后置顶层笔画仍在最上；`isAlwaysOnTop=true` |
| 观看模式穿透 | 点击透明区域 → 下层窗口收到；点击笔画像素 → 置顶层收到；`focusableWindowState=false/true` 结果一致 |
| 绘制模式全屏命中 | 背景 alpha=1 时点击/拖拽整窗命中（`pressCount=1, dragMoveCount=11`）；截图像素 `rgba(0,0,253,255)`，肉眼无差 |
| 全屏透明层绘制成本 | 1707×1067 / 50 条 ≈ 11.6ms/帧；2560×1600 / 80 条 ≈ 19.2ms/帧（30fps 预算 33.3ms） |

> 探针程序为临时验证（`%TEMP%\airboard-overlay-probe\`），未提交仓库。

### 9.4 自动化验证

| 项目 | 结果 |
| --- | --- |
| `:composeApp:desktopTest --rerun-tasks --offline` | **BUILD SUCCESSFUL，107 项全通过**（原 92 + 新增 15：`DesktopOverlayUiTest` 11 项、`DesktopOverlayLocalSubmitTest` 4 项） |
| `AIRBOARD_RUN_REGRESSION=1`（`--no-daemon`） | 通过，输出 `✓ 全部通过：8 项` 与 `✓ 全部通过：14 项` |
| `:composeApp:assembleDebug --offline` | **BUILD SUCCESSFUL**（Android 端未受影响） |
| 新增覆盖 | 入口状态机与穿透文案、观看/绘制背景 alpha、Windows 专属穿透判断、多屏负坐标 bounds/非法尺寸、工具栏位置、`desktop-overlay` 本地 start/move/end + 广播、双端撤销隔离、清空 `by`、hello 不能冒用 `desktop-overlay` |

### 9.5 Windows 实机验证（`:composeApp:run`，JDK 17.0.1）

- **共享与入口**：点击「开始共享」后端口 8080、配对码 `093660`、在线 0 台；“置顶批注层”卡片“未开启”，「开启置顶批注层」在共享前禁用（未主动点击前不创建窗口）；
- **透明置顶**：点击开启后无黑底/遮罩，仅右下角出现工具栏（面板 292×108 逻辑像素，圆角与颜色符合 2.6）；切换到 IDE 等其他窗口后置顶层仍在其上；Alt+Tab/任务栏无置顶窗口；
- **浏览器标注叠加**：WS 客户端画矩形（0.15,0.2 → 0.55,0.55）→ 屏幕出现橙色描边矩形，位置与归一化坐标一致，叠加在 IDE 窗口之上；
- **绘制模式**：点“编辑”（按钮变为实心“完成”）后鼠标拖拽（400,700 → 800,760）连续绘制；WS 观察日志收到 `draw_relay start/move×25/end`，`clientId="desktop-overlay"`、`strokeId="desktop-overlay-1"`；点“完成”后拖拽不再产生笔画（穿透恢复）；
- **`/frame.jpg`（方案 A）**：960×600 帧内采样到笔画橙色像素（画笔处 77 px、矩形上边 136 px），背景区域无橙色；
- **撤销 / 清空**：工具栏“撤销” → `undo_ack removed=desktop-overlay-1 clientId=desktop-overlay`，屏幕上只剩浏览器矩形；“清空” → `clear_ack by=desktop-overlay`，屏幕标注全部消失；
- **隐藏 / 恢复**：打开“隐藏置顶批注层” → 标注与工具栏同时消失、卡片“已隐藏”；关闭开关 → 标注与工具栏立即恢复（卡片“显示中”）；
- **停止共享**：点击「停止共享」→ 置顶窗口与工具栏自动移除，卡片回到“未开启”（按钮禁用），`/status` 连接拒绝，无残留窗口；
- **穿透**：观看模式下置顶层显示时，点击首页卡片开关/按钮可正常响应（点击落到下层应用）；
- **稳定性**：全程 0 崩溃、0 异常弹窗。

### 9.6 平台差异与未实测项

- **macOS / Linux 未实测**（验证机为 Windows）：按 `isWindowTranslucencySupported(PERPIXEL_TRANSLUCENT)` 做透明能力检测；不支持的平台（无合成器/headless）进入 `UNSUPPORTED`，不创建窗口；
- macOS / Linux 预期透明与置顶可用、透明区域点击穿透不可用（窗口矩形命中）；UI 已内置降级文案“当前系统不支持透明区域点击穿透，需要操作下层应用时请先隐藏置顶批注层”，并保留隐藏/关闭兜底；
- 置顶对全屏独占游戏、UAC 安全桌面不生效；部分 Linux WM 可能忽略置顶 hint（无法可靠检测，文档标注）。

### 9.7 文档同步

- `docs/ARCHITECTURE.md`：新增第 13 节（技术选型、穿透机制与实测数值、三平台降级、坐标/多屏、生命周期、clientId、渲染性能、已知限制、测试）；
- `docs/UI_DESIGN.md`：新增 2.7（PC 入口卡片状态表 + 工具栏复用 2.6 说明）；
- `docs/DEVICE_TEST_CHECKLIST.md`：新增第 11 节 PC 置顶批注层验收 14 项（标注 Windows 已实测项与 macOS/Linux 未实测项）；
- `README.md`：路线图 Phase 3-3 标记为已实现（Windows 完整、macOS/Linux 部分能力降级）；
- `protocol/PROTOCOL.md` 未修改（本地提交语义沿用 5.9，协议版本保持 1）。
