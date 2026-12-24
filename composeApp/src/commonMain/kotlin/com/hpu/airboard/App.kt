package com.hpu.airboard

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.host.AirBoardController
import com.hpu.airboard.host.AirBoardRuntime
import com.hpu.airboard.host.AirBoardUiState
import com.hpu.airboard.host.PlatformFloatingOverlayEntry
import com.hpu.airboard.host.PlatformScreenSelector
import com.hpu.airboard.host.PlatformSharingHints
import com.hpu.airboard.host.PairingQrCodeImage
import com.hpu.airboard.host.pairingQrContent
import com.hpu.airboard.host.rememberSharingHost
import com.hpu.airboard.platform.createLocalNetworkInfo
import com.hpu.airboard.platform.platformName
import com.hpu.airboard.server.ServerState
import kotlinx.coroutines.delay
import kotlin.math.max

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
    val AccentPressed = Color(0xFFE85A24)
    val AccentSoft = Color(0x24FF6B35)
    val OnAccent = Color(0xFF1A0F0A)
    val Success = Color(0xFF34C77B)
    val Warning = Color(0xFFF5B942)
    val Danger = Color(0xFFF2555A)
    val Info = Color(0xFF5CA8FF)
    val Overlay = Color(0xD1080A0E)

    /** 1.5 Primary 悬停色（规范 1.5 按钮表，非 1.1 令牌）。 */
    val AccentHover = Color(0xFFFF7D4D)

    /** 1.5 Primary 禁用底色（规范 1.5 按钮表：禁用 `#4A3A33` + 文字 45% 透明度）。 */
    val PrimaryDisabled = Color(0xFF4A3A33)

    /** 1.5 Secondary 悬停底色（规范 1.5 按钮表：悬停底色 `#262B36`）。 */
    val SecondaryHover = Color(0xFF262B36)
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

/** 复制成功后按钮图标恢复为常态的时长（规范 2.2：2 秒后恢复）。 */
private const val COPY_FEEDBACK_MS = 2000L

/** Toast 自动消失时长（规范 3.5 / 5 表 Toast：2.4s）。 */
private const val TOAST_MS = 2400L

/** 错误 Toast 停留时长（规范 5 表 Toast 错误列：3.2s）。 */
private const val TOAST_ERROR_MS = 3200L

/** 窄屏布局（消费端宽度 < 480dp，规范 4 节断点表）：卡片内边距 16dp、标题 26sp。 */
internal val LocalCompactHome = compositionLocalOf { false }

/** 宽屏双栏断点（规范 4 节）：可用宽度 ≥ 600dp 时启用左状态 / 右引导双栏；Android 手机与普通小窗口均 < 600dp。 */
private val WIDE_LAYOUT_MIN_WIDTH = 600.dp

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
        var toast by remember { mutableStateOf<AppToast?>(null) }

        LaunchedEffect(copiedField) {
            val field = copiedField ?: return@LaunchedEffect
            delay(COPY_FEEDBACK_MS)
            if (copiedField == field) copiedField = null
        }
        LaunchedEffect(toast) {
            val current = toast ?: return@LaunchedEffect
            delay(if (current.isError) TOAST_ERROR_MS else TOAST_MS)
            if (toast == current) toast = null
        }

        val isRunning = uiState.serverState is ServerState.Running
        val sharePort = uiState.status.port.takeIf { it > 0 } ?: AppConfig.DEFAULT_PORT
        val shareHost = uiState.status.addresses.firstOrNull() ?: localIp
        val shareUrl = "http://${shareHost ?: "127.0.0.1"}:$sharePort/"
        val pairingCode = uiState.session?.pairingCode

        val copyText: (String, String) -> Unit = { field, text ->
            runCatching {
                clipboard.setText(AnnotatedString(text))
            }.onSuccess {
                copiedField = field
                toast = AppToast(
                    text = if (field == FIELD_CODE) "配对码已复制" else "地址已复制",
                    isError = false,
                )
            }.onFailure {
                copiedField = null
                toast = AppToast(text = "复制失败，请手动记录", isError = true)
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(AirBoardColors.Background)
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.TopCenter,
        ) {
            val narrow = maxWidth < 480.dp
            val wide = maxWidth >= WIDE_LAYOUT_MIN_WIDTH
            CompositionLocalProvider(LocalCompactHome provides narrow) {
                if (wide) {
                    WideHomeLayout(
                        uiState = uiState,
                        localIp = localIp,
                        shareHost = shareHost,
                        sharePort = sharePort,
                        shareUrl = shareUrl,
                        pairingCode = pairingCode,
                        copiedField = copiedField,
                        onCopy = copyText,
                        onStartSharing = { controller.startSharing(host) },
                        onStopSharing = { controller.stopSharing(host) },
                        onAllowAnnotationChange = { controller.setAllowAnnotation(it) },
                        onDismissNotice = { controller.dismissNotice() },
                        strokes = strokeSnapshot,
                    )
                } else {
                // 单列布局（Android 手机、< 600dp 小窗口）：与宽屏改造前完全一致
                Column(
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        // 顶部留白收紧（含系统状态栏后 Android 约 44dp、桌面 20dp）；窄屏标题 26sp（规范 4 节断点表）
                        .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 24.dp),
                ) {
                    AppTitleRow()

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = AppConfig.APP_SLOGAN,
                        color = AirBoardColors.TextMuted,
                        // label 角色：13 / 18 / 400，轻于标题不抢视觉焦点
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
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
                        onCopy = copyText,
                        onStartSharing = { controller.startSharing(host) },
                        onStopSharing = { controller.stopSharing(host) },
                        onAllowAnnotationChange = { controller.setAllowAnnotation(it) },
                        onDismissNotice = { controller.dismissNotice() },
                    )

                    Spacer(Modifier.height(16.dp))

                    // 平台差异提示：Desktop 显示 macOS 权限引导与 Windows 首次共享防火墙提示，Android 为空实现
                    PlatformSharingHints(isSharing = isRunning)

                    // 平台差异入口：Android 显示“悬浮批注层”卡片（权限引导 / 开启 / 隐藏 / 关闭），Desktop 为空实现
                    PlatformFloatingOverlayEntry(isSharing = isRunning, enabled = !uiState.busy)

                    // 卡片之间间距 12–16（规范 1.3）
                    Spacer(Modifier.height(16.dp))

                    AnnotationPreviewCard(
                        strokes = strokeSnapshot,
                        frameWidth = uiState.status.frameWidth,
                        frameHeight = uiState.status.frameHeight,
                    )

                    Spacer(Modifier.height(20.dp))

                    // 引导文案（规范 2.1 / 2.2）：空闲显示三步引导；启动中与停止中隐藏；共享中改为“让同伴访问 …”
                    sharingGuideOf(uiState)?.let { guide ->
                        Text(
                            text = guide,
                            color = AirBoardColors.TextMuted,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                        )
                    }

                    Spacer(Modifier.height(20.dp))

                    Text(
                        text = "$platformName · v${AppConfig.APP_VERSION} · 纯局域网 · 不经过公网服务器",
                        modifier = Modifier.fillMaxWidth(),
                        color = AirBoardColors.TextMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                    )
                }
                }

                // Toast（规范 5 表 Toast）：底部居中、surfaceRaised + 1px 边框 + radiusPill
                toast?.let { current ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 28.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(AirBoardColors.SurfaceRaised)
                            .border(1.dp, AirBoardColors.BorderStrong, RoundedCornerShape(999.dp))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (current.isError) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(AirBoardColors.Danger),
                                )
                            }
                            Text(
                                text = current.text,
                                color = AirBoardColors.TextPrimary,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 宽屏双栏首页（可用宽度 ≥ [WIDE_LAYOUT_MIN_WIDTH]，Desktop 默认 / 平板横屏）。
 *
 * 顶部品牌行跨两栏；左栏主状态卡片（约 40%），右栏承载引导区（约 60%，滚动兜底）。
 * 二维码在右栏常驻：未共享时显示占位，共享中显示可扫二维码，切换不引起布局跳动。
 * 状态绑定与单列布局完全一致，仅作布局重排。
 */
@Composable
private fun WideHomeLayout(
    uiState: AirBoardUiState,
    localIp: String?,
    shareHost: String?,
    sharePort: Int,
    shareUrl: String,
    pairingCode: String?,
    copiedField: String?,
    onCopy: (String, String) -> Unit,
    onStartSharing: () -> Unit,
    onStopSharing: () -> Unit,
    onAllowAnnotationChange: (Boolean) -> Unit,
    onDismissNotice: () -> Unit,
    strokes: StrokeSnapshot,
) {
    val isRunning = uiState.serverState is ServerState.Running
    val qrAvailable = isRunning && pairingCode != null && shareHost != null
    val qrContent = pairingQrContent(shareHost ?: "127.0.0.1", sharePort, pairingCode ?: "------")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 8.dp),
    ) {
        // 顶部品牌行跨全宽
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                AppTitleRow()
                Spacer(Modifier.height(4.dp))
                Text(
                    text = AppConfig.APP_SLOGAN,
                    color = AirBoardColors.TextMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
            Spacer(Modifier.width(16.dp))
            Text(
                text = "$platformName · v${AppConfig.APP_VERSION} · 纯局域网 · 不经过公网服务器",
                color = AirBoardColors.TextMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.End,
            )
        }

        // 品牌行以下为剩余高度：双栏内容块紧接品牌行顶部对齐（去掉标题与内容间的大空隙），
        // 上下留白由收紧后的窗口高度自然消减；两栏自身顶部对齐、不强行拉满高度，
        // 内容超出时仅右栏内部滚动兜底。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.Top,
            ) {
                // 左栏约 40%（状态卡片内容少，收窄后 URL 字号自动降档仍完整单行），按内容自然高度，不滚动
                Column(modifier = Modifier.weight(40f)) {
                    StatusCard(
                        uiState = uiState,
                        localIp = localIp,
                        shareHost = shareHost,
                        sharePort = sharePort,
                        shareUrl = shareUrl,
                        pairingCode = pairingCode,
                        copiedField = copiedField,
                        onCopy = onCopy,
                        onStartSharing = onStartSharing,
                        onStopSharing = onStopSharing,
                        onAllowAnnotationChange = onAllowAnnotationChange,
                        onDismissNotice = onDismissNotice,
                        showQrChip = false,
                        wide = true,
                    )
                }

                // 右栏（约 60%）：内容密集，按内容自然高度，内容多时内部滚动兜底
                Column(modifier = Modifier.weight(60f)) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        PlatformScreenSelector(isSharing = isRunning, enabled = !uiState.busy)
                        PlatformSharingHints(isSharing = isRunning)
                        PlatformFloatingOverlayEntry(isSharing = isRunning, enabled = !uiState.busy)

                        Spacer(Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            PairingQrCard(
                                modifier = Modifier.width(200.dp),
                                available = qrAvailable,
                                content = qrContent,
                                caption = if (qrAvailable) "配对码 $pairingCode" else "共享后可扫码配对",
                            )
                            AnnotationPreviewCard(
                                modifier = Modifier.weight(1f),
                                strokes = strokes,
                                frameWidth = uiState.status.frameWidth,
                                frameHeight = uiState.status.frameHeight,
                                wide = true,
                            )
                        }

                        Spacer(Modifier.height(8.dp))

                        sharingGuideOf(uiState)?.let { guide ->
                            Text(
                                text = guide,
                                color = AirBoardColors.TextMuted,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 宽屏右栏常驻二维码卡片：固定尺寸保证空闲 → 共享切换无布局跳动。 */
@Composable
private fun PairingQrCard(
    modifier: Modifier = Modifier,
    available: Boolean,
    content: String,
    caption: String,
) {
    val cardShape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .shadow(
                elevation = 12.dp,
                shape = cardShape,
                ambientColor = Color.Black.copy(alpha = 0.28f),
                spotColor = Color.Black.copy(alpha = 0.28f),
            )
            .clip(cardShape)
            .background(AirBoardColors.Surface)
            .border(1.dp, AirBoardColors.Border, cardShape)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "扫码配对",
            color = AirBoardColors.TextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .size(112.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (available) Color.White else AirBoardColors.SurfaceRaised),
            contentAlignment = Alignment.Center,
        ) {
            if (available) {
                PairingQrCodeImage(content = content, size = 112.dp)
            } else {
                Text(
                    text = "开始共享后生成",
                    color = AirBoardColors.TextMuted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = caption,
            color = AirBoardColors.TextMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun AppTitleRow() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                // 状态点与 title 字阶匹配，避免喧宾夺主
                .size(8.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(AirBoardColors.Accent),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = AirBoardColors.TextPrimary)) {
                    append(AppConfig.APP_NAME)
                }
                // 橙色短横与左侧状态点呼应，形成统一的品牌标题
                withStyle(SpanStyle(color = AirBoardColors.Accent)) {
                    append(" - ")
                }
                withStyle(SpanStyle(color = AirBoardColors.TextPrimary)) {
                    append(AppConfig.APP_NAME_ZH)
                }
            },
            // title 角色：20 / 26 / 600（规范 1.2），比 15sp 副标题略突出但不突兀
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
    onCopy: (field: String, text: String) -> Unit,
    onStartSharing: () -> Unit,
    onStopSharing: () -> Unit,
    onAllowAnnotationChange: (Boolean) -> Unit,
    onDismissNotice: () -> Unit,
    /** 宽屏双栏时二维码在右栏常驻，隐藏地址行的二维码芯片与弹窗；单列保持原样。 */
    showQrChip: Boolean = true,
    /** 宽屏双栏压缩卡片纵向留白（内边距 16dp、分隔行 8dp），适配 680dp / 最小 580dp 窗口高度。 */
    wide: Boolean = false,
) {
    val isRunning = uiState.serverState is ServerState.Running
    val isStopping = uiState.serverState is ServerState.Stopping ||
        (uiState.busy && uiState.serverState is ServerState.Running)
    val badge = statusBadgeOf(uiState)

    // 二维码入口仅共享中且配对码就绪时出现；可见性为进程内状态，不持久化（组 19）
    var qrDialogVisible by remember { mutableStateOf(false) }
    LaunchedEffect(isRunning) { if (!isRunning) qrDialogVisible = false }
    val qrAvailable = isRunning && pairingCode != null && shareHost != null
    val qrContent = pairingQrContent(shareHost ?: "127.0.0.1", sharePort, pairingCode ?: "------")

    // 地址行：共享中且有地址 → 显示完整 URL（http://IP:端口/）；启动失败 → “—”；其余 → 本机完整 URL
    val addressValue: String
    val addressCopyable: Boolean
    when {
        isRunning && shareHost != null -> {
            addressValue = shareUrl
            addressCopyable = true
        }
        uiState.serverState is ServerState.Error && !uiState.busy -> {
            addressValue = "—"
            addressCopyable = false
        }
        localIp != null -> {
            addressValue = "http://$localIp:$sharePort/"
            addressCopyable = true
        }
        else -> {
            addressValue = "未获取到局域网 IP"
            addressCopyable = false
        }
    }

    val compact = LocalCompactHome.current
    val cardShape = RoundedCornerShape(20.dp)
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
            .padding(if (compact || wide) 16.dp else 20.dp),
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
            StatusPill(
                label = badge.first,
                statusColor = badge.second,
                // 规范 2.2 状态徽标：共享中绿点带 8px 光晕；启动中蓝点 + 旋转指示
                glow = badge.first == "共享中",
                spinning = badge.first == "启动中",
            )
        }

        // 分区标题与内容间距 12（规范 1.3）
        Spacer(Modifier.height(if (wide) 8.dp else 12.dp))

        AddressRow(
            label = "局域网地址",
            value = addressValue,
            isUrl = addressCopyable,
            highlighted = isRunning && shareHost != null,
            wide = wide,
            trailing = if (addressCopyable) {
                {
                    // 两个同尺寸芯片并列，行高由 48dp 触摸目标决定：二维码按钮出现/消失不改卡片高度
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showQrChip && qrAvailable) {
                            CopyChip(
                                label = "二维码",
                                active = qrDialogVisible,
                                showCheck = false,
                                onClick = { qrDialogVisible = !qrDialogVisible },
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        CopyChip(
                            label = "复制",
                            active = copiedField == FIELD_URL,
                            onClick = { onCopy(FIELD_URL, addressValue) },
                        )
                    }
                }
            } else {
                null
            },
        )
        RowDivider(wide = wide)
        InfoRow(
            label = "端口",
            value = sharePort.toString(),
            valueColor = if (isRunning) AirBoardColors.TextPrimary else AirBoardColors.TextMuted,
            monospace = true,
        )
        RowDivider(wide = wide)
        InfoRow(
            label = "配对码",
            value = pairingCode ?: "------",
            valueColor = if (pairingCode != null) AirBoardColors.TextPrimary else AirBoardColors.TextMuted,
            monospace = true,
            large = true,
            trailing = if (pairingCode != null) {
                {
                    CopyChip(
                        label = "复制",
                        active = copiedField == FIELD_CODE,
                        onClick = { onCopy(FIELD_CODE, pairingCode) },
                    )
                }
            } else {
                null
            },
        )
        RowDivider(wide = wide)
        InfoRow(
            label = "在线客户端",
            value = "${if (isRunning) uiState.status.clients else 0} 台",
            valueColor = if (isRunning && uiState.status.clients > 0) AirBoardColors.Success else AirBoardColors.TextPrimary,
            // 数字等宽，避免变化时推动布局（规范 1.2）
            monospace = true,
        )
        RowDivider(wide = wide)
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

        Spacer(Modifier.height(if (wide) 12.dp else 20.dp))

        when {
            isRunning -> SecondaryButton(
                text = if (isStopping) "正在停止…" else "停止共享",
                enabled = !uiState.busy,
                loading = isStopping,
                onClick = onStopSharing,
            )
            isStopping -> PrimaryButton(text = "正在停止…", enabled = false, loading = true, onClick = {})
            uiState.busy || uiState.serverState is ServerState.Starting -> PrimaryButton(
                text = "正在启动…",
                enabled = false,
                loading = true,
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

        Spacer(Modifier.height(if (wide) 8.dp else 12.dp))

        val failure = uiState.serverState as? ServerState.Error
        if (failure != null) {
            // 规范 5 表 StatusCard 错误条：danger 左侧 3px 竖线 + 文案 + 重试按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .heightIn(min = 20.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(AirBoardColors.Danger),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = failureTextOf(failure),
                    modifier = Modifier.weight(1f),
                    color = AirBoardColors.Danger,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .focusRing(cornerRadius = 8.dp)
                        .clickable(role = Role.Button, onClick = onStartSharing),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "重试",
                        color = AirBoardColors.Accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        } else {
            Text(
                text = statusCaptionOf(uiState),
                modifier = Modifier.fillMaxWidth(),
                color = AirBoardColors.TextMuted,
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
                    .background(AirBoardColors.Warning.copy(alpha = 0.12f))
                    .border(1.dp, AirBoardColors.Warning.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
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
                // 触摸目标 48×48dp（规范 4 节），视觉仍为小号文字按钮
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .focusRing(cornerRadius = 8.dp)
                        .clickable(role = Role.Button, onClick = onDismissNotice),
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

        // 二维码弹窗：浮层不参与卡片布局，切换时卡片高度与开始共享按钮位置完全不变
        if (showQrChip && qrDialogVisible && qrAvailable) {
            AlertDialog(
                onDismissRequest = { qrDialogVisible = false },
                title = {
                    Text(
                        text = "扫码配对",
                        color = AirBoardColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                text = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .padding(8.dp),
                        ) {
                            PairingQrCodeImage(content = qrContent, size = 180.dp)
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "用同伴手机浏览器扫描二维码，自动进入共享页面",
                            color = AirBoardColors.TextMuted,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = qrContent,
                            color = AirBoardColors.TextPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { qrDialogVisible = false }) {
                        Text(text = "关闭", color = AirBoardColors.Accent)
                    }
                },
                shape = RoundedCornerShape(20.dp),
                containerColor = AirBoardColors.Surface,
                titleContentColor = AirBoardColors.TextPrimary,
                textContentColor = AirBoardColors.TextMuted,
            )
        }
    }
}

private fun statusBadgeOf(uiState: AirBoardUiState): Pair<String, Color> = when {
    uiState.serverState is ServerState.Running -> "共享中" to AirBoardColors.Success
    uiState.serverState is ServerState.Stopping -> "停止中" to AirBoardColors.TextMuted
    uiState.serverState is ServerState.Starting -> "启动中" to AirBoardColors.Info
    uiState.serverState is ServerState.Error -> "启动失败" to AirBoardColors.Danger
    uiState.busy -> "启动中" to AirBoardColors.Info
    else -> "未共享" to AirBoardColors.TextMuted
}

private fun statusCaptionOf(uiState: AirBoardUiState): String = when {
    uiState.serverState is ServerState.Running -> "共享中 · 让同伴连接同一 Wi-Fi 并访问上方地址"
    uiState.serverState is ServerState.Stopping -> "正在停止共享…"
    uiState.busy || uiState.serverState is ServerState.Starting -> "正在启动本地服务…"
    else -> "点击后系统会弹出录屏授权"
}

/** 规范 5.1 文案基线：本地服务启动失败。 */
internal const val FAILURE_CAPTION = "本地服务启动失败，请检查端口占用或稍后重试"

/** Toast 内容（规范 5 表 Toast：底部居中、`surfaceRaised` + 1px 边框 + `radiusPill`）。 */
private data class AppToast(val text: String, val isError: Boolean)

/**
 * 错误条文案（规范 5.1 / 5.2）：使用基线文案，并在可识别时附上端口范围。
 *
 * 服务端原因串形如「无法在端口 8080..8099 启动本地服务：<异常>」，
 * 其中异常部分可能是异常类名，不外泄；端口范围是用户可据此处理的信息（裁决 Q4）。
 */
private fun failureTextOf(failure: ServerState.Error): String {
    val portRange = Regex("端口\\s*(\\d+)\\.\\.(\\d+)").find(failure.message)?.groupValues
    return if (portRange != null) {
        "$FAILURE_CAPTION（端口 ${portRange[1]}–${portRange[2]}）"
    } else {
        FAILURE_CAPTION
    }
}

/**
 * 引导文案（规范 2.1 布局图底部 / 2.2 状态卡片内容表）。
 *
 * - 空闲：三步引导；
 * - 启动中 / 停止中：隐藏；
 * - 共享中：改为“让同伴访问 …”。
 */
private fun sharingGuideOf(uiState: AirBoardUiState): String? = when {
    uiState.serverState is ServerState.Running ->
        "让同伴访问上方地址并输入配对码，即可观看与批注；画面和标注只在局域网内传输。"
    uiState.serverState is ServerState.Starting || uiState.serverState is ServerState.Stopping -> null
    uiState.busy -> null
    uiState.serverState is ServerState.Error -> null
    else -> "第一步：点击开始共享 → 第二步：同一 Wi-Fi 下浏览器访问上方地址 → 第三步：输入配对码"
}

@Composable
private fun StatusPill(
    label: String,
    statusColor: Color,
    glow: Boolean = false,
    spinning: Boolean = false,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(statusColor.copy(alpha = 0.12f))
            .border(1.dp, statusColor.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (spinning) {
            // 规范 2.2：启动中 = 蓝点 + 旋转指示
            Spinner(size = 12.dp, color = statusColor, strokeWidth = 2.dp)
        } else {
            Box(
                modifier = Modifier.size(if (glow) 16.dp else 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (glow) {
                    // 规范 2.2：共享中绿点带 8px 光晕
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(statusColor.copy(alpha = 0.20f)),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(statusColor),
                )
            }
        }
        Text(
            text = label,
            color = statusColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** 内联旋转指示器（规范 1.5 加载态 / 2.2 启动中徽标）：自绘 270° 圆弧，不引入图标库。 */
@Composable
private fun Spinner(
    size: Dp,
    color: Color,
    strokeWidth: Dp = 2.dp,
) {
    val transition = rememberInfiniteTransition(label = "airboard-spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
        ),
        label = "airboard-spinner-angle",
    )
    Canvas(modifier = Modifier.size(size)) {
        val stroke = strokeWidth.toPx()
        drawArc(
            color = color,
            startAngle = angle,
            sweepAngle = 270f,
            useCenter = false,
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = Size(this.size.width - stroke, this.size.height - stroke),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

/**
 * 自绘焦点环（规范 1.5 / 4.1）：2px `accent` 外框 + 2px 偏移。
 *
 * Compose 无 `:focus-visible` 等价物，这里在元素获得键盘焦点时绘制 accent 描边；
 * 焦点来源由前面的 `onFocusChanged` 监听后续第一个 focusTarget（`clickable` 内置）。
 */
@Composable
internal fun Modifier.focusRing(cornerRadius: Dp): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this
        .onFocusChanged { focused = it.isFocused }
        .drawBehind {
            if (focused) {
                val stroke = 2.dp.toPx()
                val offset = 2.dp.toPx()
                drawRoundRect(
                    color = AirBoardColors.Accent,
                    topLeft = Offset(-offset, -offset),
                    size = Size(size.width + offset * 2, size.height + offset * 2),
                    cornerRadius = CornerRadius(cornerRadius.toPx()),
                    style = Stroke(stroke),
                )
            }
        }
}

@Composable
private fun CopyChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    // 复制成功显示对勾；二维码开关复用同款芯片但不需要对勾（组 19）
    showCheck: Boolean = true,
) {
    val shape = RoundedCornerShape(8.dp)
    // 触摸目标 48×48dp（规范 4 节），视觉仍为紧凑小芯片（内容可自然撑开，不裁切文字）
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .focusRing(cornerRadius = 8.dp)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(shape)
                .background(if (active) AirBoardColors.Success.copy(alpha = 0.14f) else AirBoardColors.SurfaceRaised)
                .border(
                    width = 1.dp,
                    color = if (active) AirBoardColors.Success.copy(alpha = 0.35f) else AirBoardColors.Border,
                    shape = shape,
                )
                .padding(horizontal = 8.dp, vertical = 5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // 复制成功时短暂显示对勾图标（规范 2.2 复制反馈 / 1.5.5 自绘图标）
                Box(
                    modifier = Modifier.size(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (active && showCheck) {
                        Canvas(modifier = Modifier.size(12.dp)) {
                            val stroke = 1.8.dp.toPx()
                            val w = size.width
                            val h = size.height
                            drawLine(
                                color = AirBoardColors.Success,
                                start = Offset(w * 0.15f, h * 0.55f),
                                end = Offset(w * 0.42f, h * 0.82f),
                                strokeWidth = stroke,
                                cap = StrokeCap.Round,
                            )
                            drawLine(
                                color = AirBoardColors.Success,
                                start = Offset(w * 0.42f, h * 0.82f),
                                end = Offset(w * 0.85f, h * 0.20f),
                                strokeWidth = stroke,
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                }
                Text(
                    text = label,
                    color = if (active) AirBoardColors.Success else AirBoardColors.Accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

/** 局域网地址行：URL 独占一行、无边框，字号随可用宽度自适应（宽屏放大、窄屏缩小，始终单行）。 */
@Composable
private fun AddressRow(
    label: String,
    value: String,
    isUrl: Boolean,
    highlighted: Boolean,
    trailing: (@Composable () -> Unit)? = null,
    /** 宽屏双栏收紧标签与地址间距（6dp → 4dp，1.3 既有令牌），单列保持原值。 */
    wide: Boolean = false,
) {
    // 标签 + 复制按钮同行，URL 独占一行：两端一致，宽屏放大、窄屏缩小且始终不换行
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = AirBoardColors.TextMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
            )
            if (trailing != null) {
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                trailing()
            }
        }
        Spacer(Modifier.height(if (wide) 4.dp else 6.dp))
        AddressPill(
            value = value,
            isUrl = isUrl,
            highlighted = highlighted,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun AddressPill(
    value: String,
    isUrl: Boolean,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
) {
    val hostColor = when {
        !isUrl -> AirBoardColors.TextMuted
        highlighted -> AirBoardColors.Accent
        else -> AirBoardColors.TextPrimary
    }
    val text = if (isUrl && value.startsWith("http://")) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = AirBoardColors.TextMuted)) { append("http://") }
            withStyle(SpanStyle(color = hostColor)) { append(value.removePrefix("http://")) }
        }
    } else {
        AnnotatedString(value, SpanStyle(color = hostColor))
    }
    BoxWithConstraints(modifier = modifier) {
        // 等宽 ASCII 单字符约 0.62em；按当前可用宽度反推字号，保证 URL 整行显示不换行
        val availableSp = with(LocalDensity.current) { (maxWidth - 4.dp).toSp().value }
        val fontSize = addressFontSizeSp(availableSp, value.length * 0.62f).sp
        Text(
            text = text,
            fontSize = fontSize,
            lineHeight = fontSize * 1.35f,
            fontFamily = FontFamily.Monospace,
            softWrap = false,
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
    }
}

/**
 * 局域网地址字号：宽屏上限 18sp，窄屏按可用宽度 / 文本宽度反推，下限 11sp。
 *
 * 等宽字体 ASCII 单字符约 0.62em，[textWidthEm] 传入整行估算宽度（字符数 × 0.62），
 * 配合 `softWrap = false` 保证网址始终单行完整显示，不会换行。
 */
fun addressFontSizeSp(availableWidthSp: Float, textWidthEm: Float): Float {
    val usable = (availableWidthSp - 4f).coerceAtLeast(0f)
    val fit = usable / textWidthEm.coerceAtLeast(0.62f)
    return fit.coerceIn(11f, 18f)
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
            // label 角色：13 / 18 / 500（规范 1.2）
            text = label,
            color = AirBoardColors.TextMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            color = valueColor,
            fontSize = if (large) 20.sp else 15.sp,
            lineHeight = if (large) 28.sp else 22.sp,
            // body 15/22/400；配对码 code 20/28/600（规范 1.2，与 title 同阶避免过大）
            fontWeight = if (large) FontWeight.SemiBold else FontWeight.Normal,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
            // code 角色字距 0.12em（20sp × 0.12 = 2.4sp）；其余角色无字距
            letterSpacing = if (large) 2.4.sp else 0.sp,
            textAlign = TextAlign.End,
        )
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
private fun RowDivider(wide: Boolean = false) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            // 宽屏双栏收紧行间距（12dp → 8dp，1.3 既有令牌），单列保持原值
            .padding(vertical = if (wide) 8.dp else 12.dp)
            .height(1.dp)
            .background(AirBoardColors.Border),
    )
}

@Composable
internal fun PrimaryButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    loading: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    val containerColor = when {
        !enabled -> AirBoardColors.PrimaryDisabled
        pressed -> AirBoardColors.AccentPressed
        // 规范 1.5：Primary 悬停 #FF7D4D
        hovered -> AirBoardColors.AccentHover
        else -> AirBoardColors.Accent
    }
    val contentColor = if (enabled) {
        AirBoardColors.OnAccent
    } else {
        AirBoardColors.OnAccent.copy(alpha = 0.45f)
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .graphicsLayer {
                val scale = if (pressed && enabled) 0.98f else 1f
                scaleX = scale
                scaleY = scale
            }
            .focusRing(cornerRadius = 12.dp)
            .clip(shape)
            .background(containerColor)
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 规范 1.5：加载态按钮内联小旋转指示器 + 文案切换
            if (loading) {
                Spinner(size = 16.dp, color = contentColor, strokeWidth = 2.dp)
            }
            Text(
                text = text,
                color = contentColor,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
internal fun SecondaryButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    loading: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    val containerColor = if (enabled && hovered) {
        // 规范 1.5：Secondary 悬停底色 #262B36
        AirBoardColors.SecondaryHover
    } else {
        AirBoardColors.SurfaceRaised
    }
    val borderColor = if (enabled && hovered) AirBoardColors.BorderStrong else AirBoardColors.Border
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .focusRing(cornerRadius = 12.dp)
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (loading) {
                Spinner(size = 16.dp, color = AirBoardColors.TextPrimary, strokeWidth = 2.dp)
            }
            Text(
                text = text,
                color = AirBoardColors.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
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
    modifier: Modifier = Modifier,
    wide: Boolean = false,
) {
    val compact = LocalCompactHome.current
    val cardShape = RoundedCornerShape(20.dp)
    val boardShape = RoundedCornerShape(12.dp)
    val aspectRatio = previewAspectRatio(frameWidth, frameHeight)

    Column(
        modifier = modifier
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
            .padding(if (compact || wide) 16.dp else 20.dp),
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

        Spacer(Modifier.height(if (wide) 8.dp else 12.dp))

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = (if (wide) Modifier.heightIn(max = 112.dp) else Modifier.fillMaxWidth())
                    .aspectRatio(aspectRatio)
                    .clip(boardShape)
                    // 画布底色使用既有令牌（不新增设计令牌）
                    .background(AirBoardColors.Background)
                    .border(1.dp, AirBoardColors.Border, boardShape),
            ) {
                if (strokes.strokes.isEmpty()) {
                    Text(
                        text = if (wide) "暂无标注" else "浏览器端绘制的标注将实时显示在这里",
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
        }

        Spacer(Modifier.height(if (wide) 8.dp else 10.dp))

        Text(
            text = if (wide) {
                "归一化坐标 · 实时预览"
            } else {
                "与浏览器端使用同一套归一化坐标与线宽缩放规则（pen / rect / arrow / eraser）。"
            },
            color = AirBoardColors.TextMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}
