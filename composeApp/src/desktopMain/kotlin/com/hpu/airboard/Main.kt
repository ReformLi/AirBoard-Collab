package com.hpu.airboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.hpu.airboard.host.AirBoardRuntime
import com.hpu.airboard.icon.DesktopAirBoardIcon
import com.hpu.airboard.host.rememberSharingHost
import com.hpu.airboard.server.ServerState
import com.hpu.airboard.tray.CloseChoice
import com.hpu.airboard.tray.DesktopTrayController
import com.hpu.airboard.tray.closeDialogChoices
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Dimension
import java.awt.Frame

/** 桌面端托盘“停止共享”后在窗口内展示的临时提示时长（与浏览器 Toast 节奏一致）。 */
private const val DESKTOP_NOTICE_MS = 2400L

/**
 * Desktop JVM 入口（Phase 2 发起端）。
 * 与 Android 共用 commonMain 的 App() 与全部协议/状态机代码。
 *
 * 窗口关闭与托盘策略（批次 3）：
 * - 未共享时关闭：不弹窗，直接退出；
 * - 共享中关闭：托盘可用时弹出三选项（最小化到托盘 / 停止共享并退出 / 取消），
 *   托盘不可用时退化为两选项（停止共享并退出 / 取消）；
 * - 托盘菜单：显示主窗口 / 停止共享（仅共享中可用）/ 退出；双击托盘图标等同“显示主窗口”；
 * - 最小化到托盘仅隐藏窗口（`ComposeWindow.isVisible = false`），`AirBoardRuntime` 与本地服务继续运行；
 *   退出需通过托盘“退出”或关窗选“停止共享并退出”。
 */
fun main() = application {
    // 宽屏双栏布局（规范 4 节断点 600dp）：初始 840×680dp（实测 840 宽 ACTIVE 态一屏放下的紧凑尺寸）
    val windowState = rememberWindowState(width = 840.dp, height = 680.dp)
    val controller = AirBoardRuntime.controller
    val host = rememberSharingHost()
    val uiState by controller.ui.collectAsState()
    val scope = rememberCoroutineScope()

    var mainWindow by remember { mutableStateOf<ComposeWindow?>(null) }
    var showCloseDialog by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var desktopNotice by remember { mutableStateOf<String?>(null) }
    val tray = remember { DesktopTrayController() }
    var trayAvailable by remember { mutableStateOf(false) }

    val sharingActive = uiState.serverState is ServerState.Running ||
        uiState.serverState is ServerState.Starting ||
        uiState.busy

    /** 供一次性注册的回调读取“此刻”的共享状态，避免捕获初始组合的旧值。 */
    fun isSharingNow(): Boolean {
        val current = controller.ui.value
        return current.serverState is ServerState.Running ||
            current.serverState is ServerState.Starting ||
            current.busy
    }

    LaunchedEffect(desktopNotice) {
        val current = desktopNotice ?: return@LaunchedEffect
        delay(DESKTOP_NOTICE_MS)
        if (desktopNotice == current) desktopNotice = null
    }

    val showMainWindow: () -> Unit = {
        val window = mainWindow
        if (window != null) {
            if (!window.isVisible) window.isVisible = true
            val state = window.extendedState
            if (state and Frame.ICONIFIED != 0) {
                window.extendedState = state and Frame.ICONIFIED.inv()
            }
            window.toFront()
            window.requestFocus()
        }
    }

    val stopSharingAndExit: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                // 若启动流程尚未结束，先等待 busy 解除，避免 stopSharing 被提前忽略
                withTimeoutOrNull(3000L) {
                    controller.ui.first { !it.busy }
                }
                controller.stopSharing(host)
                withTimeoutOrNull(5000L) {
                    controller.ui.first {
                        it.serverState is ServerState.Stopped && !it.busy
                    }
                }
                closing = false
                showCloseDialog = false
                tray.uninstall()
                exitApplication()
            }
        }
    }

    val stopSharingAndShowWindow: () -> Unit = {
        scope.launch {
            withTimeoutOrNull(3000L) {
                controller.ui.first { !it.busy }
            }
            controller.stopSharing(host)
            withTimeoutOrNull(5000L) {
                controller.ui.first {
                    it.serverState is ServerState.Stopped && !it.busy
                }
            }
            showMainWindow()
            desktopNotice = "已停止共享"
        }
    }

    DisposableEffect(Unit) {
        trayAvailable = tray.install(
            onShowWindow = { showMainWindow() },
            onStopSharing = {
                if (isSharingNow()) stopSharingAndShowWindow() else showMainWindow()
            },
            onExit = {
                if (isSharingNow()) {
                    stopSharingAndExit()
                } else {
                    tray.uninstall()
                    exitApplication()
                }
            },
        )
        onDispose { tray.uninstall() }
    }

    LaunchedEffect(sharingActive, uiState.status.port) {
        tray.updateSharing(sharingActive)
        val port = uiState.status.port
        tray.updateTooltip(
            if (sharingActive && port > 0) "AirBoard 正在共享（端口 $port）" else "AirBoard 同屏批注",
        )
    }

    // 窗口标题栏 / 任务栏图标：与托盘、打包图标共用同一绘制函数（对齐 Android 启动器图标）
    val windowIcon = remember { BitmapPainter(DesktopAirBoardIcon.draw(64).toComposeImageBitmap()) }
    Window(
        onCloseRequest = {
            if (sharingActive) {
                showCloseDialog = true
            } else {
                tray.uninstall()
                exitApplication()
            }
        },
        state = windowState,
        title = "AirBoard 同屏批注",
        icon = windowIcon,
    ) {
        // 规范 4 节断点表：Desktop 最小 760×580dp（> 600dp 断点，始终双栏；保证左栏状态卡片
        // 在共享态完整可见，右栏在 760px 宽下由内部滚动兜底）；
        // ComposeWindow 的窗口尺寸/最小尺寸单位与 Dp 状态一致（不能按 density 预乘，
        // 否则最小尺寸会被放大为 760*density dp，反把初始窗口顶大）。
        val minimumSizePx = Dimension(760, 580)
        DisposableEffect(window, minimumSizePx) {
            mainWindow = window
            window.minimumSize = minimumSizePx
            onDispose {
                if (mainWindow === window) mainWindow = null
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            App()

            // 桌面端专用临时提示（例如托盘“停止共享”后自动恢复窗口时展示）
            val notice = desktopNotice
            if (notice != null) {
                AirBoardTheme {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = 28.dp),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        val shape = RoundedCornerShape(12.dp)
                        Box(
                            modifier = Modifier
                                .clip(shape)
                                .background(AirBoardColors.SurfaceRaised)
                                .border(1.dp, AirBoardColors.Border, shape)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = notice,
                                color = AirBoardColors.TextPrimary,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }
            }
        }

        if (showCloseDialog) {
            val choices = closeDialogChoices(trayAvailable)
            AirBoardTheme {
                AlertDialog(
                    onDismissRequest = { if (!closing) showCloseDialog = false },
                    // 规范 2.4：关窗确认对话框 radiusLg 16px（Material3 默认 28dp）
                    shape = RoundedCornerShape(16.dp),
                    containerColor = AirBoardColors.Surface,
                    titleContentColor = AirBoardColors.TextPrimary,
                    textContentColor = AirBoardColors.TextMuted,
                    title = {
                        Text(
                            text = "正在共享屏幕",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    text = {
                        Text(
                            text = if (CloseChoice.MINIMIZE_TO_TRAY in choices) {
                                "关闭窗口时可以选择：最小化到托盘（共享继续运行）、停止共享并退出，或取消。"
                            } else {
                                "关闭窗口将停止共享，确定退出？"
                            },
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                    },
                    confirmButton = {
                        Row {
                            if (CloseChoice.MINIMIZE_TO_TRAY in choices) {
                                DialogAction(
                                    text = "最小化到托盘",
                                    color = AirBoardColors.Accent,
                                    enabled = !closing,
                                    onClick = {
                                        showCloseDialog = false
                                        mainWindow?.isVisible = false
                                    },
                                )
                            }
                            DialogAction(
                                text = if (closing) "正在停止…" else "停止共享并退出",
                                color = AirBoardColors.Danger,
                                enabled = !closing,
                                onClick = stopSharingAndExit,
                            )
                        }
                    },
                    dismissButton = {
                        DialogAction(
                            text = "取消",
                            color = AirBoardColors.TextPrimary,
                            enabled = !closing,
                            onClick = { showCloseDialog = false },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun DialogAction(
    text: String,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 触摸目标 ≥ 48×48dp（规范 4 节），视觉仍为紧凑文字按钮
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .focusRing(cornerRadius = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) color else color.copy(alpha = 0.45f),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
