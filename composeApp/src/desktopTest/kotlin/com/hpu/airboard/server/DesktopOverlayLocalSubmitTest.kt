package com.hpu.airboard.server

import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.platform.createLocalNetworkInfo
import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.SessionInfo
import com.hpu.airboard.protocol.Tool
import com.hpu.airboard.protocol.isValidClientId
import kotlinx.coroutines.runBlocking
import java.net.URI
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * PC 桌面置顶批注层本地提交测试（Phase 3-3）：
 * 1. `clientId = desktop-overlay` 的本地 start / move / end 写入 StrokeStore 并向 WS 客户端广播；
 * 2. Android 悬浮层（android-overlay）与 PC 置顶层（desktop-overlay）的本地笔画互不影响，
 *    各自 undo 只删除自己的最近一条已完成笔画；
 * 3. 清空广播的 `by` 为 desktop-overlay；
 * 4. 浏览器 hello 声明 desktop-overlay 时会被重新分配随机 ID（与 android-overlay 同等防护）。
 */
class DesktopOverlayLocalSubmitTest {

    private val basePort: Int = 31000 + Random.nextInt(300) * 10

    private data class RunningServer(val server: KtorAirBoardServer, val session: SessionInfo)

    private fun startServer(): RunningServer {
        val server = KtorAirBoardServer(networkInfo = createLocalNetworkInfo())
        val result = runBlocking {
            server.start(ServerConfig(bindHost = "127.0.0.1", preferredPort = basePort, portAttempts = 20))
        }
        val started = result as? ServerStartResult.Started ?: fail("服务启动失败：$result")
        return RunningServer(server, started.session)
    }

    private fun wsUri(session: SessionInfo): URI = URI.create("ws://127.0.0.1:${session.port}/ws")

    private fun connectAuthed(session: SessionInfo, name: String): TestWsClient {
        val client = TestWsClient(wsUri(session)).connect()
        client.send("""{"type":"hello","protocolVersion":1,"code":"${session.pairingCode}","name":"$name"}""")
        client.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
        return client
    }

    @Test
    fun desktopLocalStrokeUsesDesktopClientIdAndBroadcasts() = runBlocking {
        val running = startServer()
        val observer = connectAuthed(running.session, "观察端")
        val strokeId = AppConfig.LOCAL_DESKTOP_OVERLAY_STROKE_PREFIX + 1
        try {
            running.server.submitLocalDrawStart(
                strokeId = strokeId,
                tool = Tool.ARROW,
                lineWidth = 8,
                point = Point(0.1f, 0.2f),
                clientId = AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID,
            )
            val started = running.server.strokes.value.strokes.single()
            assertEquals(strokeId, started.strokeId)
            assertEquals(AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID, started.clientId)
            assertFalse(started.finished)

            val relay = observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(strokeId) && it.contains("\"event\":\"start\"")
            }
            assertTrue(relay.contains("\"clientId\":\"desktop-overlay\""), relay)
            assertTrue(relay.contains("\"tool\":\"arrow\""), relay)
            assertTrue(relay.contains("\"lineWidth\":8"), relay)

            running.server.submitLocalDrawMove(
                strokeId = strokeId,
                point = Point(0.5f, 0.5f),
                clientId = AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID,
            )
            observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(strokeId) && it.contains("\"event\":\"move\"")
            }

            running.server.submitLocalDrawEnd(
                strokeId = strokeId,
                point = Point(0.9f, 0.8f),
                clientId = AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID,
            )
            observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(strokeId) && it.contains("\"event\":\"end\"")
            }

            val finished = running.server.strokes.value.strokes.single()
            assertTrue(finished.finished)
            assertEquals(Tool.ARROW, finished.tool)
            assertEquals(8, finished.lineWidth)
        } finally {
            observer.abort()
            runCatching { running.server.stop() }
        }
    }

    @Test
    fun undoRemovesOnlyRequestedClientStrokes() = runBlocking {
        val running = startServer()
        val observer = connectAuthed(running.session, "观察端")
        val androidStrokeId = AppConfig.LOCAL_OVERLAY_STROKE_PREFIX + 1
        val desktopStrokeId = AppConfig.LOCAL_DESKTOP_OVERLAY_STROKE_PREFIX + 1
        try {
            running.server.submitLocalDrawStart(
                strokeId = androidStrokeId,
                tool = Tool.PEN,
                lineWidth = 4,
                point = Point(0.2f, 0.2f),
                clientId = AppConfig.LOCAL_OVERLAY_CLIENT_ID,
            )
            running.server.submitLocalDrawEnd(
                strokeId = androidStrokeId,
                point = Point(0.4f, 0.4f),
                clientId = AppConfig.LOCAL_OVERLAY_CLIENT_ID,
            )
            running.server.submitLocalDrawStart(
                strokeId = desktopStrokeId,
                tool = Tool.RECT,
                lineWidth = 2,
                point = Point(0.6f, 0.6f),
                clientId = AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID,
            )
            running.server.submitLocalDrawEnd(
                strokeId = desktopStrokeId,
                point = Point(0.8f, 0.8f),
                clientId = AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID,
            )
            assertEquals(2, running.server.strokes.value.strokes.size)

            // PC 置顶层撤销：只删除 desktop-overlay 的笔画，Android 悬浮层笔画保留
            running.server.submitLocalUndo(AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID)
            val ack = observer.awaitMessage { it.contains("\"type\":\"undo_ack\"") }
            assertTrue(ack.contains("\"removedStrokeId\":\"$desktopStrokeId\""), ack)
            assertTrue(ack.contains("\"clientId\":\"desktop-overlay\""), ack)
            assertEquals(listOf(androidStrokeId), running.server.strokes.value.strokes.map { it.strokeId })

            // Android 悬浮层撤销：只删除自己的笔画
            running.server.submitLocalUndo(AppConfig.LOCAL_OVERLAY_CLIENT_ID)
            assertTrue(running.server.strokes.value.strokes.isEmpty())
        } finally {
            observer.abort()
            runCatching { running.server.stop() }
        }
    }

    @Test
    fun clearBroadcastsDesktopOverlayAsAuthor() = runBlocking {
        val running = startServer()
        val observer = connectAuthed(running.session, "观察端")
        try {
            running.server.submitLocalDrawStart(
                strokeId = AppConfig.LOCAL_DESKTOP_OVERLAY_STROKE_PREFIX + 2,
                tool = Tool.ERASER,
                lineWidth = 8,
                point = Point(0.3f, 0.3f),
                clientId = AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID,
            )
            running.server.submitLocalDrawEnd(
                strokeId = AppConfig.LOCAL_DESKTOP_OVERLAY_STROKE_PREFIX + 2,
                point = Point(0.5f, 0.5f),
                clientId = AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID,
            )

            running.server.submitLocalClear(AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID)
            val ack = observer.awaitMessage { it.contains("\"type\":\"clear_ack\"") }
            assertTrue(ack.contains("\"by\":\"desktop-overlay\""), ack)
            assertTrue(running.server.strokes.value.strokes.isEmpty())
        } finally {
            observer.abort()
            runCatching { running.server.stop() }
        }
    }

    @Test
    fun browserHelloCannotClaimDesktopOverlayClientId() = runBlocking {
        val running = startServer()
        val client = TestWsClient(wsUri(running.session)).connect()
        try {
            client.send(
                """{"type":"hello","protocolVersion":1,"code":"${running.session.pairingCode}","clientId":"${AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID}","name":"伪装端"}""",
            )
            val snapshot = client.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
            assertFalse(snapshot.contains("\"clientId\":\"${AppConfig.LOCAL_DESKTOP_OVERLAY_CLIENT_ID}\""), snapshot)
            val assigned = Regex("\"clientId\":\"([^\"]+)\"").find(snapshot)?.groupValues?.get(1)
                ?: fail("未找到 clientId")
            assertTrue(isValidClientId(assigned), "重新分配的 clientId 必须合法：$assigned")
            assertTrue(assigned.startsWith("c-"), "应重新分配为普通浏览器 clientId：$assigned")
        } finally {
            client.abort()
            runCatching { running.server.stop() }
        }
    }
}
