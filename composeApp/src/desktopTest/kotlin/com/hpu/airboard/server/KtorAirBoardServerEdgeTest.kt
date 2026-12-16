package com.hpu.airboard.server

import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.platform.createLocalNetworkInfo
import com.hpu.airboard.protocol.SessionInfo
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.net.URI
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 协议边界自动化测试（Desktop JVM，真实监听 127.0.0.1）。
 *
 * 对照 protocol/PROTOCOL.md 第 5.8 节错误码/关闭码表，逐项断言 6 个边界：
 * 1. HELLO_TIMEOUT：握手超时 → error(HELLO_TIMEOUT) + 关闭 4002；
 * 2. MESSAGE_TOO_LARGE：单条文本 > 64 KiB → error(MESSAGE_TOO_LARGE) + 关闭 4004；
 * 3. NOT_AUTHENTICATED：首条消息非 hello（此处为 draw_start）→ error + 关闭 4001，不写入 StrokeStore；
 * 4. UNSUPPORTED_VERSION：hello.protocolVersion != 1 → error + 关闭 4001，无 state_snapshot；
 * 5. STROKE_NOT_OWNED：B 对 A 的进行中笔画发送 draw_move / draw_end → error，状态不变；
 * 6. 二进制帧：已认证连接收到 INVALID_MESSAGE 且保持连接；握手阶段二进制帧按 NOT_AUTHENTICATED / 4001 处理。
 *
 * HELLO_TIMEOUT 使用真实 5000 ms 约定的常量断言 + 服务端可注入的短超时（仅测试路径缩短等待），
 * 避免测试用例耗时过长，同时生产默认值仍为 [AppConfig.WS_HELLO_TIMEOUT_MS]。
 */
class KtorAirBoardServerEdgeTest {

    private val httpBasePort: Int = 25000 + Random.nextInt(300) * 10

    private data class RunningServer(val server: KtorAirBoardServer, val session: SessionInfo)

    private fun startServer(
        helloTimeoutMs: Long = AppConfig.WS_HELLO_TIMEOUT_MS,
        preferredPort: Int = httpBasePort,
    ): RunningServer {
        val server = KtorAirBoardServer(
            networkInfo = createLocalNetworkInfo(),
            helloTimeoutMs = helloTimeoutMs,
        )
        val result = runBlocking {
            server.start(ServerConfig(bindHost = "127.0.0.1", preferredPort = preferredPort, portAttempts = 20))
        }
        val started = result as? ServerStartResult.Started ?: fail("服务启动失败：$result")
        return RunningServer(server, started.session)
    }

    private fun wsUri(session: SessionInfo): URI = URI.create("ws://127.0.0.1:${session.port}/ws")

    private fun helloJson(code: String, name: String = "边界测试端", version: Int = 1): String =
        """{"type":"hello","protocolVersion":$version,"code":"$code","name":"$name"}"""

    private fun connectAuthed(session: SessionInfo, name: String): TestWsClient {
        val client = TestWsClient(wsUri(session)).connect()
        client.send(helloJson(session.pairingCode, name))
        client.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
        return client
    }

    // ------------------------------------------------------------------------
    // 1. HELLO_TIMEOUT / 4002
    // ------------------------------------------------------------------------

    @Test
    fun helloTimeoutSendsErrorAndClosesWith4002() = runBlocking {
        assertEquals(5_000L, AppConfig.WS_HELLO_TIMEOUT_MS, "协议约定 hello 超时为 5000 ms")
        assertEquals(4002, AppConfig.WS_CLOSE_HELLO_TIMEOUT)

        val running = startServer(helloTimeoutMs = 500L)
        val raw = TestWsClient(wsUri(running.session)).connect()
        try {
            // 连接后不发送任何消息
            val error = raw.awaitMessage(timeoutMs = 4_000) { it.contains("\"type\":\"error\"") }
            assertTrue(error.contains("\"code\":\"HELLO_TIMEOUT\""), error)
            assertFalse(raw.messages.any { it.contains("state_snapshot") }, "超时连接不应收到 state_snapshot")
            assertEquals(4002, raw.awaitClose(timeoutMs = 3_000))
            assertTrue(running.server.strokes.value.strokes.isEmpty())
            assertEquals(0, running.server.status.value.clients, "超时连接不应登记为在线客户端")
        } finally {
            raw.abort()
            runCatching { running.server.stop() }
        }
    }

    // ------------------------------------------------------------------------
    // 2. MESSAGE_TOO_LARGE / 4004
    // ------------------------------------------------------------------------

    @Test
    fun oversizedTextFrameSendsErrorAndClosesWith4004() = runBlocking {
        val running = startServer()
        val client = connectAuthed(running.session, "超长消息端")
        try {
            val oversized = "x".repeat(AppConfig.MAX_MESSAGE_BYTES + 128)
            assertTrue(oversized.toByteArray(Charsets.UTF_8).size > AppConfig.MAX_MESSAGE_BYTES)

            client.send(oversized)
            val error = client.awaitMessage(timeoutMs = 5_000) { it.contains("\"type\":\"error\"") }
            assertTrue(error.contains("\"code\":\"MESSAGE_TOO_LARGE\""), error)
            assertEquals(4004, client.awaitClose(timeoutMs = 3_000))
            assertTrue(running.server.strokes.value.strokes.isEmpty(), "超长消息不得改变 StrokeStore 状态")
        } finally {
            client.abort()
            runCatching { running.server.stop() }
        }
    }

    // ------------------------------------------------------------------------
    // 3. NOT_AUTHENTICATED / 4001（首条非 hello，且不写入状态）
    // ------------------------------------------------------------------------

    @Test
    fun firstNonHelloMessageIsRejectedWithoutMutatingState() = runBlocking {
        val running = startServer()
        val uri = wsUri(running.session)
        val raw = TestWsClient(uri).connect()
        val strokeId = "edge-unauth-0001"
        try {
            raw.send("""{"type":"draw_start","strokeId":"$strokeId","tool":"pen","lineWidth":4,"point":{"x":0.2,"y":0.3}}""")
            val error = raw.awaitMessage { it.contains("\"type\":\"error\"") }
            assertTrue(error.contains("\"code\":\"NOT_AUTHENTICATED\""), error)
            assertFalse(raw.messages.any { it.contains("state_snapshot") }, "未认证连接不应收到 state_snapshot")
            assertEquals(4001, raw.awaitClose())
            assertEquals(4001, AppConfig.WS_CLOSE_AUTH_FAILED)

            val snapshot = running.server.strokes.value
            assertTrue(snapshot.strokes.isEmpty(), "未认证的 draw_start 不得写入 StrokeStore")
            assertEquals(0L, snapshot.revision)

            // 正常客户端随后拿到的 state_snapshot 也不包含该 strokeId
            val observer = connectAuthed(running.session, "观察端")
            try {
                observer.send("""{"type":"undo"}""") // 仅用于确认连接可用
                observer.awaitMessage { it.contains("\"type\":\"undo_ack\"") }
                val freshSnapshot = TestWsClient(uri).connect()
                try {
                    freshSnapshot.send(helloJson(running.session.pairingCode, "快照端"))
                    val snapshotText = freshSnapshot.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
                    val strokes = Json.parseToJsonElement(snapshotText).jsonObject["strokes"]!!.jsonArray
                    assertTrue(strokes.isEmpty(), "state_snapshot.strokes 应为空")
                    assertFalse(snapshotText.contains(strokeId), "快照不应包含被拒绝的 strokeId")
                } finally {
                    freshSnapshot.abort()
                }
            } finally {
                observer.abort()
            }
        } finally {
            raw.abort()
            runCatching { running.server.stop() }
        }
    }

    // ------------------------------------------------------------------------
    // 4. UNSUPPORTED_VERSION / 4001
    // ------------------------------------------------------------------------

    @Test
    fun helloWithUnsupportedProtocolVersionIsRejected() = runBlocking {
        val running = startServer()
        val raw = TestWsClient(wsUri(running.session)).connect()
        try {
            raw.send(helloJson(running.session.pairingCode, name = "版本不符端", version = 2))
            val error = raw.awaitMessage { it.contains("\"type\":\"error\"") }
            assertTrue(error.contains("\"code\":\"UNSUPPORTED_VERSION\""), error)
            assertFalse(raw.messages.any { it.contains("state_snapshot") }, "版本不符不应收到 state_snapshot")
            assertEquals(4001, raw.awaitClose())
            assertTrue(running.server.strokes.value.strokes.isEmpty())
            assertEquals(0, running.server.status.value.clients)
        } finally {
            raw.abort()
            runCatching { running.server.stop() }
        }
    }

    // ------------------------------------------------------------------------
    // 5. STROKE_NOT_OWNED（保持连接、状态不变）
    // ------------------------------------------------------------------------

    @Test
    fun strokeNotOwnedErrorLeavesStoreUnchanged() = runBlocking {
        val running = startServer()
        val a = connectAuthed(running.session, "A")
        val b = connectAuthed(running.session, "B")
        val strokeId = "edge-owned-0001"
        try {
            a.send("""{"type":"draw_start","strokeId":"$strokeId","tool":"pen","lineWidth":4,"point":{"x":0.2,"y":0.2}}""")
            val relayStart = b.awaitMessage { it.contains("draw_relay") && it.contains(strokeId) && it.contains("\"event\":\"start\"") }
            assertTrue(relayStart.contains("\"type\":\"draw_relay\""), relayStart)

            val before = running.server.strokes.value
            assertEquals(1, before.strokes.size)
            assertFalse(before.strokes.single().finished)
            assertEquals(1, before.strokes.single().points.size)

            // B 对 A 的进行中笔画发送 draw_move → STROKE_NOT_OWNED
            b.send("""{"type":"draw_move","strokeId":"$strokeId","point":{"x":0.6,"y":0.6}}""")
            val moveError = b.awaitMessage { it.contains("\"type\":\"error\"") }
            assertTrue(moveError.contains("\"code\":\"STROKE_NOT_OWNED\""), moveError)
            assertEquals(before, running.server.strokes.value, "越权 draw_move 不得改变 StrokeStore 状态")

            // B 对 A 的进行中笔画发送 draw_end → STROKE_NOT_OWNED
            b.send("""{"type":"draw_end","strokeId":"$strokeId","point":{"x":0.7,"y":0.7}}""")
            val endError = b.awaitMessage { it.contains("\"type\":\"error\"") }
            assertTrue(endError.contains("\"code\":\"STROKE_NOT_OWNED\""), endError)
            assertEquals(before, running.server.strokes.value, "越权 draw_end 不得改变 StrokeStore 状态")
            assertFalse(
                b.messages.any { it.contains("draw_relay") && it.contains(strokeId) && it.contains("\"event\":\"end\"") },
                "越权请求不得产生 draw_relay end",
            )

            // 所有者 A 仍可正常结束该笔画，B 收到合法 end 转发
            a.send("""{"type":"draw_end","strokeId":"$strokeId","point":{"x":0.25,"y":0.25}}""")
            b.awaitMessage { it.contains("draw_relay") && it.contains(strokeId) && it.contains("\"event\":\"end\"") }
            val after = running.server.strokes.value
            assertTrue(after.strokes.single().finished)
            assertEquals(2, after.strokes.single().points.size)
        } finally {
            a.abort()
            b.abort()
            runCatching { running.server.stop() }
        }
    }

    // ------------------------------------------------------------------------
    // 6. 二进制帧：已认证 INVALID_MESSAGE 且连接保持；握手阶段 NOT_AUTHENTICATED / 4001
    // ------------------------------------------------------------------------

    @Test
    fun binaryFrameIsRejectedWithoutClosingAuthenticatedConnection() = runBlocking {
        val running = startServer()
        val authed = connectAuthed(running.session, "二进制帧端")
        val raw = TestWsClient(wsUri(running.session)).connect()
        try {
            authed.sendBinary(byteArrayOf(0, 1, 2, 3))
            val error = authed.awaitMessage { it.contains("\"type\":\"error\"") }
            assertTrue(error.contains("\"code\":\"INVALID_MESSAGE\""), error)

            // 连接保持：后续文本消息仍被处理并收到回执
            authed.send("""{"type":"clear_all"}""")
            val ack = authed.awaitMessage { it.contains("\"type\":\"clear_ack\"") }
            assertTrue(ack.contains("\"type\":\"clear_ack\""), ack)
            assertTrue(running.server.strokes.value.strokes.isEmpty())

            // 握手阶段（未 hello）发送二进制帧：首条消息必须是 hello → NOT_AUTHENTICATED / 4001
            raw.sendBinary(byteArrayOf(9, 8, 7))
            val rawError = raw.awaitMessage { it.contains("\"type\":\"error\"") }
            assertTrue(rawError.contains("\"code\":\"NOT_AUTHENTICATED\""), rawError)
            assertEquals(4001, raw.awaitClose())
        } finally {
            authed.abort()
            raw.abort()
            runCatching { running.server.stop() }
        }
    }
}
