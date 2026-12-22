package com.hpu.airboard.host

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hpu.airboard.AirBoardColors
import com.hpu.airboard.LocalCompactHome
import com.hpu.airboard.PrimaryButton
import com.hpu.airboard.SecondaryButton
import com.hpu.airboard.overlay.AndroidFloatingOverlay
import com.hpu.airboard.overlay.openOverlaySettings

/**
 * Android 首页“悬浮批注层”入口卡片（Phase 3-1）。
 *
 * 位置：首页主状态卡片下方、标注预览卡片之前（`App.kt` 中 `PlatformSharingHints` 之后）。
 * 交互原则：权限只在用户点击“去系统设置开启”后跳转系统设置，不静默申请、不自动跳转；
 * 从设置页返回时由 `MainActivity.onResume` → `AndroidFloatingOverlay.refreshPermission` 刷新授权状态。
 * 状态与文案完全由 commonMain 的 [floatingOverlayEntryUi] 计算，本文件只负责渲染与转发点击。
 * 版本支持（Phase 3-2 子批次 0 恢复）：Android 8.0（API 26，与 minSdk 一致）及以上均支持；
 * API 25 及以下（minSdk 26 后不可达）由 [floatingOverlayEntryUi] 返回“不支持”状态：不展示开启按钮。
 * 子批次 1 起悬浮层同时支持观看与本地触摸绘制（悬浮框主按钮切换“编辑（折叠）/ 观看（展开）”，组 2 竖排图标形态，组 3 增加设置弹框）。
 * 组 18：原单个“隐藏悬浮层”开关拆为两个独立开关——“隐藏悬浮批注层”（同步服务端 annotationsHidden，隐藏时
 * 悬浮层 GONE + 浏览器同步隐藏且只读）与“隐藏悬浮工具栏”（纯本地，仅移除工具栏窗口、批注层保留）；均不持久化。
 */
@Composable
actual fun PlatformFloatingOverlayEntry(isSharing: Boolean, enabled: Boolean) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val overlayState by AndroidFloatingOverlay.state.collectAsState()

    // 首次进入首页时检查悬浮窗权限（返回前台由 MainActivity.onResume 再次刷新）
    LaunchedEffect(Unit) {
        AndroidFloatingOverlay.refreshPermission(appContext)
    }

    val ui = floatingOverlayEntryUi(
        permissionGranted = overlayState.permissionGranted,
        isSharing = isSharing,
        overlayAttached = overlayState.attached,
        annotationsHidden = overlayState.annotationsHidden,
        toolbarHidden = overlayState.toolbarHidden,
        enabled = enabled,
        supported = overlayState.supported,
    )

    // 规范 2.5：状态文字 不支持 / 未授权 / 未开启 用 textMuted；显示中 success；已隐藏 warning
    val statusColor = when (ui.status) {
        FloatingOverlayEntryStatus.UNSUPPORTED -> AirBoardColors.TextMuted
        FloatingOverlayEntryStatus.NEED_PERMISSION -> AirBoardColors.TextMuted
        FloatingOverlayEntryStatus.WAITING_FOR_SHARING -> AirBoardColors.TextMuted
        FloatingOverlayEntryStatus.READY_TO_SHOW -> AirBoardColors.TextMuted
        FloatingOverlayEntryStatus.ACTIVE -> AirBoardColors.Success
        FloatingOverlayEntryStatus.HIDDEN -> AirBoardColors.Warning
    }

    val compact = LocalCompactHome.current
    val cardShape = RoundedCornerShape(20.dp)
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
                .padding(if (compact) 16.dp else 20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "悬浮批注层",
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

            Spacer(Modifier.height(10.dp))

            Text(
                text = ui.hint,
                color = AirBoardColors.TextMuted,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )

            val message = overlayState.message
            if (message != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = message,
                    color = AirBoardColors.Warning,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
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
                // 开关 1：隐藏悬浮批注层（与工具栏“隐藏批注层”按钮共用服务端 annotationsHidden，浏览器同步隐藏且只读）
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "隐藏悬浮批注层",
                            color = AirBoardColors.TextPrimary,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "开启后不显示标注：悬浮层隐藏、浏览器端同步隐藏且不可标注，标注数据保留（默认关闭）",
                            color = AirBoardColors.TextMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = overlayState.annotationsHidden,
                        onCheckedChange = { AndroidFloatingOverlay.setAnnotationsHidden(it) },
                        enabled = enabled,
                        colors = switchColors,
                    )
                }
                // 开关 2：隐藏悬浮工具栏（纯本地，仅隐藏工具栏窗口、批注层保留；不广播浏览器）
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "隐藏悬浮工具栏",
                            color = AirBoardColors.TextPrimary,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "开启后仅隐藏工具栏：标注仍显示在屏幕上，可从本开关或通知栏恢复（默认关闭）",
                            color = AirBoardColors.TextMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = overlayState.toolbarHidden,
                        onCheckedChange = { AndroidFloatingOverlay.setToolbarHidden(it) },
                        enabled = enabled,
                        colors = switchColors,
                    )
                }
            }

            // 不支持版本（API < 26，minSdk 26 下不可达，仅保留兜底）不展示开启按钮，仅保留状态与说明文案
            if (ui.status != FloatingOverlayEntryStatus.UNSUPPORTED) {
                Spacer(Modifier.height(16.dp))

                when (ui.status) {
                    FloatingOverlayEntryStatus.UNSUPPORTED -> Unit

                    FloatingOverlayEntryStatus.NEED_PERMISSION -> PrimaryButton(
                        text = ui.primaryLabel,
                        enabled = ui.primaryEnabled,
                        onClick = {
                            if (openOverlaySettings(context)) {
                                AndroidFloatingOverlay.reportMessage(null)
                            } else {
                                AndroidFloatingOverlay.reportMessage(
                                    "无法打开系统设置，请手动前往：系统设置 → 应用 → 特殊应用权限 → 显示在其他应用上层",
                                )
                            }
                        },
                    )

                    FloatingOverlayEntryStatus.ACTIVE, FloatingOverlayEntryStatus.HIDDEN -> SecondaryButton(
                        text = ui.primaryLabel,
                        enabled = ui.primaryEnabled,
                        onClick = { AndroidFloatingOverlay.hide() },
                    )

                    FloatingOverlayEntryStatus.WAITING_FOR_SHARING,
                    FloatingOverlayEntryStatus.READY_TO_SHOW -> PrimaryButton(
                        text = ui.primaryLabel,
                        enabled = ui.primaryEnabled,
                        onClick = { AndroidFloatingOverlay.show(appContext, AirBoardRuntime.controller) },
                    )
                }
            }
        }
    }
}
