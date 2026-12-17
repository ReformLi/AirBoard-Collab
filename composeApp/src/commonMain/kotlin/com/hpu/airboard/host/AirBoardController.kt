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
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.platform.currentEpochMs
import com.hpu.airboard.protocol.ServerStatus
import com.hpu.airboard.protocol.SessionInfo
import com.hpu.airboard.server.AirBoardServer
import com.hpu.airboard.server.ServerConfig
import com.hpu.airboard.server.ServerStartResult
import com.hpu.airboard.server.ServerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

    private var pumpJob: Job? = null

    init {
        scope.launch {
            server.state.collect { state -> _ui.update { it.copy(serverState = state) } }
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
                _ui.update { it.copy(notice = "本地服务启动失败：${started.reason}") }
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

                val now = currentEpochMs()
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
                delay(pacer.intervalMs())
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
