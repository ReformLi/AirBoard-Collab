package com.hpu.airboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.host.AirBoardController
import com.hpu.airboard.host.AirBoardRuntime
import com.hpu.airboard.host.AirBoardUiState
import com.hpu.airboard.host.PlatformScreenSelector
import com.hpu.airboard.host.PlatformSharingHints
import com.hpu.airboard.host.rememberSharingHost
import com.hpu.airboard.platform.createLocalNetworkInfo
import com.hpu.airboard.platform.platformName
import com.hpu.airboard.protocol.Stroke as BoardStroke
import com.hpu.airboard.protocol.Tool
import com.hpu.airboard.server.ServerState
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 设计令牌（与 docs/UI_DESIGN.md 第 1 节保持一致）。 */
object AirBoardColors {
    val Background = Color(0xFF0E1014)
    val Surface = Color(0xFF171A21)
    val SurfaceRaised = Color(0xFF1F232C)
    val Border = Color(0xFF2A2F3A)
    val BorderStrong = Color(0xFF3A4150)
    val TextPrimary = Color(0xFFF5F7FA)
    val TextMuted = Color(0xFF9AA3B2)
    val Accent = Color(0xFFFF6B35)
    val AccentSoft = Color(0x24FF6B35)
    val OnAccent = Color(0xFF1A0F0A)
    val Success = Color(0xFF34C77B)
    val Warning = Color(0xFFF5B942)
    val Danger = Color(0xFFF2555A)
    val Info = Color(0xFF5CA8FF)
}

@Composable
fun AirBoardTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AirBoardColors.Accent,
            onPrimary = AirBoardColors.OnAccent,
            background = AirBoardColors.Background,
            onBackground = AirBoardColors.TextPrimary,
            surface = AirBoardColors.Surface,
            onSurface = AirBoardColors.TextPrimary,
            outline = AirBoardColors.Border,
            error = AirBoardColors.Danger,
        ),
        content = content,
    )
}

private const val FIELD_URL = "url"
private const val FIELD_CODE = "code"
private const val COPY_FEEDBACK_MS = 1800L
private const val COPY_ERROR_FEEDBACK_MS = 2400L

/**
 * 跨平台首页。
 *
 * - 绑定 [AirBoardController] 聚合状态：IP、实际端口、配对码、在线客户端数、服务状态；
 * - “开始共享”接入平台授权（Android 为 MediaProjection 前台服务流程，Desktop 为直接采集）；
 * - 一键复制访问地址与配对码；
 * - “浏览器标注”开关经服务端广播 permission_update；
 * - 内嵌 Canvas 实时渲染浏览器标注（与 `web/www/index.html` 使用同一归一化坐标与线宽缩放规则）。
 */
@Composable
fun App(controller: AirBoardController = AirBoardRuntime.controller) {
    AirBoardTheme {
        val host = rememberSharingHost()
        val uiState by controller.ui.collectAsState()
        val strokeSnapshot by controller.strokes.collectAsState()
        val networkInfo = remember { createLocalNetworkInfo() }
        val localIp = remember(networkInfo) { networkInfo.primaryIpv4Address() }

        val clipboard = LocalClipboardManager.current
        var copiedField by remember { mutableStateOf<String?>(null) }
        var copyFailed by remember { mutableStateOf(false) }

        LaunchedEffect(copiedField) {
            val field = copiedField ?: return@LaunchedEffect
            delay(COPY_FEEDBACK_MS)
            if (copiedField == field) copiedField = null
        }
        LaunchedEffect(copyFailed) {
            if (!copyFailed) return@LaunchedEffect
            delay(COPY_ERROR_FEEDBACK_MS)
            copyFailed = false
        }

        val isRunning = uiState.serverState is ServerState.Running
        val sharePort = uiState.status.port.takeIf { it > 0 } ?: AppConfig.DEFAULT_PORT
        val shareHost = uiState.status.addresses.firstOrNull() ?: localIp
        val shareUrl = "http://${shareHost ?: "127.0.0.1"}:$sharePort"
        val pairingCode = uiState.session?.pairingCode

        val copyText: (String, String) -> Unit = { field, text ->
            runCatching {
                clipboard.setText(AnnotatedString(text))
            }.onSuccess {
                copyFailed = false
                copiedField = field
            }.onFailure {
                copiedField = null
                copyFailed = true
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AirBoardColors.Background)
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 24.dp),
            ) {
                BrandRow()

                Spacer(Modifier.height(24.dp))

                Text(
                    text = "同屏批注",
                    color = AirBoardColors.TextPrimary,
                    fontSize = 32.sp,
                    lineHeight = 38.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = AppConfig.APP_SLOGAN,
                    color = AirBoardColors.TextMuted,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                )

                Spacer(Modifier.height(24.dp))

                // 平台差异 UI：Desktop 显示屏幕选择下拉，Android 为空实现
                PlatformScreenSelector(
                    isSharing = isRunning,
                    enabled = !uiState.busy,
                )

                StatusCard(
                    uiState = uiState,
                    localIp = localIp,
                    shareHost = shareHost,
                    sharePort = sharePort,
                    shareUrl = shareUrl,
                    pairingCode = pairingCode,
                    copiedField = copiedField,
                    copyFailed = copyFailed,
                    onCopy = copyText,
                    onStartSharing = { controller.startSharing(host) },
                    onStopSharing = { controller.stopSharing(host) },
                    onAllowAnnotationChange = { controller.setAllowAnnotation(it) },
                    onDismissNotice = { controller.dismissNotice() },
                )

                Spacer(Modifier.height(16.dp))

                // 平台差异提示：Desktop 显示 macOS 权限引导与 Windows 首次共享防火墙提示，Android 为空实现
                PlatformSharingHints(isSharing = isRunning)

                AnnotationPreviewCard(
                    strokes = strokeSnapshot,
                    frameWidth = uiState.status.frameWidth,
                    frameHeight = uiState.status.frameHeight,
                )

                Spacer(Modifier.height(20.dp))

                Text(
                    text = "让同伴连接同一 Wi-Fi，在浏览器访问上方地址并输入配对码即可观看与批注；画面和标注只在局域网内传输。",
                    color = AirBoardColors.TextMuted,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )

                Spacer(Modifier.height(20.dp))

                Text(
                    text = "AirBoard v${AppConfig.APP_VERSION} · 纯局域网 · 不经过公网服务器",
                    modifier = Modifier.fillMaxWidth(),
                    color = AirBoardColors.TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun BrandRow() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(AirBoardColors.Accent),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = AppConfig.APP_NAME,
            color = AirBoardColors.TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.4.sp,
        )
        Spacer(Modifier.weight(1f))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(AirBoardColors.Surface)
                .border(1.dp, AirBoardColors.Border, RoundedCornerShape(999.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(
                text = platformName,
                color = AirBoardColors.TextMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun StatusCard(
    uiState: AirBoardUiState,
    localIp: String?,
    shareHost: String?,
    sharePort: Int,
    shareUrl: String,
    pairingCode: String?,
    copiedField: String?,
    copyFailed: Boolean,
    onCopy: (field: String, text: String) -> Unit,
    onStartSharing: () -> Unit,
    onStopSharing: () -> Unit,
    onAllowAnnotationChange: (Boolean) -> Unit,
    onDismissNotice: () -> Unit,
) {
    val isRunning = uiState.serverState is ServerState.Running
    val isStopping = uiState.serverState is ServerState.Stopping ||
        (uiState.busy && uiState.serverState is ServerState.Running)
    val badge = statusBadgeOf(uiState)

    // 地址行：共享中且有地址 → 显示“IP:端口/主机名”；启动失败 → “—”；其余 → 本机 IP:首选端口
    val addressValue: String
    val addressCopyable: Boolean
    val addressCopyText: String
    when {
        isRunning && shareHost != null -> {
            addressValue = shareUrl.removePrefix("http://")
            addressCopyable = true
            addressCopyText = shareUrl
        }
        uiState.serverState is ServerState.Error && !uiState.busy -> {
            addressValue = "—"
            addressCopyable = false
            addressCopyText = ""
        }
        localIp != null -> {
            addressValue = "$localIp:$sharePort"
            addressCopyable = true
            addressCopyText = shareUrl
        }
        else -> {
            addressValue = "未获取到局域网 IP"
            addressCopyable = false
            addressCopyText = ""
        }
    }

    val cardShape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(AirBoardColors.Surface)
            .border(1.dp, AirBoardColors.Border, cardShape)
            .padding(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "共享状态",
                color = AirBoardColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            StatusPill(label = badge.first, dotColor = badge.second)
        }

        Spacer(Modifier.height(20.dp))

        InfoRow(
            label = "局域网地址",
            value = addressValue,
            valueColor = when {
                addressValue == "—" || addressValue == "未获取到局域网 IP" -> AirBoardColors.Warning
                isRunning -> AirBoardColors.TextPrimary
                else -> AirBoardColors.TextPrimary
            },
            monospace = true,
            trailing = if (addressCopyable) {
                {
                    CopyChip(
                        label = if (copiedField == FIELD_URL) "已复制" else "复制",
                        active = copiedField == FIELD_URL,
                        onClick = { onCopy(FIELD_URL, addressCopyText) },
                    )
                }
            } else {
                null
            },
        )
        RowDivider()
        InfoRow(
            label = "端口",
            value = sharePort.toString(),
            monospace = true,
        )
        RowDivider()
        InfoRow(
            label = "配对码",
            value = pairingCode ?: "------",
            valueColor = if (pairingCode != null) AirBoardColors.TextPrimary else AirBoardColors.TextMuted,
            monospace = true,
            large = true,
            trailing = if (pairingCode != null) {
                {
                    CopyChip(
                        label = if (copiedField == FIELD_CODE) "已复制" else "复制",
                        active = copiedField == FIELD_CODE,
                        onClick = { onCopy(FIELD_CODE, pairingCode) },
                    )
                }
            } else {
                null
            },
        )
        RowDivider()
        InfoRow(
            label = "在线客户端",
            value = "${if (isRunning) uiState.status.clients else 0} 台",
            valueColor = if (isRunning && uiState.status.clients > 0) AirBoardColors.Success else AirBoardColors.TextPrimary,
        )
        RowDivider()
        InfoRow(
            label = "浏览器标注",
            value = when {
                !isRunning -> "共享开始后可用"
                uiState.status.allowAnnotation -> "已允许"
                else -> "已禁止"
            },
            valueColor = when {
                !isRunning -> AirBoardColors.TextMuted
                uiState.status.allowAnnotation -> AirBoardColors.Success
                else -> AirBoardColors.Warning
            },
            trailing = {
                Switch(
                    checked = isRunning && uiState.status.allowAnnotation,
                    onCheckedChange = onAllowAnnotationChange,
                    enabled = isRunning && !uiState.busy,
                    colors = SwitchDefaults.colors(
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
                    ),
                )
            },
        )

        Spacer(Modifier.height(20.dp))

        when {
            isRunning -> SecondaryButton(
                text = if (isStopping) "正在停止…" else "停止共享",
                enabled = !uiState.busy,
                onClick = onStopSharing,
            )
            isStopping -> PrimaryButton(text = "正在停止…", enabled = false, onClick = {})
            uiState.busy || uiState.serverState is ServerState.Starting -> PrimaryButton(
                text = "正在启动…",
                enabled = false,
                onClick = {},
            )
            uiState.serverState is ServerState.Error -> PrimaryButton(
                text = "重新开始共享",
                enabled = true,
                onClick = onStartSharing,
            )
            else -> PrimaryButton(
                text = "开始共享",
                enabled = true,
                onClick = onStartSharing,
            )
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = statusCaptionOf(uiState),
            modifier = Modifier.fillMaxWidth(),
            color = if (uiState.serverState is ServerState.Error) AirBoardColors.Danger else AirBoardColors.TextMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            textAlign = TextAlign.Center,
        )

        if (copyFailed) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "复制失败，请手动记录上方信息",
                modifier = Modifier.fillMaxWidth(),
                color = AirBoardColors.Danger,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
            )
        }

        val notice = uiState.notice
        if (notice != null) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(AirBoardColors.AccentSoft)
                    .border(1.dp, AirBoardColors.Accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = notice,
                    modifier = Modifier.weight(1f),
                    color = AirBoardColors.TextPrimary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "关闭",
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDismissNotice)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    color = AirBoardColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

private fun statusBadgeOf(uiState: AirBoardUiState): Pair<String, Color> = when {
    uiState.serverState is ServerState.Running -> "共享中" to AirBoardColors.Success
    uiState.serverState is ServerState.Stopping -> "停止中" to AirBoardColors.Info
    uiState.serverState is ServerState.Starting -> "启动中" to AirBoardColors.Info
    uiState.serverState is ServerState.Error -> "启动失败" to AirBoardColors.Danger
    uiState.busy -> "启动中" to AirBoardColors.Info
    else -> "未共享" to AirBoardColors.TextMuted
}

private fun statusCaptionOf(uiState: AirBoardUiState): String = when {
    uiState.serverState is ServerState.Running -> "共享中：同伴可在浏览器打开上方地址并输入配对码；画面只在本局域网内传输。"
    uiState.serverState is ServerState.Stopping -> "正在停止共享…"
    uiState.busy || uiState.serverState is ServerState.Starting -> "正在请求录屏授权并启动本地服务…"
    uiState.serverState is ServerState.Error -> "启动失败：${(uiState.serverState as ServerState.Error).message}"
    else -> "点击后由系统弹窗请求录屏授权，同意后才会开始采集并启动本地服务。"
}

@Composable
private fun StatusPill(label: String, dotColor: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(AirBoardColors.SurfaceRaised)
            .border(1.dp, AirBoardColors.Border, RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(dotColor),
        )
        Text(
            text = label,
            color = AirBoardColors.TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun CopyChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (active) AirBoardColors.Success.copy(alpha = 0.18f) else AirBoardColors.SurfaceRaised)
            .border(
                width = 1.dp,
                color = if (active) AirBoardColors.Success.copy(alpha = 0.45f) else AirBoardColors.Border,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = if (active) AirBoardColors.Success else AirBoardColors.Accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    valueColor: Color = AirBoardColors.TextPrimary,
    monospace: Boolean = false,
    large: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = AirBoardColors.TextMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            color = valueColor,
            fontSize = if (large) 26.sp else 15.sp,
            lineHeight = if (large) 32.sp else 22.sp,
            fontWeight = if (large) FontWeight.Bold else FontWeight.Medium,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
            letterSpacing = if (large) 4.sp else 0.sp,
            textAlign = TextAlign.End,
        )
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
private fun RowDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .height(1.dp)
            .background(AirBoardColors.Border),
    )
}

@Composable
private fun PrimaryButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = AirBoardColors.Accent,
            contentColor = AirBoardColors.OnAccent,
            disabledContainerColor = AirBoardColors.Accent.copy(alpha = 0.35f),
            disabledContentColor = AirBoardColors.OnAccent.copy(alpha = 0.7f),
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
            disabledElevation = 0.dp,
        ),
        contentPadding = PaddingValues(horizontal = 20.dp),
    ) {
        Text(
            text = text,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SecondaryButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(shape)
            .background(AirBoardColors.SurfaceRaised)
            .border(1.dp, AirBoardColors.BorderStrong, shape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) AirBoardColors.TextPrimary else AirBoardColors.TextMuted,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun previewAspectRatio(frameWidth: Int, frameHeight: Int): Float {
    if (frameWidth <= 0 || frameHeight <= 0) return 16f / 9f
    return (frameWidth.toFloat() / frameHeight.toFloat()).coerceIn(0.4f, 3.5f)
}

@Composable
private fun AnnotationPreviewCard(
    strokes: StrokeSnapshot,
    frameWidth: Int,
    frameHeight: Int,
) {
    val cardShape = RoundedCornerShape(20.dp)
    val boardShape = RoundedCornerShape(12.dp)
    val aspectRatio = previewAspectRatio(frameWidth, frameHeight)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(AirBoardColors.Surface)
            .border(1.dp, AirBoardColors.Border, cardShape)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "标注预览",
                color = AirBoardColors.TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "${strokes.strokes.size} 笔",
                color = AirBoardColors.TextMuted,
                fontSize = 12.sp,
            )
        }

        Spacer(Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspectRatio)
                .clip(boardShape)
                .background(Color(0xFF0A0C10))
                .border(1.dp, AirBoardColors.Border, boardShape),
        ) {
            if (strokes.strokes.isEmpty()) {
                Text(
                    text = "浏览器端绘制的标注将实时显示在这里",
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 16.dp),
                    color = AirBoardColors.TextMuted,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
            }
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    // 离屏合成层：让 eraser 的 BlendMode.Clear 只擦除标注层，不擦穿卡片背景
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
            ) {
                val boardWidth = size.width
                val boardHeight = size.height
                if (boardWidth <= 0f || boardHeight <= 0f) return@Canvas
                val scale = max(boardWidth, boardHeight) / AppConfig.WIDTH_REFERENCE_LONG_EDGE.toFloat()
                for (stroke in strokes.strokes) {
                    drawBoardStroke(stroke, boardWidth, boardHeight, scale)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Text(
            text = "与浏览器端使用同一套归一化坐标与线宽缩放规则（pen / rect / arrow / eraser）。",
            color = AirBoardColors.TextMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}

/**
 * 单条笔画的 Canvas 绘制，语义对齐 `web/www/index.html` 的 `drawSingleStroke`：
 * - 坐标：point.x/point.y ∈ [0,1] 相对显示区宽高；
 * - 线宽：`max(1, lineWidth × (eraser ? 2 : 1) × scale)`，`scale = max(W,H) / 960`；
 * - pen/eraser：折线（圆角/圆头），单点或所有点重合时画半径 width/2 的圆点；
 * - rect：以首尾点为对角线的描边矩形，宽或高 ≥ 0.5px 才绘制；
 * - arrow：主线 + 两条与主线夹角 30° 的翼，翼长 `min(length×0.6, max(4×lineWidth,12)×scale)`，length ≥ 0.5px 才绘制；
 * - eraser：使用 `BlendMode.Clear`（依赖外层离屏合成层只擦标注）。
 */
private fun DrawScope.drawBoardStroke(
    stroke: BoardStroke,
    boardWidth: Float,
    boardHeight: Float,
    scale: Float,
) {
    val points = stroke.points
    if (points.isEmpty()) return
    val isEraser = stroke.tool == Tool.ERASER
    val referenceWidth = stroke.lineWidth * (if (isEraser) AppConfig.ERASER_WIDTH_MULTIPLIER else 1)
    val width = max(1f, referenceWidth * scale)
    val color = if (isEraser) Color.Black else AirBoardColors.Accent
    val blend = if (isEraser) BlendMode.Clear else BlendMode.SrcOver
    val strokeStyle = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)

    when (stroke.tool) {
        Tool.RECT -> {
            val a = points.first()
            val b = points.last()
            val x = min(a.x, b.x) * boardWidth
            val y = min(a.y, b.y) * boardHeight
            val w = kotlin.math.abs(b.x - a.x) * boardWidth
            val h = kotlin.math.abs(b.y - a.y) * boardHeight
            if (w >= 0.5f || h >= 0.5f) {
                drawRect(
                    color = color,
                    topLeft = Offset(x, y),
                    size = Size(w, h),
                    style = strokeStyle,
                    blendMode = blend,
                )
            }
        }

        Tool.ARROW -> {
            val a = points.first()
            val b = points.last()
            val x0 = a.x * boardWidth
            val y0 = a.y * boardHeight
            val x1 = b.x * boardWidth
            val y1 = b.y * boardHeight
            val length = hypot(x1 - x0, y1 - y0)
            if (length >= 0.5f) {
                val angle = atan2(y1 - y0, x1 - x0)
                val headLength = min(length * 0.6f, max(4f * stroke.lineWidth, 12f) * scale)
                val mainPath = Path().apply {
                    moveTo(x0, y0)
                    lineTo(x1, y1)
                }
                drawPath(path = mainPath, color = color, style = strokeStyle, blendMode = blend)

                val wingSpread = (PI / 6.0).toFloat()
                val headPath = Path().apply {
                    for (sign in floatArrayOf(-1f, 1f)) {
                        val wingAngle = angle + sign * wingSpread
                        moveTo(x1, y1)
                        lineTo(x1 - headLength * cos(wingAngle), y1 - headLength * sin(wingAngle))
                    }
                }
                drawPath(path = headPath, color = color, style = strokeStyle, blendMode = blend)
            }
        }

        Tool.PEN, Tool.ERASER -> {
            val first = points.first()
            val collapsed = points.all { it == first }
            if (points.size == 1 || collapsed) {
                drawCircle(
                    color = color,
                    radius = width / 2f,
                    center = Offset(first.x * boardWidth, first.y * boardHeight),
                    blendMode = blend,
                )
            } else {
                val path = Path().apply {
                    moveTo(first.x * boardWidth, first.y * boardHeight)
                    for (i in 1 until points.size) {
                        val p = points[i]
                        lineTo(p.x * boardWidth, p.y * boardHeight)
                    }
                }
                drawPath(path = path, color = color, style = strokeStyle, blendMode = blend)
            }
        }
    }
}
