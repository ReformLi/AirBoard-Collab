package com.hpu.airboard.host

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hpu.airboard.AirBoardColors
import com.hpu.airboard.DesktopGuidance
import com.hpu.airboard.DesktopOs
import com.hpu.airboard.LocalCompactHome
import com.hpu.airboard.PrimaryButton
import com.hpu.airboard.SecondaryButton
import com.hpu.airboard.focusRing
import com.hpu.airboard.overlay.DesktopFloatingOverlay
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.round

// ---------------------------------------------------------------------------
// 纯函数 / 状态机（desktopTest 直接覆盖，不依赖 Compose 运行时）
// ---------------------------------------------------------------------------

/** 把屏幕缩放比格式化为 `1x` / `1.5x` / `2x`（最多保留 2 位小数并去掉多余的 0）。 */
internal fun formatScreenScale(scale: Double): String {
    val rounded = round(scale * 100.0) / 100.0
    val text = if (rounded == rounded.toLong().toDouble()) {
        rounded.toLong().toString()
    } else {
        rounded.toString().trimEnd('0').trimEnd('.')
    }
    return "${text}x"
}

/**
 * 屏幕下拉选项文案：`屏幕 N（主屏 / 1920×1080 @2x）`；非主屏省略 `主屏 / `。
 * 宽高使用 `DesktopScreenInfo.bounds` 的逻辑尺寸，缩放比来自屏幕 `defaultTransform`。
 */
internal fun formatScreenOption(index: Int, screen: DesktopScreenInfo): String {
    val role = if (screen.isPrimary) "主屏 / " else ""
    return "屏幕 ${index + 1}（$role${screen.bounds.width}×${screen.bounds.height} @${formatScreenScale(screen.scaleX)}）"
}

/** 屏幕选择下拉是否可交互：共享中、启动/停止中或无屏幕时禁用。 */
internal fun screenSelectorEnabled(isSharing: Boolean, enabled: Boolean, screenCount: Int): Boolean =
    enabled && !isSharing && screenCount > 0

/** 屏幕选择下拉下方的提示：共享中显示“共享中不能切换屏幕，请先停止共享”，其余为 null。 */
internal fun screenSelectorHint(isSharing: Boolean): String? =
    if (isSharing) DesktopGuidance.SWITCH_SCREEN_WHILE_SHARING else null

/** 进程内一次性提示记忆（不持久化；仅 Windows 防火墙提示使用）。 */
internal object DesktopHintMemory {
    private val firewallShown = AtomicBoolean(false)

    /** 首次调用返回 true，之后返回 false（进程内只显示一次）。 */
    fun tryConsumeFirewallHint(): Boolean = firewallShown.compareAndSet(false, true)
}

/**
 * Windows 防火墙提示的一次性状态机：
 * 仅 Windows 且进程内首次“共享成功”时展示一次，用户点击“知道了”后关闭，再次共享不再展示。
 */
internal class FirewallHintState(
    private val os: DesktopOs,
    private val consumeOnce: () -> Boolean,
) {
    var visible: Boolean = false
        private set

    /** 收到共享成功状态时调用；返回本次是否首次触发显示。 */
    fun onSharingStarted(): Boolean {
        if (os != DesktopOs.WINDOWS || visible) return false
        if (!consumeOnce()) return false
        visible = true
        return true
    }

    fun dismiss() {
        visible = false
    }
}

// ---------------------------------------------------------------------------
// Compose UI（仅 desktopMain；commonMain 只通过 expect 调用）
// ---------------------------------------------------------------------------

@Composable
actual fun PlatformScreenSelector(isSharing: Boolean, enabled: Boolean) {
    val host = rememberSharingHost() as? DesktopSharingHost ?: return
    val screens = remember { host.listScreens() }
    if (screens.isEmpty()) return

    var selectedId by remember {
        mutableStateOf(
            host.selectedScreen?.id
                ?: screens.firstOrNull { it.isPrimary }?.id
                ?: screens.first().id,
        )
    }
    var expanded by remember { mutableStateOf(false) }
    var failureNotice by remember { mutableStateOf<String?>(null) }
    val interactive = screenSelectorEnabled(isSharing, enabled, screens.size)
    val selectedIndex = screens.indexOfFirst { it.id == selectedId }.let { if (it >= 0) it else 0 }
    val selectedScreen = screens[selectedIndex]
    val selectorShape = RoundedCornerShape(12.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
    ) {
        Text(
            text = "共享屏幕",
            color = AirBoardColors.TextMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
        )

        Spacer(Modifier.height(8.dp))

        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(selectorShape)
                    .background(AirBoardColors.SurfaceRaised)
                    .border(
                        width = 1.dp,
                        color = if (interactive) AirBoardColors.BorderStrong else AirBoardColors.Border,
                        shape = selectorShape,
                    )
                    .clickable(enabled = interactive) { expanded = true }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatScreenOption(selectedIndex, selectedScreen),
                    modifier = Modifier.weight(1f),
                    color = if (interactive) AirBoardColors.TextPrimary else AirBoardColors.TextMuted,
                    // body 角色：15 / 22 / 400（规范 1.2）
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Normal,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (expanded && interactive) "▴" else "▾",
                    color = AirBoardColors.TextMuted,
                    fontSize = 12.sp,
                )
            }

            DropdownMenu(
                expanded = expanded && interactive,
                onDismissRequest = { expanded = false },
                shape = RoundedCornerShape(12.dp),
                containerColor = AirBoardColors.SurfaceRaised,
            ) {
                screens.forEachIndexed { index, screen ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = formatScreenOption(index, screen),
                                color = if (screen.id == selectedId) {
                                    AirBoardColors.Accent
                                } else {
                                    AirBoardColors.TextPrimary
                                },
                                // body 角色：15 / 22（规范 1.2）
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                            )
                        },
                        onClick = {
                            expanded = false
                            when (val result = host.chooseScreen(screen.id)) {
                                is ScreenChoiceResult.Success -> {
                                    selectedId = result.screen.id
                                    failureNotice = null
                                }
                                is ScreenChoiceResult.Failure -> {
                                    failureNotice = result.reason
                                }
                            }
                        },
                    )
                }
            }
        }

        val hint = screenSelectorHint(isSharing)
        if (hint != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = hint,
                color = AirBoardColors.Warning,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }

        val notice = failureNotice
        if (notice != null) {
            Spacer(Modifier.height(8.dp))
            NoticeRow(text = notice, onDismiss = { failureNotice = null })
        }
    }
}

@Composable
actual fun PlatformSharingHints(isSharing: Boolean) {
    val os = remember { DesktopOs.current }
    val firewallGate = remember {
        FirewallHintState(os) { DesktopHintMemory.tryConsumeFirewallHint() }
    }
    var showFirewallHint by remember { mutableStateOf(false) }

    LaunchedEffect(isSharing, os) {
        if (isSharing && os == DesktopOs.WINDOWS) {
            if (firewallGate.onSharingStarted()) showFirewallHint = true
        }
    }

    if (os == DesktopOs.MACOS && !isSharing) {
        HintCard(
            text = DesktopGuidance.MACOS_SCREEN_RECORDING_HINT,
            modifier = Modifier.padding(bottom = 12.dp),
        )
    }

    if (showFirewallHint && firewallGate.visible) {
        HintCard(
            text = DesktopGuidance.WINDOWS_FIREWALL_HINT,
            actionLabel = "知道了",
            onAction = {
                firewallGate.dismiss()
                showFirewallHint = false
            },
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun HintCard(
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AirBoardColors.SurfaceRaised)
            .border(1.dp, AirBoardColors.Border, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            color = AirBoardColors.TextMuted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.width(8.dp))
            // 触摸目标 48×48dp（规范 4 节），视觉仍为小号文字按钮
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .focusRing(cornerRadius = 8.dp)
                    .clickable(role = Role.Button, onClick = onAction),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = actionLabel,
                    color = AirBoardColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun NoticeRow(text: String, onDismiss: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AirBoardColors.Warning.copy(alpha = 0.12f))
            .border(1.dp, AirBoardColors.Warning.copy(alpha = 0.35f), shape)
            .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            color = AirBoardColors.TextPrimary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        Spacer(Modifier.width(8.dp))
        // 触摸目标 48×48dp（规范 4 节），视觉仍为小号文字按钮
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .focusRing(cornerRadius = 8.dp)
                .clickable(role = Role.Button, onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "关闭",
                color = AirBoardColors.Accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * Desktop 首页“置顶批注层”入口卡片（Phase 3-3）。
 *
 * 位置与 Android 悬浮批注层入口一致（首页主状态卡片下方、标注预览卡片之前）。
 * PC 没有 `SYSTEM_ALERT_WINDOW` 权限环节：透明能力由 `DesktopFloatingOverlay.refreshSupport()`
 * 检测（`perPixelTranslucency` + 实际设置透明背景），不支持时只展示“不支持”说明。
 * 状态与文案由 desktopMain 纯函数 [desktopOverlayEntryUi] 计算，本文件只负责渲染与转发点击。
 */
@Composable
actual fun PlatformFloatingOverlayEntry(isSharing: Boolean, enabled: Boolean) {
    val host = rememberSharingHost() as? DesktopSharingHost ?: return
    val overlayState by DesktopFloatingOverlay.state.collectAsState()

    LaunchedEffect(Unit) {
        DesktopFloatingOverlay.refreshSupport()
    }

    val ui = desktopOverlayEntryUi(
        supported = overlayState.supported,
        isSharing = isSharing,
        overlayAttached = overlayState.attached,
        annotationsHidden = overlayState.annotationsHidden,
        toolbarHidden = overlayState.toolbarHidden,
        enabled = enabled,
        passThroughSupported = desktopOverlayTransparentPassThroughSupported(DesktopOs.current),
    )

    val statusColor = when (ui.status) {
        DesktopOverlayEntryStatus.UNSUPPORTED -> AirBoardColors.TextMuted
        DesktopOverlayEntryStatus.WAITING_FOR_SHARING -> AirBoardColors.TextMuted
        DesktopOverlayEntryStatus.READY_TO_SHOW -> AirBoardColors.TextMuted
        DesktopOverlayEntryStatus.ACTIVE -> AirBoardColors.Success
        DesktopOverlayEntryStatus.HIDDEN -> AirBoardColors.Warning
    }

    val compact = LocalCompactHome.current
    val cardShape = RoundedCornerShape(20.dp)
    // ACTIVE / HIDDEN 态说明压缩为单行：宽屏双栏右栏空间有限，避免长说明把下方二维码卡片挤到窗口底边。
    // 完整语义仍由 desktopOverlayEntryUi 维护（desktopTest 覆盖），此处仅决定渲染的短文案。
    val compactActiveHint = ui.status == DesktopOverlayEntryStatus.ACTIVE ||
        ui.status == DesktopOverlayEntryStatus.HIDDEN
    val displayHint = if (!compactActiveHint) {
        ui.hint
    } else if (overlayState.annotationsHidden && overlayState.toolbarHidden) {
        "批注层与工具栏均已隐藏，可从下方开关恢复或关闭"
    } else if (overlayState.annotationsHidden) {
        "批注层已隐藏，浏览器同步只读；可从下方开关恢复"
    } else if (overlayState.toolbarHidden) {
        "批注层已显示，可点右下角工具栏编辑/观看；工具栏已隐藏"
    } else {
        "置顶批注层已显示，可点右下角工具栏编辑/观看"
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 卡片阴影 0 8px 24px rgba(0,0,0,0.28)（规范 1.4）
                .shadow(
                    elevation = 12.dp,
                    shape = cardShape,
                    ambientColor = Color.Black.copy(alpha = 0.28f),
                    spotColor = Color.Black.copy(alpha = 0.28f),
                )
                .clip(cardShape)
                .background(AirBoardColors.Surface)
                .border(1.dp, AirBoardColors.Border, cardShape)
                .padding(if (compact) 12.dp else 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "置顶批注层",
                    color = AirBoardColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = ui.statusLabel,
                    color = statusColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Spacer(Modifier.height(8.dp))

            Text(
                text = displayHint,
                color = AirBoardColors.TextMuted,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                maxLines = if (compactActiveHint) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )

            val message = overlayState.message
            if (message != null) {
                Spacer(Modifier.height(8.dp))
                // P8：错误提示行提供「关闭」入口（≥ 48×48dp 触摸目标，accent 文字），点击清除提示
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = message,
                        modifier = Modifier.weight(1f),
                        color = AirBoardColors.Warning,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .focusRing(cornerRadius = 8.dp)
                            .clickable(role = Role.Button) { DesktopFloatingOverlay.clearMessage() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "关闭",
                            color = AirBoardColors.Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            if (ui.hideToggleVisible) {
                val switchColors = SwitchDefaults.colors(
                    checkedThumbColor = AirBoardColors.OnAccent,
                    checkedTrackColor = AirBoardColors.Accent,
                    checkedBorderColor = AirBoardColors.Accent,
                    uncheckedThumbColor = AirBoardColors.TextMuted,
                    uncheckedTrackColor = AirBoardColors.SurfaceRaised,
                    uncheckedBorderColor = AirBoardColors.BorderStrong,
                    disabledCheckedThumbColor = AirBoardColors.OnAccent.copy(alpha = 0.5f),
                    disabledCheckedTrackColor = AirBoardColors.Accent.copy(alpha = 0.4f),
                    disabledCheckedBorderColor = Color.Transparent,
                    disabledUncheckedThumbColor = AirBoardColors.TextMuted.copy(alpha = 0.5f),
                    disabledUncheckedTrackColor = AirBoardColors.SurfaceRaised,
                    disabledUncheckedBorderColor = AirBoardColors.Border,
                )
                // 组 18：两个独立开关（与 Android 组 2 结构一致，均不持久化）；双栏压缩为同一行水平排布、省略长副文案
                // 开关 1：隐藏批注层（与工具栏“隐藏批注层”按钮共用 controller.annotationsHidden，广播浏览器）
                // 开关 2：隐藏工具栏（纯本地状态，仅隐藏工具栏窗口、批注层保留；不广播浏览器）
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "隐藏批注层",
                            modifier = Modifier.weight(1f),
                            color = AirBoardColors.TextPrimary,
                            fontSize = 13.sp,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(4.dp))
                        Switch(
                            checked = overlayState.annotationsHidden,
                            onCheckedChange = { DesktopFloatingOverlay.setAnnotationsHidden(it) },
                            enabled = enabled,
                            colors = switchColors,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "隐藏工具栏",
                            modifier = Modifier.weight(1f),
                            color = AirBoardColors.TextPrimary,
                            fontSize = 13.sp,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(4.dp))
                        Switch(
                            checked = overlayState.toolbarHidden,
                            onCheckedChange = { DesktopFloatingOverlay.setToolbarHidden(it) },
                            enabled = enabled,
                            colors = switchColors,
                        )
                    }
                }
            }

            // 不支持透明置顶窗口的系统不展示开启按钮，仅保留状态与说明文案
            if (ui.status != DesktopOverlayEntryStatus.UNSUPPORTED) {
                Spacer(Modifier.height(if (ui.hideToggleVisible) 8.dp else 12.dp))

                when (ui.status) {
                    DesktopOverlayEntryStatus.UNSUPPORTED -> Unit

                    DesktopOverlayEntryStatus.ACTIVE, DesktopOverlayEntryStatus.HIDDEN -> SecondaryButton(
                        text = ui.primaryLabel,
                        enabled = ui.primaryEnabled,
                        onClick = {
                            DesktopFloatingOverlay.clearMessage()
                            DesktopFloatingOverlay.hide()
                        },
                    )

                    DesktopOverlayEntryStatus.WAITING_FOR_SHARING,
                    DesktopOverlayEntryStatus.READY_TO_SHOW -> PrimaryButton(
                        text = ui.primaryLabel,
                        enabled = ui.primaryEnabled,
                        onClick = {
                            DesktopFloatingOverlay.show(AirBoardRuntime.controller, host.selectedScreen)
                        },
                    )
                }
            }
        }
    }
}
