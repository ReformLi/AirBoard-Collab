package com.hpu.airboard.host

import com.hpu.airboard.capture.CaptureStartResult
import com.hpu.airboard.capture.CaptureState
import com.hpu.airboard.capture.FrameEncoder
import com.hpu.airboard.capture.PlatformImage
import com.hpu.airboard.capture.ScreenCapture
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
 * 3. 运行帧管线：轮询 [ScreenCapture.latestFrame]，仅在出现新帧时编码 JPEG 并写入 [AirBoardServer.frameCache]；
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
            var lastFrame: PlatformImage? = null
            while (isActive) {
                if (server.state.value !is ServerState.Running) break
                if (capture.state.value is CaptureState.Running) {
                    val frame = capture.latestFrame()
                    if (frame != null && frame !== lastFrame) {
                        lastFrame = frame
                        val jpeg = runCatching {
                            withContext(Dispatchers.Default) { encoder.encodeJpeg(frame) }
                        }.getOrNull()
                        if (jpeg != null && server.state.value is ServerState.Running) {
                            server.frameCache.update(jpeg, currentEpochMs())
                        }
                    }
                }
                delay(FRAME_PUMP_INTERVAL_MS)
            }
        }
    }

    private fun stopPipelineLocked() {
        pumpJob?.cancel()
        pumpJob = null
    }

    private companion object {
        /** 帧管线轮询间隔：足够跟上 5 fps 左右的浏览器轮询，又不会空转。 */
        const val FRAME_PUMP_INTERVAL_MS: Long = 120L
    }
}
