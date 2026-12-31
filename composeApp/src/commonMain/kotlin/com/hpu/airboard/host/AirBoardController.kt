package com.hpu.airboard.host

import com.hpu.airboard.capture.AdaptiveFramePacer
import com.hpu.airboard.capture.CaptureIdleGate
import com.hpu.airboard.capture.CaptureStartResult
import com.hpu.airboard.capture.CaptureState
import com.hpu.airboard.capture.FrameChangeDetector
import com.hpu.airboard.capture.FrameEncoder
import com.hpu.airboard.capture.PlatformImage
import com.hpu.airboard.capture.ScreenCapture
import com.hpu.airboard.capture.createFrameChangeDetector
import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.platform.currentEpochMs
import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.ServerStatus
import com.hpu.airboard.protocol.SessionInfo
import com.hpu.airboard.protocol.Tool
import com.hpu.airboard.server.AirBoardServer
import com.hpu.airboard.server.ServerConfig
import com.hpu.airboard.server.ServerStartResult
import com.hpu.airboard.server.ServerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 首页与标注预览使用的聚合 UI 状态（由 [AirBoardController] 维护）。 */
data class AirBoardUiState(
    val serverState: ServerState = ServerState.Stopped,
    val status: ServerStatus = ServerStatus(),
    val captureState: CaptureState = CaptureState.Idle,
    val session: SessionInfo? = null,
    val busy: Boolean = false,
    val notice: String? = null,
)

/**
 * 发起端组合根（commonMain，Android / Desktop 共用）：
 *
 * 1. 用户点击「开始共享」→ 通过 [SharingHost] 取得平台采集授权并启动采集；
 * 2. 启动 [AirBoardServer]（Ktor CIO，端口自动避让）并标记 sharing=true；
 * 3. 运行帧管线（Phase 3-2 按需推帧）：轮询 [ScreenCapture.latestFrame]，先用
 *    [FrameChangeDetector] 做网格采样变化检测，仅显著变化才编码 JPEG 并写入 [AirBoardServer.frameCache]；
 *    连续无变化后由 [AdaptiveFramePacer] 降频，变化时恢复高频；无 WS 客户端且近期无 HTTP 请求时由
 *    [CaptureIdleGate] 暂停采集与编码（保留最后一帧，`/frame.jpg` 仍返回该帧）；
 * 4. 采集被系统结束（投影停止/权限收回）时自动停止服务并清空画面；
 * 5. 停止共享时依次停止采集与本地服务，配对码随会话作废。
 *
 * 控制器运行在长生命周期 [scope] 中，不依赖 Compose 组合生命周期。
 */
class AirBoardController(
    private val server: AirBoardServer,
    private val capture: ScreenCapture,
    private val encoder: FrameEncoder,
    private val scope: CoroutineScope,
    private val changeDetector: FrameChangeDetector = createFrameChangeDetector(),
) {
    private val lifecycleMutex = Mutex()

    private val _ui = MutableStateFlow(AirBoardUiState())
    val ui: StateFlow<AirBoardUiState> = _ui.asStateFlow()

    /** 标注状态流（发起端本地 Canvas 渲染使用）。 */
    val strokes: StateFlow<StrokeSnapshot> = server.strokes

    /**
     * 批注层是否被发起端隐藏（工具栏“隐藏批注层”按钮 / 首页“隐藏悬浮批注层”开关）。
     * 进程内状态，不持久化；停止共享或重启服务后恢复 false（可见）。
     */
    val annotationsHidden: StateFlow<Boolean> = server.annotationsHidden

    private var pumpJob: Job? = null

    /**
     * 悬浮层本地绘制命令队列（单消费者顺序执行，保证 start → move → end / undo / clear 的顺序与触摸一致）。
     * 只在主线程入队（悬浮层触摸与工具栏回调均在主线程）。
     */
    private val localOverlayCommands = Channel<LocalOverlayCommand>(Channel.UNLIMITED)
    private var localOverlayStrokeSeq: Long = 0L
    // 跨线程读写：提交线程（Android 主线程 / PC AWT 线程）写入，Default 协程（服务非 Running 时置空）读取/清空
    @Volatile
    private var activeLocalStrokeId: String? = null

    @Volatile
    private var activeLocalClientId: String? = null

    init {
        scope.launch {
            server.state.collect { state ->
                _ui.update { it.copy(serverState = state) }
                if (state !is ServerState.Running) {
                    activeLocalStrokeId = null
                    activeLocalClientId = null
                }
            }
        }
        scope.launch {
            server.status.collect { status -> _ui.update { it.copy(status = status) } }
        }
        scope.launch {
            capture.state.collect { state ->
                _ui.update { it.copy(captureState = state) }
                handleCaptureStateChanged(state)
            }
        }
        scope.launch {
            for (command in localOverlayCommands) {
                // 仅共享/服务运行中才提交；停止过程中残留命令直接丢弃（服务停止时已清空 StrokeStore）
                if (server.state.value !is ServerState.Running) continue
                when (command) {
                    is LocalOverlayCommand.Start -> server.submitLocalDrawStart(
                        strokeId = command.strokeId,
                        tool = command.tool,
                        lineWidth = command.lineWidth,
                        point = command.point,
                        clientId = command.clientId,
                        color = command.color,
                    )

                    is LocalOverlayCommand.Move -> server.submitLocalDrawMove(
                        strokeId = command.strokeId,
                        point = command.point,
                        clientId = command.clientId,
                    )

                    is LocalOverlayCommand.End -> server.submitLocalDrawEnd(
                        strokeId = command.strokeId,
                        point = command.point,
                        clientId = command.clientId,
                    )

                    is LocalOverlayCommand.Undo -> server.submitLocalUndo(clientId = command.clientId)
                    is LocalOverlayCommand.Clear -> server.submitLocalClear(clientId = command.clientId)
                    is LocalOverlayCommand.SetAnnotationsHidden -> server.setAnnotationsHidden(command.hidden)
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // 悬浮层 / 置顶批注层本地提交入口（Phase 3-2 子批次 1：Android；Phase 3-3：PC）
    // 走与 WS 客户端相同的内部路径（KtorAirBoardServer → StrokeStore → 广播），不经过 WS 解包；
    // 归属 clientId 由调用方指定：默认 android-overlay，PC 桌面置顶层传 desktop-overlay。
    // 不受 allowAnnotation（仅限浏览器）影响。
    // 必须在主线程调用（Android 悬浮层触摸回调 / PC 置顶层 AWT 鼠标回调均在 UI 线程）。
    // ------------------------------------------------------------------------

    /** 本地开始一条笔画（默认 Android 悬浮层 clientId）；服务未运行时忽略。[color] 缺省为 accent。 */
    fun submitLocalDrawStart(tool: Tool, lineWidth: Int, point: Point, color: String = AppConfig.STROKE_COLOR_DEFAULT) {
        submitLocalDrawStart(AppConfig.LOCAL_OVERLAY_CLIENT_ID, tool, lineWidth, point, color)
    }

    /** 本地开始一条笔画并归属指定 [clientId]（Android 悬浮层 / PC 桌面置顶批注层）；服务未运行时忽略。[color] 非法/缺省回退 accent。 */
    fun submitLocalDrawStart(
        clientId: String,
        tool: Tool,
        lineWidth: Int,
        point: Point,
        color: String = AppConfig.STROKE_COLOR_DEFAULT,
    ) {
        if (server.state.value !is ServerState.Running) return
        localOverlayStrokeSeq += 1
        val strokeId = AppConfig.localStrokePrefix(clientId) + localOverlayStrokeSeq
        activeLocalStrokeId = strokeId
        activeLocalClientId = clientId
        localOverlayCommands.trySend(
            LocalOverlayCommand.Start(
                clientId = clientId,
                strokeId = strokeId,
                tool = tool,
                lineWidth = lineWidth,
                point = point,
                color = AppConfig.normalizeStrokeColor(color),
            ),
        )
    }

    /** 本地追加笔画采样点；无进行中本地笔画或服务未运行时忽略。 */
    fun submitLocalDrawMove(point: Point) {
        val strokeId = activeLocalStrokeId ?: return
        val clientId = activeLocalClientId ?: return
        if (server.state.value !is ServerState.Running) return
        localOverlayCommands.trySend(LocalOverlayCommand.Move(clientId, strokeId, point))
    }

    /** 本地结束当前笔画；无进行中本地笔画或服务未运行时忽略。 */
    fun submitLocalDrawEnd(point: Point) {
        val strokeId = activeLocalStrokeId ?: return
        val clientId = activeLocalClientId ?: return
        activeLocalStrokeId = null
        activeLocalClientId = null
        if (server.state.value !is ServerState.Running) return
        localOverlayCommands.trySend(LocalOverlayCommand.End(clientId, strokeId, point))
    }

    /** 本地撤销（默认 Android 悬浮层 clientId）最近一条已完成笔画，与浏览器撤销语义一致。 */
    fun submitLocalUndo() = submitLocalUndo(AppConfig.LOCAL_OVERLAY_CLIENT_ID)

    /** 本地撤销指定 [clientId] 自己最近一条已完成笔画，不影响其他端与其他进行中笔画。 */
    fun submitLocalUndo(clientId: String) {
        if (server.state.value !is ServerState.Running) return
        localOverlayCommands.trySend(LocalOverlayCommand.Undo(clientId))
    }

    /** 本地清空全部标注（默认 Android 悬浮层 clientId，不可撤销），与浏览器 clear_all 语义一致。 */
    fun submitLocalClear() = submitLocalClear(AppConfig.LOCAL_OVERLAY_CLIENT_ID)

    /** 本地清空全部标注（不可撤销），广播 `clear_ack` 的 `by` 为 [clientId]。 */
    fun submitLocalClear(clientId: String) {
        activeLocalStrokeId = null
        activeLocalClientId = null
        if (server.state.value !is ServerState.Running) return
        localOverlayCommands.trySend(LocalOverlayCommand.Clear(clientId))
    }

    /**
     * 本地隐藏 / 恢复批注层（工具栏“隐藏批注层”按钮、首页“隐藏悬浮批注层”开关）：
     * 走与本地绘制相同的单消费者命令队列以保证与在途笔画命令的顺序（先结束进行中笔画再隐藏），
     * 由服务端更新 `annotationsHidden` 并向全部浏览器广播 permission_update。服务未运行时忽略。
     */
    fun setAnnotationsHidden(hidden: Boolean) {
        if (server.state.value !is ServerState.Running) return
        localOverlayCommands.trySend(LocalOverlayCommand.SetAnnotationsHidden(hidden))
    }

    private sealed interface LocalOverlayCommand {
        data class Start(
            val clientId: String,
            val strokeId: String,
            val tool: Tool,
            val lineWidth: Int,
            val point: Point,
            val color: String = AppConfig.STROKE_COLOR_DEFAULT,
        ) : LocalOverlayCommand

        data class Move(val clientId: String, val strokeId: String, val point: Point) : LocalOverlayCommand

        data class End(val clientId: String, val strokeId: String, val point: Point) : LocalOverlayCommand

        data class Undo(val clientId: String) : LocalOverlayCommand

        data class Clear(val clientId: String) : LocalOverlayCommand

        data class SetAnnotationsHidden(val hidden: Boolean) : LocalOverlayCommand
    }

    /** 首页主按钮：开始共享。重复点击/进行中点击会被忽略。 */
    fun startSharing(host: SharingHost) {
        if (!lifecycleMutex.tryLock()) return
        scope.launch {
            try {
                val current = _ui.value
                if (current.busy || current.serverState is ServerState.Running || current.serverState is ServerState.Starting) {
                    return@launch
                }
                _ui.update { it.copy(busy = true, notice = null) }
                when (val captureResult = host.requestScreenCapture()) {
                    CaptureStartResult.Started -> startServerAfterCapture(host)
                    CaptureStartResult.PermissionRequired -> {
                        _ui.update { it.copy(notice = "未获得录屏授权，已取消共享；可再次点击「开始共享」重试") }
                    }
                    is CaptureStartResult.Unsupported -> {
                        _ui.update { it.copy(notice = captureResult.reason) }
                    }
                    is CaptureStartResult.Failure -> {
                        _ui.update { it.copy(notice = "无法开始共享：${captureResult.message}") }
                    }
                }
            } finally {
                _ui.update { it.copy(busy = false) }
                lifecycleMutex.unlock()
            }
        }
    }

    private suspend fun startServerAfterCapture(host: SharingHost) {
        when (val started = server.start(ServerConfig())) {
            is ServerStartResult.Started -> {
                _ui.update { it.copy(session = started.session, notice = null) }
                server.setSharing(true)
                startPipeline()
            }
            is ServerStartResult.Failure -> {
                runCatching { host.stopScreenCapture() }
                runCatching { capture.stop() }
                // 服务启动失败由首页主状态卡片的错误条呈现（规范 5 表 StatusCard 错误行）：
                // `danger` 竖线 + 基线文案 + 重试按钮；此处不再重复写入 notice，
                // 也不外泄服务端原因串中的异常细节。
            }
        }
    }

    /** 首页主按钮：停止共享（同时停止采集与本地服务）。 */
    fun stopSharing(host: SharingHost) {
        scope.launch {
            lifecycleMutex.withLock {
                if (_ui.value.busy && _ui.value.serverState !is ServerState.Running) return@withLock
                _ui.update { it.copy(busy = true, notice = null) }
                try {
                    stopPipelineLocked()
                    runCatching { host.stopScreenCapture() }
                    runCatching { capture.stop() }
                    server.setSharing(false)
                    server.stop()
                    _ui.update { it.copy(session = null) }
                } finally {
                    _ui.update { it.copy(busy = false) }
                }
            }
        }
    }

    /** 切换“允许浏览器标注”；服务端会先强制结束进行中笔画并向全部客户端广播。 */
    fun setAllowAnnotation(allowed: Boolean) {
        scope.launch {
            runCatching { server.setAllowAnnotation(allowed) }
        }
    }

    /** 关闭首页提示条。 */
    fun dismissNotice() {
        _ui.update { it.copy(notice = null) }
    }

    private fun handleCaptureStateChanged(state: CaptureState) {
        if (state !is CaptureState.Stopped && state !is CaptureState.Error) return
        scope.launch {
            lifecycleMutex.withLock {
                val serverState = server.state.value
                if (serverState is ServerState.Running || serverState is ServerState.Starting) {
                    stopPipelineLocked()
                    server.setSharing(false)
                    server.stop()
                    val message = if (state is CaptureState.Error) {
                        "屏幕采集异常：${state.message}"
                    } else {
                        "屏幕共享已停止"
                    }
                    _ui.update { it.copy(session = null, notice = message) }
                }
            }
        }
    }

    private fun startPipeline() {
        stopPipelineLocked()
        pumpJob = scope.launch {
            var lastSeenFrame: PlatformImage? = null
            var lastEncodedFrame: PlatformImage? = null
            val pacer = AdaptiveFramePacer()
            val idleGate = CaptureIdleGate()
            idleGate.onPipelineStarted(currentEpochMs())
            var appliedIntervalMs = pacer.intervalMs()
            capture.setCaptureMode(paused = false, minIntervalMs = appliedIntervalMs)

            while (isActive) {
                if (server.state.value !is ServerState.Running) break

                // 固定周期节拍：末尾等待扣除本轮检测/编码耗时，避免 delay(interval) 叠加处理时间导致实际帧率低于目标。
                val cycleStartMs = currentEpochMs()
                val now = cycleStartMs
                val wasPaused = idleGate.paused
                val paused = idleGate.update(
                    nowMs = now,
                    hasClients = server.clientCount.value > 0,
                    lastHttpActivityMs = server.lastHttpActivityEpochMs(),
                )
                if (paused) {
                    if (!wasPaused) {
                        // 无客户端且近期无 HTTP 请求：暂停采集与编码，保留缓存中的最后一帧
                        capture.setCaptureMode(paused = true, minIntervalMs = pacer.intervalMs())
                    }
                    delay(IDLE_CHECK_INTERVAL_MS)
                    continue
                }
                if (wasPaused) {
                    // 新客户端连接或新的 HTTP 请求：立即恢复采集，重置自适应档位
                    pacer.reset()
                    lastSeenFrame = null
                    appliedIntervalMs = pacer.intervalMs()
                    capture.setCaptureMode(paused = false, minIntervalMs = appliedIntervalMs)
                }

                if (capture.state.value is CaptureState.Running) {
                    val frame = capture.latestFrame()
                    if (frame != null && frame !== lastSeenFrame) {
                        lastSeenFrame = frame
                        val changed = if (lastEncodedFrame == null) {
                            // 首帧无条件编码写入缓存
                            true
                        } else {
                            runCatching {
                                withContext(Dispatchers.Default) {
                                    changeDetector.hasSignificantChange(lastEncodedFrame, frame)
                                }
                            }.getOrDefault(true)
                        }
                        var encoded = false
                        if (changed) {
                            val jpeg = runCatching {
                                withContext(Dispatchers.Default) { encoder.encodeJpeg(frame) }
                            }.getOrNull()
                            if (jpeg != null && server.state.value is ServerState.Running) {
                                server.frameCache.update(jpeg, currentEpochMs())
                                lastEncodedFrame = frame
                                encoded = true
                            }
                        }
                        // 无变化（或编码失败）：不更新 cache、不递增 seq，仅累计无变化计数并可能降频
                        pacer.onFrameCompared(nowMs = now, changed = encoded)
                        val interval = pacer.intervalMs()
                        if (interval != appliedIntervalMs) {
                            appliedIntervalMs = interval
                            capture.setCaptureMode(paused = false, minIntervalMs = interval)
                        }
                    }
                }
                val elapsedMs = currentEpochMs() - cycleStartMs
                delay((pacer.intervalMs() - elapsedMs).coerceAtLeast(0L))
            }
        }
    }

    private fun stopPipelineLocked() {
        pumpJob?.cancel()
        pumpJob = null
    }

    private companion object {
        /** 无客户端暂停期间检查是否有新客户端 / HTTP 请求的轮询间隔（轻量，不采集不编码）。 */
        const val IDLE_CHECK_INTERVAL_MS: Long = 250L
    }
}
