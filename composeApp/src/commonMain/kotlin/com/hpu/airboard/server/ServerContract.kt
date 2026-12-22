package com.hpu.airboard.server

import com.hpu.airboard.capture.EncodedJpeg
import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.protocol.ServerStatus
import com.hpu.airboard.protocol.SessionInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 本地服务生命周期状态（首页状态卡片使用）。 */
sealed interface ServerState {
    data object Stopped : ServerState
    data object Starting : ServerState
    data object Running : ServerState
    data object Stopping : ServerState
    data class Error(val message: String) : ServerState
}

/** 启动参数；端口冲突时在 [portRange] 内依次尝试。 */
data class ServerConfig(
    val bindHost: String = AppConfig.BIND_HOST_ALL,
    val preferredPort: Int = AppConfig.DEFAULT_PORT,
    val portAttempts: Int = AppConfig.PORT_ATTEMPTS,
    val allowAnnotationByDefault: Boolean = true,
) {
    init {
        require(preferredPort in 1..65535) { "preferredPort 必须在 1..65535" }
        require(portAttempts > 0) { "portAttempts 必须大于 0" }
    }

    /** [preferredPort, min(65535, preferredPort + portAttempts - 1)]。 */
    val portRange: IntRange
        get() = preferredPort..minOf(65535, preferredPort + portAttempts - 1)
}

/** start() 的结果。 */
sealed interface ServerStartResult {
    /** 启动成功；[SessionInfo] 包含实际端口、生成好的 6 位配对码与地址列表。 */
    data class Started(val session: SessionInfo) : ServerStartResult
    data class Failure(val reason: String) : ServerStartResult
}

/**
 * 本地 HTTP/WS 服务契约。
 *
 * 当前仅提供接口与占位实现 [PlaceholderAirBoardServer]；后续 Ktor 实现（CIO engine）应实现本接口，
 * 并在 UI 组合根中替换占位实现。HTTP 路由与 WS 消息语义见 protocol/PROTOCOL.md。
 */
interface AirBoardServer {
    val state: StateFlow<ServerState>
    val status: StateFlow<ServerStatus>

    /** 最新帧单槽缓存；采集/编码管线写入，HTTP /frame.jpg 与 /status 读取。 */
    val frameCache: LatestFrameCache

    /** 当前标注状态流的只读视图（供发起端本地 Canvas 渲染浏览器标注）。 */
    val strokes: StateFlow<StrokeSnapshot>

    /**
     * 当前已认证的 WebSocket 客户端连接数（Phase 3-2 按需推帧：采集端据此判断是否有客户端在观看）。
     * 连接通过 hello 认证后 +1，断开/被顶替/服务停止时减少；未启动时为 0。
     */
    val clientCount: StateFlow<Int>

    /**
     * 批注层是否被发起端隐藏（工具栏“隐藏批注层”按钮 / 首页“隐藏悬浮批注层”开关）。
     * 进程内状态，不持久化；停止共享、重启服务或重新进入服务时恢复为 `false`（可见）。
     * 隐藏期间 `/status.allowAnnotation` 为 `false`，浏览器收到 `permission_update(annotationsVisible=false)`。
     */
    val annotationsHidden: StateFlow<Boolean>

    /**
     * 最近一次 `/status` 或 `/frame.jpg` HTTP 请求的时间（epoch 毫秒；`0` 表示尚未收到）。
     * 用于判断“近期是否有人在看”，与 [clientCount] 一起决定无客户端时是否暂停采集。
     */
    fun lastHttpActivityEpochMs(): Long = 0L

    /** 标记屏幕共享是否进行中（由组合根在采集启动/停止时调用，仅影响 /status.sharing）。 */
    fun setSharing(sharing: Boolean)

    /** 启动本地服务（含端口避让、生成配对码与会话 ID）。 */
    suspend fun start(config: ServerConfig = ServerConfig()): ServerStartResult

    /** 停止本地服务并断开所有客户端；重复调用应安全。 */
    suspend fun stop()

    /** 查询当前状态（等价于 /status 的响应体）。 */
    suspend fun currentStatus(): ServerStatus

    /** 发起端切换“允许/禁止浏览器标注”；应按协议先强制结束进行中笔画再广播 permission_update。 */
    suspend fun setAllowAnnotation(allowed: Boolean)

    /**
     * 发起端隐藏 / 恢复批注层（与“允许浏览器标注”独立：`allowAnnotationUser` 保留用户开关设置）。
     * - `hidden = true`：广播 `permission_update(allowAnnotation=false, annotationsVisible=false)`，并强制结束进行中笔画；
     * - `hidden = false`：广播 `permission_update(allowAnnotation = allowAnnotationUser, annotationsVisible=true)`。
     */
    suspend fun setAnnotationsHidden(hidden: Boolean)

    // ------------------------------------------------------------------------
    // 发起端本地提交入口（Phase 3-2 子批次 1：Android 悬浮层；Phase 3-3：PC 桌面置顶批注层）
    // 走与 WS 消息相同的内部处理路径（StrokeStore + 广播），只是不经过 WS 解包；
    // 归属由 [clientId] 指定，默认 [com.hpu.airboard.core.AppConfig.LOCAL_OVERLAY_CLIENT_ID]，
    // PC 置顶层使用 [com.hpu.airboard.core.AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID]。
    // ------------------------------------------------------------------------

    /** 发起端本地开始一条笔画：写入 StrokeStore 并向全部 WS 客户端广播 `draw_relay(start)`；[color] 缺省/非法回退 accent。 */
    suspend fun submitLocalDrawStart(
        strokeId: String,
        tool: com.hpu.airboard.protocol.Tool,
        lineWidth: Int,
        point: com.hpu.airboard.protocol.Point,
        clientId: String = AppConfig.LOCAL_OVERLAY_CLIENT_ID,
        color: String = AppConfig.STROKE_COLOR_DEFAULT,
    )

    /** 发起端本地追加/更新笔画：广播 `draw_relay(move)`。 */
    suspend fun submitLocalDrawMove(
        strokeId: String,
        point: com.hpu.airboard.protocol.Point,
        clientId: String = AppConfig.LOCAL_OVERLAY_CLIENT_ID,
    )

    /** 发起端本地结束笔画：广播 `draw_relay(end)`。 */
    suspend fun submitLocalDrawEnd(
        strokeId: String,
        point: com.hpu.airboard.protocol.Point,
        clientId: String = AppConfig.LOCAL_OVERLAY_CLIENT_ID,
    )

    /** 发起端本地撤销 [clientId] 自己最近一条已完成笔画：成功时广播 `undo_ack`。 */
    suspend fun submitLocalUndo(clientId: String = AppConfig.LOCAL_OVERLAY_CLIENT_ID)

    /** 发起端本地清空全部笔画：广播 `clear_ack`（`by` 为 [clientId]）。 */
    suspend fun submitLocalClear(clientId: String = AppConfig.LOCAL_OVERLAY_CLIENT_ID)
}

/** 编码后的完整帧（含由缓存分配的单调递增帧序号与采集时间）。 */
data class EncodedFrame(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val seq: Long,
    val capturedAtEpochMs: Long,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncodedFrame) return false
        return width == other.width &&
            height == other.height &&
            seq == other.seq &&
            capturedAtEpochMs == other.capturedAtEpochMs &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + seq.hashCode()
        result = 31 * result + capturedAtEpochMs.hashCode()
        return result
    }
}

/**
 * 最新帧单槽缓存（只保留最新帧，不积压旧帧）。
 *
 * - [update] 覆盖旧帧并自增帧序号；
 * - [latest] 返回当前帧的不可变引用（ByteArray 由调用方视为只读）；
 * - [clear] 清空当前帧但保持序号单调（不会回退到旧序号）。
 */
class LatestFrameCache {
    private val mutex = Mutex()
    private var seq: Long = 0L
    private var current: EncodedFrame? = null

    suspend fun update(jpeg: EncodedJpeg, capturedAtEpochMs: Long): EncodedFrame {
        require(jpeg.bytes.isNotEmpty()) { "JPEG 数据不能为空" }
        require(jpeg.width > 0 && jpeg.height > 0) { "JPEG 尺寸必须为正数" }
        return mutex.withLock {
            seq += 1
            EncodedFrame(
                bytes = jpeg.bytes,
                width = jpeg.width,
                height = jpeg.height,
                seq = seq,
                capturedAtEpochMs = capturedAtEpochMs,
            ).also { current = it }
        }
    }

    suspend fun latest(): EncodedFrame? = mutex.withLock { current }

    /** 丢弃当前帧（例如采集暂停）；帧序号保持单调。 */
    suspend fun clear() {
        mutex.withLock { current = null }
    }
}

/**
 * 服务层占位实现：用于在 Ktor 路由尚未接入时固定组合根与 UI 的依赖形状。
 *
 * - [start] 仅把状态切换为 Error 并返回失败，不监听任何端口；
 * - 不涉及网络、权限或配对码生成。
 *
 * 后续实现建议：`KtorAirBoardServer`（CIO engine，commonMain），处理 HTTP 路由、WS 握手、
 * 会话注册表、StrokeStore 调用与广播、限流等。
 */
class PlaceholderAirBoardServer : AirBoardServer {
    private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)
    override val state: StateFlow<ServerState> = _state.asStateFlow()

    private val _status = MutableStateFlow(ServerStatus())
    override val status: StateFlow<ServerStatus> = _status.asStateFlow()

    override val frameCache: LatestFrameCache = LatestFrameCache()

    private val emptySnapshot = StrokeSnapshot(strokes = emptyList(), revision = 0L)
    private val _strokes = MutableStateFlow(emptySnapshot)
    override val strokes: StateFlow<StrokeSnapshot> = _strokes.asStateFlow()

    /** 占位实现不接受 WS 连接，客户端数恒为 0；也不记录 HTTP 活动。 */
    override val clientCount: StateFlow<Int> = MutableStateFlow(0)

    private val _annotationsHidden = MutableStateFlow(false)
    override val annotationsHidden: StateFlow<Boolean> = _annotationsHidden.asStateFlow()

    private var allowAnnotationUser: Boolean = true

    override fun setSharing(sharing: Boolean) {
        _status.value = _status.value.copy(sharing = sharing)
    }

    override suspend fun start(config: ServerConfig): ServerStartResult {
        _state.value = ServerState.Starting
        allowAnnotationUser = config.allowAnnotationByDefault
        _annotationsHidden.value = false
        val message = "Ktor 本地服务尚未接入（当前为占位实现）"
        _state.value = ServerState.Error(message)
        _status.value = _status.value.copy(
            running = false,
            sharing = false,
            port = config.preferredPort,
        )
        return ServerStartResult.Failure(message)
    }

    override suspend fun stop() {
        _state.value = ServerState.Stopped
        _status.value = ServerStatus()
        _strokes.value = emptySnapshot
        _annotationsHidden.value = false
        allowAnnotationUser = true
        frameCache.clear()
    }

    override suspend fun currentStatus(): ServerStatus = _status.value

    override suspend fun setAllowAnnotation(allowed: Boolean) {
        allowAnnotationUser = allowed
        _status.value = _status.value.copy(allowAnnotation = allowAnnotationUser && !_annotationsHidden.value)
    }

    override suspend fun setAnnotationsHidden(hidden: Boolean) {
        _annotationsHidden.value = hidden
        _status.value = _status.value.copy(allowAnnotation = allowAnnotationUser && !hidden)
    }

    override suspend fun submitLocalDrawStart(
        strokeId: String,
        tool: com.hpu.airboard.protocol.Tool,
        lineWidth: Int,
        point: com.hpu.airboard.protocol.Point,
        clientId: String,
        color: String,
    ) = Unit

    override suspend fun submitLocalDrawMove(
        strokeId: String,
        point: com.hpu.airboard.protocol.Point,
        clientId: String,
    ) = Unit

    override suspend fun submitLocalDrawEnd(
        strokeId: String,
        point: com.hpu.airboard.protocol.Point,
        clientId: String,
    ) = Unit

    override suspend fun submitLocalUndo(clientId: String) = Unit

    override suspend fun submitLocalClear(clientId: String) = Unit
}
