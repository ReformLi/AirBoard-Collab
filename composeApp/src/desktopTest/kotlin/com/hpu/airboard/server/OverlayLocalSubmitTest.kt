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
 * 发起端本地提交入口测试（Phase 3-2 子批次 1，Android 悬浮层触摸绘制）：
 * 1. 本地 start / move / end 写入 StrokeStore 并向 WS 客户端广播 draw_relay（clientId=android-overlay）；
 * 2. 本地 undo 只删除本地自己的最近一条已完成笔画，不影响浏览器笔画，并广播 undo_ack；
 * 3. 本地 clear 清空全部笔画并广播 clear_ack（by=android-overlay）；
 * 4. 浏览器 hello 声明 clientId=android-overlay 时会被重新分配随机 ID，不能冒用本地身份。
 */
class OverlayLocalSubmitTest {

    private val basePort: Int = 28000 + Random.nextInt(300) * 10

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

    private fun connectAuthed(session: SessionInfo, name: String, clientId: String? = null): TestWsClient {
        val client = TestWsClient(wsUri(session)).connect()
        val idPart = if (clientId != null) ""","clientId":"$clientId"""" else ""
        client.send("""{"type":"hello","protocolVersion":1,"code":"${session.pairingCode}","name":"$name"$idPart}""")
        client.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
        return client
    }

    @Test
    fun localStrokeUpdatesStoreAndBroadcastsToWsClients() = runBlocking {
        val running = startServer()
        val observer = connectAuthed(running.session, "观察端")
        val strokeId = "android-overlay-1"
        try {
            running.server.submitLocalDrawStart(strokeId, Tool.PEN, 4, Point(0.25f, 0.25f))

            val afterStart = running.server.strokes.value
            assertEquals(1, afterStart.strokes.size)
            val stroke = afterStart.strokes.single()
            assertEquals(strokeId, stroke.strokeId)
            assertEquals(AppConfig.LOCAL_OVERLAY_CLIENT_ID, stroke.clientId)
            assertEquals(Tool.PEN, stroke.tool)
            assertEquals(4, stroke.lineWidth)
            assertEquals(AppConfig.STROKE_COLOR_DEFAULT, stroke.color)
            assertFalse(stroke.finished)
            assertEquals(listOf(Point(0.25f, 0.25f)), stroke.points)

            val startRelay = observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(strokeId) && it.contains("\"event\":\"start\"")
            }
            assertTrue(startRelay.contains("\"clientId\":\"android-overlay\""), startRelay)
            assertTrue(startRelay.contains("\"tool\":\"pen\""), startRelay)
            assertTrue(startRelay.contains("\"lineWidth\":4"), startRelay)

            running.server.submitLocalDrawMove(strokeId, Point(0.5f, 0.5f))
            observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(strokeId) && it.contains("\"event\":\"move\"")
            }

            running.server.submitLocalDrawEnd(strokeId, Point(0.75f, 0.75f))
            observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(strokeId) && it.contains("\"event\":\"end\"")
            }

            val afterEnd = running.server.strokes.value
            val finished = afterEnd.strokes.single()
            assertTrue(finished.finished)
            assertEquals(
                listOf(Point(0.25f, 0.25f), Point(0.5f, 0.5f), Point(0.75f, 0.75f)),
                finished.points,
            )
            assertTrue(afterEnd.revision >= 3L)
        } finally {
            observer.abort()
            runCatching { running.server.stop() }
        }
    }

    @Test
    fun localUndoRemovesOnlyOwnStrokeAndBroadcastsAck() = runBlocking {
        val running = startServer()
        val browser = connectAuthed(running.session, "浏览器", clientId = "c-browser-0001")
        val observer = connectAuthed(running.session, "观察端")
        val browserStrokeId = "c-browser-0001-1"
        val localStrokeId = "android-overlay-1"
        try {
            // 浏览器先画一条已完成笔画
            browser.send("""{"type":"draw_start","strokeId":"$browserStrokeId","tool":"rect","lineWidth":4,"point":{"x":0.1,"y":0.1}}""")
            browser.send("""{"type":"draw_end","strokeId":"$browserStrokeId","point":{"x":0.4,"y":0.4}}""")
            observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(browserStrokeId) && it.contains("\"event\":\"end\"")
            }

            // 本地悬浮层画一条已完成笔画
            running.server.submitLocalDrawStart(localStrokeId, Tool.PEN, 8, Point(0.2f, 0.2f))
            running.server.submitLocalDrawEnd(localStrokeId, Point(0.6f, 0.6f))
            observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(localStrokeId) && it.contains("\"event\":\"end\"")
            }
            assertEquals(2, running.server.strokes.value.strokes.size)

            // 本地撤销：只删除本地自己的笔画，浏览器笔画保留
            running.server.submitLocalUndo()
            val ack = observer.awaitMessage { it.contains("\"type\":\"undo_ack\"") }
            assertTrue(ack.contains("\"removedStrokeId\":\"$localStrokeId\""), ack)
            assertTrue(ack.contains("\"clientId\":\"android-overlay\""), ack)

            val afterUndo = running.server.strokes.value
            assertEquals(1, afterUndo.strokes.size)
            assertEquals(browserStrokeId, afterUndo.strokes.single().strokeId)

            // 再次本地撤销：没有本地已完成笔画，状态与 revision 不变
            val revisionBefore = afterUndo.revision
            running.server.submitLocalUndo()
            val afterSecondUndo = running.server.strokes.value
            assertEquals(revisionBefore, afterSecondUndo.revision, "无可撤销对象时 revision 不变")
            assertEquals(browserStrokeId, afterSecondUndo.strokes.single().strokeId)
        } finally {
            browser.abort()
            observer.abort()
            runCatching { running.server.stop() }
        }
    }

    @Test
    fun localClearRemovesAllStrokesAndBroadcastsClearAck() = runBlocking {
        val running = startServer()
        val browser = connectAuthed(running.session, "浏览器", clientId = "c-browser-0002")
        val observer = connectAuthed(running.session, "观察端")
        val browserStrokeId = "c-browser-0002-1"
        val localStrokeId = "android-overlay-1"
        try {
            browser.send("""{"type":"draw_start","strokeId":"$browserStrokeId","tool":"arrow","lineWidth":2,"point":{"x":0.1,"y":0.2}}""")
            browser.send("""{"type":"draw_end","strokeId":"$browserStrokeId","point":{"x":0.3,"y":0.4}}""")
            // 等待浏览器笔画经 WS 提交并广播后再提交本地笔画，避免与本地直写产生竞态
            observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(browserStrokeId) && it.contains("\"event\":\"end\"")
            }
            running.server.submitLocalDrawStart(localStrokeId, Tool.ERASER, 8, Point(0.5f, 0.5f))
            running.server.submitLocalDrawEnd(localStrokeId, Point(0.7f, 0.7f))
            observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(localStrokeId) && it.contains("\"event\":\"end\"")
            }
            assertEquals(2, running.server.strokes.value.strokes.size)

            running.server.submitLocalClear()
            val ack = observer.awaitMessage { it.contains("\"type\":\"clear_ack\"") }
            assertTrue(ack.contains("\"by\":\"android-overlay\""), ack)
            assertTrue(running.server.strokes.value.strokes.isEmpty())

            // 清空不可撤销：本地 undo 不再恢复任何笔画
            running.server.submitLocalUndo()
            assertTrue(running.server.strokes.value.strokes.isEmpty())
        } finally {
            browser.abort()
            observer.abort()
            runCatching { running.server.stop() }
        }
    }

    @Test
    fun browserHelloCannotClaimLocalOverlayClientId() = runBlocking {
        val running = startServer()
        val client = TestWsClient(wsUri(running.session)).connect()
        try {
            client.send(
                """{"type":"hello","protocolVersion":1,"code":"${running.session.pairingCode}","clientId":"${AppConfig.LOCAL_OVERLAY_CLIENT_ID}","name":"伪装端"}""",
            )
            val snapshot = client.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
            assertFalse(snapshot.contains("\"clientId\":\"${AppConfig.LOCAL_OVERLAY_CLIENT_ID}\""), snapshot)
            val assigned = Regex("\"clientId\":\"([^\"]+)\"").find(snapshot)?.groupValues?.get(1) ?: fail("未找到 clientId")
            assertTrue(isValidClientId(assigned), "重新分配的 clientId 必须合法：$assigned")
            assertTrue(assigned.startsWith("c-"), "应重新分配为普通浏览器 clientId：$assigned")
        } finally {
            client.abort()
            runCatching { running.server.stop() }
        }
    }

    @Test
    fun strokeColorIsRelayedAndInvalidOrMissingColorFallsBackToAccent() = runBlocking {
        val running = startServer()
        val browser = connectAuthed(running.session, "浏览器", clientId = "c-color-0001")
        val observer = connectAuthed(running.session, "观察端")
        val late = TestWsClient(wsUri(running.session)).connect()
        val coloredId = "c-color-0001-1"
        val legacyId = "c-color-0001-2"
        val invalidId = "c-color-0001-3"
        val localId = "android-overlay-1"
        try {
            // 1) 合法小写 color：规范化为大写并随 draw_relay(start) 广播
            browser.send(
                """{"type":"draw_start","strokeId":"$coloredId","tool":"pen","lineWidth":4,"color":"#007aff","point":{"x":0.1,"y":0.1}}""",
            )
            val relayColored = observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(coloredId) && it.contains("\"event\":\"start\"")
            }
            assertTrue(relayColored.contains("\"color\":\"#007AFF\""), relayColored)

            // 2) 缺省 color：回退默认 accent
            browser.send(
                """{"type":"draw_start","strokeId":"$legacyId","tool":"pen","lineWidth":2,"point":{"x":0.2,"y":0.2}}""",
            )
            val relayLegacy = observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(legacyId) && it.contains("\"event\":\"start\"")
            }
            assertTrue(relayLegacy.contains("\"color\":\"#FF6B35\""), relayLegacy)

            // 3) 非法 color（长度/格式错误）：不返回 error，回退 accent 并正常写入
            browser.send(
                """{"type":"draw_start","strokeId":"$invalidId","tool":"rect","lineWidth":8,"color":"#12AB","point":{"x":0.3,"y":0.3}}""",
            )
            val relayInvalid = observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(invalidId) && it.contains("\"event\":\"start\"")
            }
            assertTrue(relayInvalid.contains("\"color\":\"#FF6B35\""), relayInvalid)

            // 4) 本地提交 color 同样生效
            running.server.submitLocalDrawStart(localId, Tool.ARROW, 4, Point(0.4f, 0.4f), color = "#34C759")
            val relayLocal = observer.awaitMessage {
                it.contains("\"type\":\"draw_relay\"") && it.contains(localId) && it.contains("\"event\":\"start\"")
            }
            assertTrue(relayLocal.contains("\"color\":\"#34C759\""), relayLocal)

            // 每笔独立保存颜色：后画笔画颜色不影响先画笔画
            assertEquals(
                listOf("#007AFF", AppConfig.STROKE_COLOR_DEFAULT, AppConfig.STROKE_COLOR_DEFAULT, "#34C759"),
                running.server.strokes.value.strokes.map { it.color },
            )

            // 新加入客户端快照：非默认颜色显式携带，默认 accent 省略编码（解码端回退 accent）
            late.send(
                """{"type":"hello","protocolVersion":1,"code":"${running.session.pairingCode}","name":"后加入"}""",
            )
            val lateSnapshot = late.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
            assertTrue(lateSnapshot.contains("\"color\":\"#007AFF\""), lateSnapshot)
            assertTrue(lateSnapshot.contains("\"color\":\"#34C759\""), lateSnapshot)
            assertFalse(lateSnapshot.contains("\"color\":\"#FF6B35\""), lateSnapshot)
        } finally {
            browser.abort()
            observer.abort()
            late.abort()
            runCatching { running.server.stop() }
        }
    }
}
