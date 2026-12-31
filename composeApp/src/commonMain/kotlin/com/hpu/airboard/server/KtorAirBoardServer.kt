package com.hpu.airboard.server

import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.core.AppendPointResult
import com.hpu.airboard.core.FinishStrokeResult
import com.hpu.airboard.core.PairingCode
import com.hpu.airboard.core.StartStrokeResult
import com.hpu.airboard.core.StrokeSnapshot
import com.hpu.airboard.core.StrokeStore
import com.hpu.airboard.core.UndoResult
import com.hpu.airboard.platform.LocalNetworkInfo
import com.hpu.airboard.platform.createLocalNetworkInfo
import com.hpu.airboard.platform.currentEpochMs
import com.hpu.airboard.platform.probeTcpConnect
import com.hpu.airboard.platform.probeTcpPortAvailable
import com.hpu.airboard.protocol.ClientInfo
import com.hpu.airboard.protocol.ClearAckMessage
import com.hpu.airboard.protocol.ClearAllMessage
import com.hpu.airboard.protocol.DrawEndMessage
import com.hpu.airboard.protocol.DrawEvent
import com.hpu.airboard.protocol.DrawMoveMessage
import com.hpu.airboard.protocol.DrawRelayMessage
import com.hpu.airboard.protocol.DrawStartMessage
import com.hpu.airboard.protocol.ErrorCode
import com.hpu.airboard.protocol.ErrorMessage
import com.hpu.airboard.protocol.HelloMessage
import com.hpu.airboard.protocol.PermissionUpdateMessage
import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.ProtocolMessage
import com.hpu.airboard.protocol.ServerMessage
import com.hpu.airboard.protocol.ServerStatus
import com.hpu.airboard.protocol.SessionInfo
import com.hpu.airboard.protocol.StateSnapshotMessage
import com.hpu.airboard.protocol.StatusJson
import com.hpu.airboard.protocol.Tool
import com.hpu.airboard.protocol.UndoAckMessage
import com.hpu.airboard.protocol.UndoMessage
import com.hpu.airboard.protocol.decodeMessage
import com.hpu.airboard.protocol.encodeMessage
import com.hpu.airboard.protocol.isValidClientId
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlin.concurrent.Volatile

private const val NOT_FOUND_JSON = """{"error":"NOT_FOUND"}"""
private const val METHOD_NOT_ALLOWED_JSON = """{"error":"METHOD_NOT_ALLOWED"}"""
private const val UPGRADE_REQUIRED_JSON = """{"error":"UPGRADE_REQUIRED","message":"/ws 仅接受 WebSocket 升级请求"}"""
private const val INVALID_TOKEN_JSON = """{"error":"INVALID_TOKEN","message":"缺少或失效的页面令牌，请刷新页面"}"""
private const val FRAME_NOT_READY_JSON = """{"error":"FRAME_NOT_READY","message":"发起端尚未开始屏幕共享或首帧尚未就绪"}"""

/**
 * 本地 HTTP / WebSocket 服务（Ktor 3 CIO 引擎，commonMain，Android 与 Desktop 共用）。
 *
 * 协议契约见 protocol/PROTOCOL.md：
 * - HTTP：`/`、`/index.html`（内嵌 web/www/index.html，页面级 token 内联注入）、
 *   `/frame.jpg?token=...`（无帧 503、令牌无效 403）、`/status`（ServerStatus JSON，不含配对码）；
 * - WS `/ws`：hello 配对码认证（5s 超时、同 IP 60s 内失败达到 10 次限流、单条消息 ≤ 64 KiB）、
 *   state_snapshot 回执、draw_start/move/end → draw_relay、undo/undo_ack、clear_all/clear_ack、
 *   permission_update（false 前先强制结束进行中笔画并向全部客户端（含本人）广播 draw_relay end）、error。
 *
 * 并发模型：所有状态变更与广播入队都在 [stateMutex] 内完成，保证各客户端观察到的顺序与
 * 提交顺序一致；每个连接有独立的发送队列与写协程，慢客户端不会阻塞其他连接。任一入队失败
 * （慢客户端导致出站队列已满 / 队列已关闭）即判定该连接失效：关闭出站队列并取消其会话协程，
 * 由 `finally` 清理 `clients`；客户端按既有退避策略重连并通过 `state_snapshot` 自愈。
 */
class KtorAirBoardServer(
    private val networkInfo: LocalNetworkInfo = createLocalNetworkInfo(),
    private val store: StrokeStore = StrokeStore(),
    /** 握手超时（毫秒）。默认使用协议约定的 [AppConfig.WS_HELLO_TIMEOUT_MS]；仅供测试注入更短时长，不改变协议语义。 */
    private val helloTimeoutMs: Long = AppConfig.WS_HELLO_TIMEOUT_MS,
    /** 每连接出站队列容量。默认 [Channel.BUFFERED]；仅供测试注入更小容量以覆盖慢客户端场景，不改变协议语义。 */
    private val outgoingCapacity: Int = Channel.BUFFERED,
) : AirBoardServer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateMutex = Mutex()

    private val _state = MutableStateFlow<ServerState>(ServerState.Stopped)
    override val state: StateFlow<ServerState> = _state.asStateFlow()

    private val _status = MutableStateFlow(ServerStatus())
    override val status: StateFlow<ServerStatus> = _status.asStateFlow()

    override val frameCache: LatestFrameCache = LatestFrameCache()

    private val _strokes = MutableStateFlow(StrokeSnapshot(emptyList(), 0L))
    override val strokes: StateFlow<StrokeSnapshot> = _strokes.asStateFlow()

    private val _clientCount = MutableStateFlow(0)
    override val clientCount: StateFlow<Int> = _clientCount.asStateFlow()

    /** 最近一次 `/status` 或 `/frame.jpg` 请求时间（epoch 毫秒；0 表示尚未收到）。 */
    @Volatile
    private var lastHttpActivityMs: Long = 0L

    private val tokenStore = FrameTokenStore()
    private val rateLimiter = AuthRateLimiter()
    private val clients = LinkedHashMap<String, ClientConnection>()

    private var engine: EmbeddedServer<*, *>? = null
    private var statusTicker: Job? = null

    @Volatile
    private var session: SessionInfo? = null

    @Volatile
    private var actualPort: Int = AppConfig.DEFAULT_PORT

    private val _annotationsHidden = MutableStateFlow(false)
    override val annotationsHidden: StateFlow<Boolean> = _annotationsHidden.asStateFlow()

    /** 首页“浏览器标注”开关（用户设置）；有效标注权限 = allowAnnotationUser && !hiddenAnnotations。 */
    @Volatile
    private var allowAnnotationUser: Boolean = true

    /** 工具栏“隐藏批注层”状态（进程内状态，不持久化；服务启动/停止恢复 false）。 */
    @Volatile
    private var hiddenAnnotations: Boolean = false

    /** 有效标注权限（首页“浏览器标注”开关 && 批注层未隐藏）。 */
    private val allowAnnotation: Boolean
        get() = allowAnnotationUser && !hiddenAnnotations

    /** 批注层对浏览器是否可见。 */
    private val annotationsVisible: Boolean
        get() = !hiddenAnnotations

    @Volatile
    private var sharing: Boolean = false

    @Volatile
    private var startedAtMs: Long = 0L

    // ------------------------------------------------------------------------
    // 生命周期
    // ------------------------------------------------------------------------

    override suspend fun start(config: ServerConfig): ServerStartResult {
        val existing = session
        if (_state.value is ServerState.Running && existing != null) {
            return ServerStartResult.Started(existing)
        }

        _state.value = ServerState.Starting
        runCatching { store.clearAll() }

        val addresses = runCatching { networkInfo.localIpv4Addresses() }.getOrDefault(emptyList())
        val hostName = runCatching { networkInfo.deviceName() }.getOrDefault("AirBoard")
        val now = currentEpochMs()
        val newSessionId = "s-" + randomHex(8)
        val pairingCode = PairingCode.generate()

        allowAnnotationUser = config.allowAnnotationByDefault
        hiddenAnnotations = false
        _annotationsHidden.value = false
        sharing = false
        startedAtMs = now
        _clientCount.value = 0
        lastHttpActivityMs = 0L
        tokenStore.clear()
        rateLimiter.clear()
        _strokes.value = StrokeSnapshot(emptyList(), 0L)

        val baseSession = SessionInfo(
            sessionId = newSessionId,
            hostName = hostName,
            protocolVersion = AppConfig.PROTOCOL_VERSION,
            port = config.preferredPort,
            addresses = addresses,
            pairingCode = pairingCode,
            allowAnnotation = allowAnnotation,
            startedAtEpochMs = now,
        )

        val connectHost = if (config.bindHost == AppConfig.BIND_HOST_ALL) "127.0.0.1" else config.bindHost
        var lastError: String? = null
        for (port in config.portRange) {
            // CIO 引擎的端口绑定在后台协程中完成（冲突异常不会同步抛出），因此先同步探测端口是否可绑定
            if (!probeTcpPortAvailable(config.bindHost, port)) {
                lastError = "端口 $port 已被占用"
                continue
            }
            val newEngine = try {
                embeddedServer(CIO, port = port, host = config.bindHost) {
                    airBoardModule()
                }
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
                null
            } ?: continue

            try {
                newEngine.start(wait = false)
                if (!waitUntilAccepting(connectHost, port)) {
                    runCatching { newEngine.stop(0, 0) }
                    lastError = "端口 $port 未能在限定时间内开始监听"
                    continue
                }
                engine = newEngine
                actualPort = port
                session = baseSession.copy(port = port)
                _state.value = ServerState.Running
                _status.value = buildStatus()
                startStatusTicker()
                return ServerStartResult.Started(session ?: baseSession)
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
                runCatching { newEngine.stop(0, 0) }
            }
        }

        val reason = "无法在端口 ${config.portRange.first}..${config.portRange.last} 启动本地服务：${lastError ?: "所有端口均被占用"}"
        _state.value = ServerState.Error(reason)
        _status.value = ServerStatus(port = config.preferredPort, addresses = addresses)
        return ServerStartResult.Failure(reason)
    }

    override suspend fun stop() {
        val current = _state.value
        if (current is ServerState.Stopped) {
            frameCache.clear()
            return
        }
        _state.value = ServerState.Stopping
        statusTicker?.cancel()
        statusTicker = null

        stateMutex.withLock {
            val snapshot = clients.values.toList()
            clients.clear()
            _clientCount.value = 0
            for (conn in snapshot) {
                // 服务端停止：按协议以 1001 Going Away 关闭所有客户端连接
                conn.outgoing.trySend(Outgoing.Close(AppConfig.WS_CLOSE_GOING_AWAY, "server stopping"))
                conn.outgoing.close()
            }
            _strokes.value = StrokeSnapshot(emptyList(), 0L)
        }

        val currentEngine = engine
        engine = null
        withContext(NonCancellable) {
            runCatching { currentEngine?.stop(200, 800) }
        }

        session = null
        allowAnnotationUser = true
        hiddenAnnotations = false
        _annotationsHidden.value = false
        sharing = false
        lastHttpActivityMs = 0L
        tokenStore.clear()
        rateLimiter.clear()
        frameCache.clear()
        _status.value = ServerStatus(port = actualPort, addresses = emptyList())
        _state.value = ServerState.Stopped
    }

    override suspend fun currentStatus(): ServerStatus = buildStatus()

    override fun lastHttpActivityEpochMs(): Long = lastHttpActivityMs

    private suspend fun waitUntilAccepting(host: String, port: Int): Boolean {
        repeat(20) {
            if (probeTcpConnect(host, port, timeoutMs = 100)) return true
            delay(50L)
        }
        return false
    }

    override fun setSharing(sharing: Boolean) {
        this.sharing = sharing
        scope.launch { refreshStatus() }
    }

    override suspend fun setAllowAnnotation(allowed: Boolean) {
        stateMutex.withLock {
            allowAnnotationUser = allowed
            applyAnnotationPermissionLocked()
        }
        refreshStatus()
    }

    override suspend fun setAnnotationsHidden(hidden: Boolean) {
        stateMutex.withLock {
            hiddenAnnotations = hidden
            _annotationsHidden.value = hidden
            applyAnnotationPermissionLocked()
        }
        refreshStatus()
    }

    /**
     * 调用方必须持有 [stateMutex]。
     * 按 `allowAnnotationUser × hiddenAnnotations` 推导有效权限并广播 permission_update：
     * - 有效 `allowAnnotation=false` 时，先强制结束全部进行中笔画（含发起端本地笔画），再广播；
     * - `annotationsVisible = !hiddenAnnotations`（默认 true 时序列化由 encodeDefaults=false 省略）。
     * 隐藏批注层不修改 `allowAnnotationUser`，因此恢复时自动回到用户先前设置。
     */
    private suspend fun applyAnnotationPermissionLocked() {
        val effectiveAllow = allowAnnotationUser && !hiddenAnnotations
        val visible = !hiddenAnnotations
        if (!effectiveAllow) {
            // 先强制结束全部进行中笔画：每结束一条 revision + 1，并向全部客户端（含所有者）广播 end
            val result = store.finishActiveStrokes()
            val finished = result.finishedStrokes
            if (finished.isNotEmpty()) {
                val finalRevision = result.revision
                finished.forEachIndexed { index, stroke ->
                    val point = stroke.points.lastOrNull()
                    if (point != null) {
                        val strokeRevision = finalRevision - (finished.size - 1 - index)
                        val relay = DrawRelayMessage(
                            event = DrawEvent.END,
                            strokeId = stroke.strokeId,
                            clientId = stroke.clientId,
                            point = point,
                            revision = strokeRevision,
                        )
                        broadcastLocked(encodeMessage(relay), excludeClientId = null)
                    }
                }
                _strokes.value = store.snapshot()
            }
        }
        val update = PermissionUpdateMessage(
            allowAnnotation = effectiveAllow,
            revision = store.currentRevision(),
            annotationsVisible = visible,
        )
        broadcastLocked(encodeMessage(update), excludeClientId = null)
    }

    // ------------------------------------------------------------------------
    // HTTP 路由
    // ------------------------------------------------------------------------

    private fun Application.airBoardModule() {
        // 服务端 WS 心跳探活（Ktor 3.0.3 WebSocketOptions：pingPeriodMillis / timeoutMillis，单位 ms）：
        // 客户端静默断开（Wi-Fi 掉线/进程冻结/无 FIN/RST）时 ws.incoming 不会关闭，会话协程永久挂起、
        // clients 表与 clientCount 残留；20s 周期 ping + 60s 超时后服务端主动关闭连接 → finally 清理
        // → clientCount 回落，恢复“无客户端暂停采集”。
        install(WebSockets) {
            pingPeriodMillis = 20_000L
            timeoutMillis = 60_000L
        }
        routing {
            get("/") { handleIndexPage(call) }
            get("/index.html") { handleIndexPage(call) }
            get("/frame.jpg") { handleFrame(call) }
            get("/status") { handleStatus(call) }
            webSocket("/ws") { handleWebSocket(this) }
            // 兜底路由：处理 404 / 405 / 非升级的 /ws（426）
            route("/{...}") {
                handle { handleFallback(call) }
            }
        }
    }

    private suspend fun handleIndexPage(call: ApplicationCall) {
        val token = tokenStore.issue()
        val html = WebAssets.INDEX_HTML.replace(WebAssets.FRAME_TOKEN_PLACEHOLDER, token)
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respondText(html, ContentType.parse(AppConfig.CONTENT_TYPE_HTML), HttpStatusCode.OK)
    }

    private suspend fun handleFrame(call: ApplicationCall) {
        lastHttpActivityMs = currentEpochMs()
        val token = call.request.queryParameters["token"]
        if (token.isNullOrEmpty() || !tokenStore.isValid(token)) {
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondText(INVALID_TOKEN_JSON, ContentType.parse(AppConfig.CONTENT_TYPE_JSON), HttpStatusCode.Forbidden)
            return
        }
        call.response.header(HttpHeaders.CacheControl, "no-store, no-cache, must-revalidate")
        call.response.header(HttpHeaders.Pragma, "no-cache")
        val frame = frameCache.latest()
        if (frame == null) {
            call.response.header(HttpHeaders.RetryAfter, "1")
            call.respondText(FRAME_NOT_READY_JSON, ContentType.parse(AppConfig.CONTENT_TYPE_JSON), HttpStatusCode.ServiceUnavailable)
            return
        }
        call.response.header("X-Frame-Seq", frame.seq.toString())
        call.response.header("X-Frame-Width", frame.width.toString())
        call.response.header("X-Frame-Height", frame.height.toString())
        call.respondBytes(frame.bytes, ContentType.parse(AppConfig.CONTENT_TYPE_JPEG), HttpStatusCode.OK)
    }

    private suspend fun handleStatus(call: ApplicationCall) {
        lastHttpActivityMs = currentEpochMs()
        val status = buildStatus()
        _status.value = status
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respondText(StatusJson.encodeToString(status), ContentType.parse(AppConfig.CONTENT_TYPE_JSON), HttpStatusCode.OK)
    }

    private suspend fun handleFallback(call: ApplicationCall) {
        val path = call.request.path()
        val method = call.request.httpMethod
        call.response.header(HttpHeaders.CacheControl, "no-store")
        if (path == "/ws" && method == HttpMethod.Get) {
            call.respondText(UPGRADE_REQUIRED_JSON, ContentType.parse(AppConfig.CONTENT_TYPE_JSON), HttpStatusCode.UpgradeRequired)
            return
        }
        val knownPaths = setOf("/", "/index.html", "/frame.jpg", "/status", "/ws")
        if (path in knownPaths && method != HttpMethod.Get && method != HttpMethod.Head) {
            call.response.header(HttpHeaders.Allow, "GET")
            call.respondText(METHOD_NOT_ALLOWED_JSON, ContentType.parse(AppConfig.CONTENT_TYPE_JSON), HttpStatusCode.MethodNotAllowed)
            return
        }
        call.respondText(NOT_FOUND_JSON, ContentType.parse(AppConfig.CONTENT_TYPE_JSON), HttpStatusCode.NotFound)
    }

    // ------------------------------------------------------------------------
    // WebSocket 会话
    // ------------------------------------------------------------------------

    private sealed interface AuthOutcome {
        data class Success(val hello: HelloMessage) : AuthOutcome
        data class Reject(val code: ErrorCode, val message: String, val closeCode: Int) : AuthOutcome
    }

    private class ClientConnection(
        val clientId: String,
        val name: String,
        val outgoing: Channel<Outgoing>,
    ) {
        /** 连接失效回调（由会话协程注入：取消会话 Job 以立即断开连接并触发 finally 清理）。 */
        var onInvalidated: (() -> Unit)? = null

        /** 尝试入队一条出站消息；队列已满/已关闭时判定连接失效并返回 false（不阻塞、不抛异常）。 */
        fun trySend(message: Outgoing): Boolean {
            if (outgoing.trySend(message).isSuccess) return true
            invalidate()
            return false
        }

        /**
         * 标记连接失效：幂等关闭出站队列（[Channel.close] 仅在首次关闭时返回 true），
         * 并触发 [onInvalidated] 取消会话。慢客户端的写协程可能已阻塞在发送上，
         * 不能再依赖 Close 帧；直接取消会话让客户端以断开重连 + `state_snapshot` 自愈。
         */
        fun invalidate() {
            if (!outgoing.close()) return
            onInvalidated?.invoke()
        }
    }

    private sealed interface Outgoing {
        data class Text(val json: String) : Outgoing
        data class Close(val code: Int, val reason: String) : Outgoing
    }

    private suspend fun handleWebSocket(ws: DefaultWebSocketServerSession) = coroutineScope {
        val sessionScope = this
        val remoteHost = runCatching { ws.call.request.local.remoteHost }.getOrDefault("unknown")
        val outgoing = Channel<Outgoing>(outgoingCapacity)
        val writerJob = launch {
            try {
                for (message in outgoing) {
                    when (message) {
                        is Outgoing.Text -> runCatching { ws.send(Frame.Text(message.json)) }
                        is Outgoing.Close -> {
                            runCatching { ws.close(CloseReason(message.code.toShort(), message.reason)) }
                            break
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // 发送失败（连接已断开）：结束写协程
            }
        }

        var connection: ClientConnection? = null
        try {
            when (val auth = awaitHello(ws, remoteHost)) {
                is AuthOutcome.Reject -> {
                    outgoing.trySend(Outgoing.Text(encodeMessage(ErrorMessage(code = auth.code, message = auth.message))))
                    outgoing.trySend(Outgoing.Close(auth.closeCode, auth.code.name.lowercase()))
                    outgoing.close()
                    withContext(NonCancellable) { runCatching { writerJob.join() } }
                    return@coroutineScope
                }
                is AuthOutcome.Success -> {
                    val hello = auth.hello
                    // 保留发起端本地固定 clientId（Android 悬浮层 / PC 置顶批注层）：浏览器在 hello 中声明这些 ID
                    // 时重新分配随机 ID，避免顶替/越权撤销本地笔画
                    val pendingClientId = hello.clientId
                        ?.takeIf { isValidClientId(it) && !AppConfig.isLocalClientId(it) }
                        ?: generateClientId()
                    val name = hello.name?.trim()?.take(AppConfig.MAX_CLIENT_NAME_LENGTH)
                        ?.takeIf { it.isNotEmpty() } ?: DEFAULT_CLIENT_NAME
                    val newConnection = ClientConnection(pendingClientId, name, outgoing)
                    // 出站队列溢出/已关闭时主动取消本会话（断开连接、finally 清理 clients），客户端重连以 state_snapshot 自愈
                    newConnection.onInvalidated = {
                        sessionScope.cancel(CancellationException("outgoing queue overflow"))
                    }

                    stateMutex.withLock {
                        val old = clients[pendingClientId]
                        if (old != null) {
                            // 同一 clientId 接管：通知旧连接 SUPERSEDED 并以 4003 关闭
                            old.outgoing.trySend(
                                Outgoing.Text(encodeMessage(ErrorMessage(code = ErrorCode.SUPERSEDED, message = "会话已在另一页面打开"))),
                            )
                            old.outgoing.trySend(Outgoing.Close(AppConfig.WS_CLOSE_SUPERSEDED, "superseded"))
                            old.outgoing.close()
                        }
                        clients[pendingClientId] = newConnection
                        _clientCount.value = clients.size
                        connection = newConnection

                        val snapshot = store.snapshot()
                        val currentSession = session
                        val snapshotMessage = StateSnapshotMessage(
                            protocolVersion = AppConfig.PROTOCOL_VERSION,
                            sessionId = currentSession?.sessionId ?: "",
                            clientId = pendingClientId,
                            revision = snapshot.revision,
                            allowAnnotation = allowAnnotation,
                            hostName = currentSession?.hostName ?: AppConfig.APP_NAME,
                            clients = clients.values.map { ClientInfo(clientId = it.clientId, name = it.name) },
                            strokes = snapshot.strokes,
                        )
                        newConnection.trySend(Outgoing.Text(encodeMessage(snapshotMessage)))
                        if (hiddenAnnotations) {
                            // 批注层隐藏期间新接入/重连的浏览器：快照后立即补发 permission_update，
                            // 使其隐藏 canvas 标注并进入只读；state_snapshot 既有字段语义保持不变。
                            val permission = PermissionUpdateMessage(
                                allowAnnotation = allowAnnotation,
                                revision = snapshot.revision,
                                annotationsVisible = annotationsVisible,
                            )
                            newConnection.trySend(Outgoing.Text(encodeMessage(permission)))
                        }
                        _strokes.value = snapshot
                    }
                    refreshStatus()
                }
            }

            val conn = connection ?: return@coroutineScope
            for (frame in ws.incoming) {
                when (frame) {
                    is Frame.Text -> {
                        val text = frame.readText()
                        if (text.encodeToByteArray().size > AppConfig.MAX_MESSAGE_BYTES) {
                            conn.outgoing.trySend(
                                Outgoing.Text(
                                    encodeMessage(
                                        ErrorMessage(
                                            code = ErrorCode.MESSAGE_TOO_LARGE,
                                            message = "单条消息超过 64 KiB 上限",
                                            revision = store.currentRevision(),
                                        ),
                                    ),
                                ),
                            )
                            conn.outgoing.trySend(Outgoing.Close(AppConfig.WS_CLOSE_MESSAGE_TOO_LARGE, "message too large"))
                            conn.outgoing.close()
                            break
                        }
                        handleClientText(conn, text)
                    }
                    is Frame.Binary -> sendErrorTo(conn, ErrorCode.INVALID_MESSAGE, "不支持二进制帧")
                    is Frame.Close -> break
                    else -> Unit
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            runCatching {
                outgoing.trySend(
                    Outgoing.Text(encodeMessage(ErrorMessage(code = ErrorCode.INTERNAL_ERROR, message = "服务端内部错误"))),
                )
                outgoing.trySend(Outgoing.Close(AppConfig.WS_CLOSE_INTERNAL_ERROR, "internal error"))
            }
        } finally {
            outgoing.close()
            // 会话可能因慢客户端失效被取消（sessionScope.cancel）：清理必须放在 NonCancellable 中，
            // 否则 stateMutex.withLock 会因协程已取消而跳过，导致 clients 残留死连接。
            withContext(NonCancellable) {
                runCatching { writerJob.join() }
                val current = connection
                if (current != null) {
                    stateMutex.withLock {
                        if (clients[current.clientId] === current) {
                            clients.remove(current.clientId)
                            _clientCount.value = clients.size
                        }
                    }
                    runCatching { refreshStatus() }
                }
            }
        }
    }

    private suspend fun awaitHello(ws: DefaultWebSocketServerSession, remoteHost: String): AuthOutcome {
        val firstFrame = withTimeoutOrNull(helloTimeoutMs) { ws.incoming.receive() }
            ?: return AuthOutcome.Reject(
                ErrorCode.HELLO_TIMEOUT,
                if (helloTimeoutMs == AppConfig.WS_HELLO_TIMEOUT_MS) {
                    "连接后 5 秒内未发送 hello"
                } else {
                    "连接后 ${helloTimeoutMs} ms 内未发送 hello"
                },
                AppConfig.WS_CLOSE_HELLO_TIMEOUT,
            )
        val text = when (firstFrame) {
            is Frame.Text -> firstFrame.readText()
            is Frame.Binary -> return AuthOutcome.Reject(
                ErrorCode.NOT_AUTHENTICATED,
                "首条消息必须为 hello 文本消息",
                AppConfig.WS_CLOSE_AUTH_FAILED,
            )
            else -> return AuthOutcome.Reject(
                ErrorCode.NOT_AUTHENTICATED,
                "首条消息必须为 hello",
                AppConfig.WS_CLOSE_AUTH_FAILED,
            )
        }
        if (text.encodeToByteArray().size > AppConfig.MAX_MESSAGE_BYTES) {
            return AuthOutcome.Reject(
                ErrorCode.MESSAGE_TOO_LARGE,
                "单条消息超过 64 KiB 上限",
                AppConfig.WS_CLOSE_MESSAGE_TOO_LARGE,
            )
        }
        val message: ProtocolMessage = try {
            decodeMessage<ProtocolMessage>(text)
        } catch (t: Throwable) {
            return AuthOutcome.Reject(ErrorCode.INVALID_MESSAGE, "消息不是合法 JSON 或缺少必需字段", AppConfig.WS_CLOSE_POLICY_VIOLATION)
        }
        if (message !is HelloMessage) {
            return AuthOutcome.Reject(ErrorCode.NOT_AUTHENTICATED, "首条消息必须为 hello", AppConfig.WS_CLOSE_AUTH_FAILED)
        }
        if (message.protocolVersion != AppConfig.PROTOCOL_VERSION) {
            return AuthOutcome.Reject(
                ErrorCode.UNSUPPORTED_VERSION,
                "不支持的协议版本：${message.protocolVersion}",
                AppConfig.WS_CLOSE_AUTH_FAILED,
            )
        }
        if (rateLimiter.isBlocked(remoteHost)) {
            return AuthOutcome.Reject(
                ErrorCode.RATE_LIMITED,
                "认证失败次数过多，请稍后再试",
                AppConfig.WS_CLOSE_RATE_LIMITED,
            )
        }
        val current = session
        val codeOk = current != null &&
            PairingCode.isValid(message.code) &&
            PairingCode.matches(current.pairingCode, message.code)
        if (!codeOk) {
            rateLimiter.recordFailure(remoteHost)
            return AuthOutcome.Reject(ErrorCode.INVALID_CODE, "配对码不正确", AppConfig.WS_CLOSE_AUTH_FAILED)
        }
        rateLimiter.clearFailures(remoteHost)
        return AuthOutcome.Success(message)
    }

    private suspend fun handleClientText(conn: ClientConnection, text: String) {
        val message: ProtocolMessage = try {
            decodeMessage<ProtocolMessage>(text)
        } catch (t: Throwable) {
            sendErrorTo(conn, ErrorCode.INVALID_MESSAGE, "消息不是合法 JSON 或缺少必需字段")
            return
        }
        when (message) {
            is HelloMessage -> sendErrorTo(conn, ErrorCode.INVALID_MESSAGE, "已完成认证，不能重复发送 hello")
            is ServerMessage -> sendErrorTo(conn, ErrorCode.INVALID_MESSAGE, "客户端不能发送服务端消息")
            is DrawStartMessage -> ifAnnotationAllowed(conn) { handleDrawStart(conn, message) }
            is DrawMoveMessage -> ifAnnotationAllowed(conn) { handleDrawMove(conn, message) }
            is DrawEndMessage -> ifAnnotationAllowed(conn) { handleDrawEnd(conn, message) }
            is UndoMessage -> ifAnnotationAllowed(conn) { handleUndo(conn, message) }
            is ClearAllMessage -> ifAnnotationAllowed(conn) { handleClearAll(conn) }
        }
    }

    private suspend fun ifAnnotationAllowed(conn: ClientConnection, block: suspend () -> Unit) {
        if (!allowAnnotation) {
            sendErrorTo(conn, ErrorCode.ANNOTATION_DISABLED, "发起端已暂停浏览器标注")
            return
        }
        block()
    }

    private suspend fun handleDrawStart(conn: ClientConnection, message: DrawStartMessage) {
        stateMutex.withLock {
            when (
                val result = store.startStroke(
                    strokeId = message.strokeId,
                    clientId = conn.clientId,
                    tool = message.tool,
                    lineWidth = message.lineWidth,
                    point = message.point,
                    color = AppConfig.normalizeStrokeColor(message.color),
                )
            ) {
                is StartStrokeResult.Started -> {
                    val stroke = result.stroke
                    _strokes.value = store.snapshot()
                    val relay = DrawRelayMessage(
                        event = DrawEvent.START,
                        strokeId = stroke.strokeId,
                        clientId = stroke.clientId,
                        point = stroke.points.first(),
                        revision = result.revision,
                        tool = stroke.tool,
                        lineWidth = stroke.lineWidth,
                        color = stroke.color,
                    )
                    broadcastLocked(encodeMessage(relay), excludeClientId = conn.clientId)
                }
                is StartStrokeResult.Duplicate -> Unit
                is StartStrokeResult.IdConflict -> sendErrorToLocked(
                    conn,
                    ErrorCode.STROKE_ID_CONFLICT,
                    "strokeId 已被其他客户端占用",
                    result.revision,
                )
                is StartStrokeResult.LimitReached -> sendErrorToLocked(
                    conn,
                    ErrorCode.STROKE_LIMIT_REACHED,
                    "标注数量已达上限（${AppConfig.MAX_STROKES}），请撤销或清空后再试",
                    result.revision,
                )
                is StartStrokeResult.Rejected -> sendErrorToLocked(conn, result.code, result.message, store.currentRevision())
            }
        }
    }

    private suspend fun handleDrawMove(conn: ClientConnection, message: DrawMoveMessage) {
        stateMutex.withLock {
            when (val result = store.appendPoint(message.strokeId, conn.clientId, message.point)) {
                is AppendPointResult.Appended -> {
                    val stroke = result.stroke
                    _strokes.value = store.snapshot()
                    val relay = DrawRelayMessage(
                        event = DrawEvent.MOVE,
                        strokeId = stroke.strokeId,
                        clientId = stroke.clientId,
                        point = stroke.points.last(),
                        revision = result.revision,
                    )
                    broadcastLocked(encodeMessage(relay), excludeClientId = conn.clientId)
                }
                AppendPointResult.NoOp -> Unit
                AppendPointResult.NotOwned -> sendErrorToLocked(
                    conn,
                    ErrorCode.STROKE_NOT_OWNED,
                    "该笔画不属于当前客户端",
                    store.currentRevision(),
                )
                is AppendPointResult.Rejected -> sendErrorToLocked(conn, result.code, result.message, store.currentRevision())
            }
        }
    }

    private suspend fun handleDrawEnd(conn: ClientConnection, message: DrawEndMessage) {
        stateMutex.withLock {
            when (val result = store.finishStroke(message.strokeId, conn.clientId, message.point)) {
                is FinishStrokeResult.Finished -> {
                    val stroke = result.stroke
                    _strokes.value = store.snapshot()
                    val relay = DrawRelayMessage(
                        event = DrawEvent.END,
                        strokeId = stroke.strokeId,
                        clientId = stroke.clientId,
                        point = stroke.points.last(),
                        revision = result.revision,
                    )
                    broadcastLocked(encodeMessage(relay), excludeClientId = conn.clientId)
                }
                FinishStrokeResult.NoOp -> Unit
                FinishStrokeResult.NotOwned -> sendErrorToLocked(
                    conn,
                    ErrorCode.STROKE_NOT_OWNED,
                    "该笔画不属于当前客户端",
                    store.currentRevision(),
                )
                is FinishStrokeResult.Rejected -> sendErrorToLocked(conn, result.code, result.message, store.currentRevision())
            }
        }
    }

    private suspend fun handleUndo(conn: ClientConnection, message: UndoMessage) {
        stateMutex.withLock {
            when (val result = store.undo(conn.clientId, message.targetStrokeId)) {
                is UndoResult.Undone -> {
                    _strokes.value = store.snapshot()
                    val ack = UndoAckMessage(
                        removedStrokeId = result.removedStrokeId,
                        clientId = conn.clientId,
                        revision = result.revision,
                    )
                    broadcastLocked(encodeMessage(ack), excludeClientId = null)
                }
                is UndoResult.Nothing -> {
                    val ack = UndoAckMessage(
                        removedStrokeId = null,
                        clientId = conn.clientId,
                        revision = result.revision,
                    )
                    conn.trySend(Outgoing.Text(encodeMessage(ack)))
                }
            }
        }
    }

    private suspend fun handleClearAll(conn: ClientConnection) {
        stateMutex.withLock {
            val result = store.clearAll()
            _strokes.value = store.snapshot()
            val ack = ClearAckMessage(by = conn.clientId, revision = result.revision)
            broadcastLocked(encodeMessage(ack), excludeClientId = null)
        }
    }

    // ------------------------------------------------------------------------
    // 发起端本地提交（Android 悬浮层 / PC 桌面置顶批注层）：与 WS 路径共用 StrokeStore + 广播，
    // clientId 由调用方指定（默认 android-overlay，PC 置顶层传 desktop-overlay）
    // ------------------------------------------------------------------------

    override suspend fun submitLocalDrawStart(
        strokeId: String,
        tool: Tool,
        lineWidth: Int,
        point: Point,
        clientId: String,
        color: String,
    ) {
        stateMutex.withLock {
            when (
                val result = store.startStroke(
                    strokeId = strokeId,
                    clientId = clientId,
                    tool = tool,
                    lineWidth = lineWidth,
                    point = point,
                    color = AppConfig.normalizeStrokeColor(color),
                )
            ) {
                is StartStrokeResult.Started -> {
                    val stroke = result.stroke
                    _strokes.value = store.snapshot()
                    val relay = DrawRelayMessage(
                        event = DrawEvent.START,
                        strokeId = stroke.strokeId,
                        clientId = stroke.clientId,
                        point = stroke.points.first(),
                        revision = result.revision,
                        tool = stroke.tool,
                        lineWidth = stroke.lineWidth,
                        color = stroke.color,
                    )
                    // 本地提交没有对应的 WS 连接，向全部已认证客户端广播（等价 excludeClientId = null）
                    broadcastLocked(encodeMessage(relay), excludeClientId = null)
                }
                // 幂等 / 冲突 / 上限 / 非法参数：本地无 WS 接收方，忽略即可（结果不影响本地渲染）
                else -> Unit
            }
        }
    }

    override suspend fun submitLocalDrawMove(strokeId: String, point: Point, clientId: String) {
        stateMutex.withLock {
            when (val result = store.appendPoint(strokeId, clientId, point)) {
                is AppendPointResult.Appended -> {
                    val stroke = result.stroke
                    _strokes.value = store.snapshot()
                    val relay = DrawRelayMessage(
                        event = DrawEvent.MOVE,
                        strokeId = stroke.strokeId,
                        clientId = stroke.clientId,
                        point = stroke.points.last(),
                        revision = result.revision,
                    )
                    broadcastLocked(encodeMessage(relay), excludeClientId = null)
                }
                else -> Unit
            }
        }
    }

    override suspend fun submitLocalDrawEnd(strokeId: String, point: Point, clientId: String) {
        stateMutex.withLock {
            when (val result = store.finishStroke(strokeId, clientId, point)) {
                is FinishStrokeResult.Finished -> {
                    val stroke = result.stroke
                    _strokes.value = store.snapshot()
                    val relay = DrawRelayMessage(
                        event = DrawEvent.END,
                        strokeId = stroke.strokeId,
                        clientId = stroke.clientId,
                        point = stroke.points.last(),
                        revision = result.revision,
                    )
                    broadcastLocked(encodeMessage(relay), excludeClientId = null)
                }
                else -> Unit
            }
        }
    }

    override suspend fun submitLocalUndo(clientId: String) {
        stateMutex.withLock {
            when (val result = store.undo(clientId, null)) {
                is UndoResult.Undone -> {
                    _strokes.value = store.snapshot()
                    val ack = UndoAckMessage(
                        removedStrokeId = result.removedStrokeId,
                        clientId = clientId,
                        revision = result.revision,
                    )
                    broadcastLocked(encodeMessage(ack), excludeClientId = null)
                }
                is UndoResult.Nothing -> Unit
            }
        }
    }

    override suspend fun submitLocalClear(clientId: String) {
        stateMutex.withLock {
            val result = store.clearAll()
            _strokes.value = store.snapshot()
            val ack = ClearAckMessage(by = clientId, revision = result.revision)
            broadcastLocked(encodeMessage(ack), excludeClientId = null)
        }
    }

    /** 调用方必须持有 [stateMutex]；入队失败的连接由 [ClientConnection.trySend] 判定失效并关闭。 */
    private fun broadcastLocked(json: String, excludeClientId: String?) {
        val message = Outgoing.Text(json)
        for (conn in clients.values) {
            if (excludeClientId != null && conn.clientId == excludeClientId) continue
            conn.trySend(message)
        }
    }

    private fun sendErrorToLocked(conn: ClientConnection, code: ErrorCode, message: String, revision: Long) {
        val error = ErrorMessage(code = code, message = message, revision = revision)
        conn.trySend(Outgoing.Text(encodeMessage(error)))
    }

    private suspend fun sendErrorTo(conn: ClientConnection, code: ErrorCode, message: String) {
        val revision = store.currentRevision()
        val error = ErrorMessage(code = code, message = message, revision = revision)
        conn.trySend(Outgoing.Text(encodeMessage(error)))
    }

    // ------------------------------------------------------------------------
    // 状态辅助
    // ------------------------------------------------------------------------

    private suspend fun buildStatus(): ServerStatus {
        val frame = frameCache.latest()
        val currentSession = session
        val running = _state.value is ServerState.Running
        return ServerStatus(
            app = AppConfig.APP_NAME,
            version = AppConfig.APP_VERSION,
            protocolVersion = AppConfig.PROTOCOL_VERSION,
            running = running,
            sharing = sharing && running,
            frameAvailable = frame != null,
            frameSeq = frame?.seq ?: 0L,
            frameWidth = frame?.width ?: 0,
            frameHeight = frame?.height ?: 0,
            clients = _clientCount.value,
            allowAnnotation = allowAnnotation,
            port = actualPort,
            addresses = currentSession?.addresses ?: emptyList(),
            uptimeMs = if (running && startedAtMs > 0L) (currentEpochMs() - startedAtMs).coerceAtLeast(0L) else 0L,
        )
    }

    private suspend fun refreshStatus() {
        _status.value = buildStatus()
    }

    private fun startStatusTicker() {
        statusTicker?.cancel()
        statusTicker = scope.launch {
            while (isActive) {
                if (_state.value !is ServerState.Running) break
                refreshStatus()
                delay(STATUS_TICK_MS)
            }
        }
    }

    private fun generateClientId(): String {
        // "c-" + 8 位十六进制随机串（总长 10，满足 ^[A-Za-z0-9_-]{8,64}$）
        var candidate = "c-" + randomHex(8)
        var tries = 0
        while (clients.containsKey(candidate) && tries < 8) {
            candidate = "c-" + randomHex(8)
            tries += 1
        }
        return candidate
    }

    private companion object {
        const val STATUS_TICK_MS: Long = 250L
        const val DEFAULT_CLIENT_NAME: String = "浏览器"
    }
}
