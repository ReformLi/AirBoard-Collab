package com.hpu.airboard.server

import com.hpu.airboard.capture.DesktopFrameEncoder
import com.hpu.airboard.capture.PlatformImage
import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.platform.currentEpochMs
import com.hpu.airboard.platform.createLocalNetworkInfo
import com.hpu.airboard.protocol.SessionInfo
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * KtorAirBoardServer 集成测试（Desktop JVM，真实监听 127.0.0.1 端口）。
 *
 * 覆盖：HTTP 路由与状态码、页面级 frame token、/frame.jpg 503/403/200、/status 不含配对码、
 * 端口冲突避让、WS 认证/限流前置/跨端转发/permission_update 强制结束/SUPERSEDED 接管。
 *
 * 另外提供按需执行的真实回归脚本用例：设置环境变量 `AIRBOARD_RUN_REGRESSION=1` 后，
 * 会启动真实服务并调用 `node protocol/relay-regression.js` 跑完 8 个场景
 * （需先在 protocol/ 目录执行 `npm install`）。默认跳过，保证 :composeApp:desktopTest 不依赖 Node。
 */
class KtorAirBoardServerIntegrationTest {

    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        .build()

    private data class RunningServer(val server: KtorAirBoardServer, val session: SessionInfo)

    private fun startServer(preferredPort: Int = randomBasePort()): RunningServer {
        val server = KtorAirBoardServer(networkInfo = createLocalNetworkInfo())
        val result = runBlocking { server.start(ServerConfig(bindHost = "127.0.0.1", preferredPort = preferredPort, portAttempts = 20)) }
        val started = result as? ServerStartResult.Started ?: fail("服务启动失败：$result")
        return RunningServer(server, started.session)
    }

    private fun randomBasePort(): Int = 21000 + Random.nextInt(400) * 10

    private suspend fun waitUntil(timeoutMs: Long = 3000, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            kotlinx.coroutines.delay(10)
        }
        fail("等待服务端状态超时（${timeoutMs}ms）")
    }

    private fun get(port: Int, path: String, method: String = "GET"): HttpResponse<ByteArray> {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(5))
            .method(method, HttpRequest.BodyPublishers.noBody())
            .build()
        return http.send(request, HttpResponse.BodyHandlers.ofByteArray())
    }

    private fun bodyText(response: HttpResponse<ByteArray>): String = String(response.body(), Charsets.UTF_8)

    private fun extractFrameToken(html: String): String {
        val match = Regex("""frameToken:\s*"([0-9a-f]{48})"""").find(html)
            ?: fail("页面中未找到内联 frameToken：${html.take(160)}")
        return match.groupValues[1]
    }

    private fun createJpegBytes(width: Int, height: Int): com.hpu.airboard.capture.EncodedJpeg {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        try {
            g.color = Color(0x17, 0x1A, 0x21)
            g.fillRect(0, 0, width, height)
            g.color = Color(0xFF, 0x6B, 0x35)
            g.fillRect(width / 4, height / 4, width / 2, height / 2)
        } finally {
            g.dispose()
        }
        val jpeg = DesktopFrameEncoder().encodeJpeg(PlatformImage(image), AppConfig.JPEG_QUALITY, AppConfig.MAX_FRAME_LONG_EDGE)
        return jpeg ?: fail("DesktopFrameEncoder 未能编码测试图像")
    }

    // ------------------------------------------------------------------------
    // HTTP
    // ------------------------------------------------------------------------

    @Test
    fun httpEndpointsEnforcePageTokenAndFrameStates() = runBlocking {
        val running = startServer()
        val server = running.server
        val session = running.session
        val port = session.port
        try {
            // /status：200、运行中、无 pairingCode、端口为实际端口
            val status1 = get(port, "/status")
            assertEquals(200, status1.statusCode())
            assertTrue(status1.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
            val statusJson1 = Json.parseToJsonElement(bodyText(status1)).jsonObject
            assertTrue(statusJson1["running"]!!.jsonPrimitive.boolean)
            assertEquals(1, statusJson1["protocolVersion"]!!.jsonPrimitive.int)
            assertEquals(port, statusJson1["port"]!!.jsonPrimitive.int)
            assertFalse(statusJson1.containsKey("pairingCode"), "/status 不得包含 pairingCode")
            assertFalse(bodyText(status1).contains(session.pairingCode), "/status 不得泄露配对码文本")

            // /frame.jpg：缺少/错误 token → 403
            val noToken = get(port, "/frame.jpg")
            assertEquals(403, noToken.statusCode())
            assertTrue(bodyText(noToken).contains("INVALID_TOKEN"))
            val badToken = get(port, "/frame.jpg?token=0000000000000000")
            assertEquals(403, badToken.statusCode())
            assertTrue(bodyText(badToken).contains("INVALID_TOKEN"))

            // GET / 与 /index.html：内联注入不同的页面级 token，且不残留占位符
            val page1 = get(port, "/")
            assertEquals(200, page1.statusCode())
            val html1 = bodyText(page1)
            assertFalse(html1.contains("__AIRBOARD_FRAME_TOKEN__"))
            assertTrue(html1.contains("AirBoard"))
            val token1 = extractFrameToken(html1)

            val page2 = get(port, "/index.html")
            assertEquals(200, page2.statusCode())
            val token2 = extractFrameToken(bodyText(page2))
            assertTrue(token1 != token2, "每次页面请求应签发新的页面级令牌")

            // 有 token 但尚无帧 → 503 + Retry-After
            val pending1 = get(port, "/frame.jpg?token=$token1")
            assertEquals(503, pending1.statusCode())
            assertEquals("1", pending1.headers().firstValue("Retry-After").orElse(""))
            assertTrue(bodyText(pending1).contains("FRAME_NOT_READY"))
            assertEquals(503, get(port, "/frame.jpg?token=$token2").statusCode())

            // 写入一帧（1920x1080 → 最长边 1280 缩放为 1280x720）
            val jpeg = createJpegBytes(1920, 1080)
            assertEquals(1280, jpeg.width)
            assertEquals(720, jpeg.height)
            assertTrue(jpeg.bytes.size > 4)
            assertEquals(0xFF.toByte(), jpeg.bytes[0])
            assertEquals(0xD8.toByte(), jpeg.bytes[1])
            val stored = server.frameCache.update(jpeg, currentEpochMs())
            assertEquals(1L, stored.seq)

            // 两个页面的 token 均可取帧；返回字节与缓存一致，含帧头
            for (token in listOf(token1, token2)) {
                val frameResp = get(port, "/frame.jpg?token=$token")
                assertEquals(200, frameResp.statusCode())
                assertEquals("image/jpeg", frameResp.headers().firstValue("Content-Type").orElse(""))
                assertTrue(frameResp.body().contentEquals(jpeg.bytes))
                assertEquals("1", frameResp.headers().firstValue("X-Frame-Seq").orElse(""))
                assertEquals("1280", frameResp.headers().firstValue("X-Frame-Width").orElse(""))
                assertEquals("720", frameResp.headers().firstValue("X-Frame-Height").orElse(""))
            }

            // 写新帧后 /status 反映帧信息，帧序号单调递增
            val jpeg2 = createJpegBytes(640, 360)
            server.frameCache.update(jpeg2, currentEpochMs())
            val status2 = Json.parseToJsonElement(bodyText(get(port, "/status"))).jsonObject
            assertTrue(status2["frameAvailable"]!!.jsonPrimitive.boolean)
            assertEquals(2, status2["frameSeq"]!!.jsonPrimitive.int)
            assertEquals(640, status2["frameWidth"]!!.jsonPrimitive.int)
            assertEquals(360, status2["frameHeight"]!!.jsonPrimitive.int)

            // 未知路径 404；已定义路径非 GET → 405 + Allow: GET；/ws 非升级 → 426
            val notFound = get(port, "/nope")
            assertEquals(404, notFound.statusCode())
            assertTrue(bodyText(notFound).contains("NOT_FOUND"))

            val postStatus = get(port, "/status", "POST")
            assertEquals(405, postStatus.statusCode())
            assertEquals("GET", postStatus.headers().firstValue("Allow").orElse(""))
            assertTrue(bodyText(postStatus).contains("METHOD_NOT_ALLOWED"))
            assertEquals(405, get(port, "/frame.jpg", "POST").statusCode())

            val wsPlain = get(port, "/ws")
            assertEquals(426, wsPlain.statusCode())

            // sharing 标记与停止后清理
            server.setSharing(true)
            kotlinx.coroutines.delay(50)
            assertTrue(Json.parseToJsonElement(bodyText(get(port, "/status"))).jsonObject["sharing"]!!.jsonPrimitive.boolean)

            server.stop()
            assertNull(server.frameCache.latest())
            assertNull(server.currentStatus().takeIf { it.running })
            // 停服后旧 token 不再可用（此时请求应连接失败）
            val afterStop = runCatching { get(port, "/frame.jpg?token=$token1") }
            assertTrue(afterStop.isFailure, "停止服务后端口应关闭")
        } finally {
            runCatching { server.stop() }
        }
    }

    @Test
    fun portConflictFallsBackToNextPort() = runBlocking {
        val base = randomBasePort()
        val serverA = KtorAirBoardServer(networkInfo = createLocalNetworkInfo())
        val serverB = KtorAirBoardServer(networkInfo = createLocalNetworkInfo())
        try {
            val first = serverA.start(ServerConfig(bindHost = "127.0.0.1", preferredPort = base, portAttempts = 10))
            val startedA = first as? ServerStartResult.Started ?: fail("服务 A 启动失败：$first")
            val portA = startedA.session.port
            assertTrue(portA in base..(base + 9))

            val second = serverB.start(ServerConfig(bindHost = "127.0.0.1", preferredPort = portA, portAttempts = 10))
            val startedB = second as? ServerStartResult.Started ?: fail("服务 B 启动失败（端口避让未生效）：$second")
            val portB = startedB.session.port
            assertTrue(portB != portA, "端口冲突时必须避让到其他端口")
            assertTrue(portB in (portA + 1)..(portA + 9), "应在 8080..8090 式避让窗口内顺序尝试，实际 $portB")

            assertEquals(portB, startedB.session.port)
            assertTrue(serverA.currentStatus().running)
            assertTrue(serverB.currentStatus().running)
            assertTrue(startedA.session.pairingCode != startedB.session.pairingCode)
        } finally {
            runCatching { serverB.stop() }
            runCatching { serverA.stop() }
        }
    }

    // ------------------------------------------------------------------------
    // WebSocket
    // ------------------------------------------------------------------------

    private fun helloJson(code: String, clientId: String? = null, name: String = "测试端", version: Int = 1): String {
        val idPart = if (clientId != null) ",\"clientId\":\"$clientId\"" else ""
        return """{"type":"hello","protocolVersion":$version,"code":"$code","name":"$name"$idPart}"""
    }

    @Test
    fun websocketAuthRelayPermissionAndSupersede() = runBlocking {
        val running = startServer()
        val server = running.server
        val session = running.session
        val uri = URI.create("ws://127.0.0.1:${session.port}/ws")
        val clients = ArrayList<TestWsClient>()
        try {
            // 1) 错误配对码 → error INVALID_CODE + close 4001，且无 state_snapshot
            val wrongCode = ((session.pairingCode.toInt() + 1) % 1_000_000).toString().padStart(6, '0')
            val bad = TestWsClient(uri).connect().also { clients += it }
            bad.send(helloJson(wrongCode))
            val badError = bad.awaitMessage { it.contains("\"type\":\"error\"") }
            assertTrue(badError.contains("INVALID_CODE"), badError)
            assertEquals(4001, bad.awaitClose())
            assertFalse(bad.messages.any { it.contains("state_snapshot") })

            // 2) 正确配对码 → 第一条消息即 state_snapshot（不存在独立 hello_ack）
            val a = TestWsClient(uri).connect().also { clients += it }
            a.send(helloJson(session.pairingCode, name = "A"))
            val snapA = a.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
            assertTrue(snapA.contains("\"sessionId\":\"${session.sessionId}\""), snapA)
            assertTrue(snapA.contains("\"protocolVersion\":1"))
            val clientIdA = Regex(""""clientId":"([^"]+)"""").find(snapA)!!.groupValues[1]
            assertTrue(clientIdA.length >= 8)

            val b = TestWsClient(uri).connect().also { clients += it }
            b.send(helloJson(session.pairingCode, name = "B"))
            val snapB = b.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
            assertTrue(snapB.contains(clientIdA), "B 的快照 clients 应包含 A")
            val clientIdB = Regex(""""clientId":"([^"]+)"""").find(snapB)!!.groupValues[1]
            assertTrue(clientIdB != clientIdA)

            // 3) 绘制转发：A 的消息转发给 B，但不回显给 A；clientId 由服务端回填
            val stroke1 = "itest-pen-0001"
            a.send("""{"type":"draw_start","strokeId":"$stroke1","tool":"pen","lineWidth":4,"point":{"x":0.1,"y":0.2}}""")
            val relayStart = b.awaitMessage { it.contains("draw_relay") && it.contains(stroke1) }
            assertTrue(relayStart.contains("\"event\":\"start\""), relayStart)
            assertTrue(relayStart.contains("\"clientId\":\"$clientIdA\""), relayStart)
            assertTrue(relayStart.contains("\"tool\":\"pen\""))
            assertEquals(4, Regex(""""lineWidth":(\d+)""").find(relayStart)!!.groupValues[1].toInt())

            a.send("""{"type":"draw_move","strokeId":"$stroke1","point":{"x":0.2,"y":0.3}}""")
            b.awaitMessage { it.contains("draw_relay") && it.contains(stroke1) && it.contains("\"event\":\"move\"") }
            a.send("""{"type":"draw_end","strokeId":"$stroke1","point":{"x":0.25,"y":0.35}}""")
            b.awaitMessage { it.contains("draw_relay") && it.contains(stroke1) && it.contains("\"event\":\"end\"") }
            assertFalse(a.messages.any { it.contains("draw_relay") && it.contains(stroke1) }, "发送者不应收到自己的 draw_relay")

            // 4) permission_update(false)：先强制结束进行中笔画并广播给全部客户端（含所有者），再广播权限
            val stroke2 = "itest-active-0002"
            a.send("""{"type":"draw_start","strokeId":"$stroke2","tool":"rect","lineWidth":2,"point":{"x":0.4,"y":0.4}}""")
            b.awaitMessage { it.contains("draw_relay") && it.contains(stroke2) && it.contains("\"event\":\"start\"") }
            // 给 B / A 观察强制结束与权限更新
            server.setAllowAnnotation(false)
            val forcedEndOnA = a.awaitMessage { it.contains("draw_relay") && it.contains(stroke2) && it.contains("\"event\":\"end\"") }
            assertTrue(forcedEndOnA.contains("\"clientId\":\"$clientIdA\""))
            val forcedEndOnB = b.awaitMessage { it.contains("draw_relay") && it.contains(stroke2) && it.contains("\"event\":\"end\"") }
            assertTrue(forcedEndOnB.contains("\"clientId\":\"$clientIdA\""))
            val permOffA = a.awaitMessage { it.contains("permission_update") }
            assertTrue(permOffA.contains("\"allowAnnotation\":false"), permOffA)
            val permOffB = b.awaitMessage { it.contains("permission_update") }
            assertTrue(permOffB.contains("\"allowAnnotation\":false"), permOffB)

            // 只读期间：绘制被拒绝（ANNOTATION_DISABLED），连接保持
            a.send("""{"type":"draw_start","strokeId":"itest-blocked-0003","tool":"pen","lineWidth":2,"point":{"x":0.5,"y":0.5}}""")
            val disabledError = a.awaitMessage { it.contains("\"type\":\"error\"") }
            assertTrue(disabledError.contains("ANNOTATION_DISABLED"), disabledError)
            b.send("""{"type":"clear_all"}""")
            assertTrue(b.awaitMessage { it.contains("\"type\":\"error\"") }.contains("ANNOTATION_DISABLED"))
            // 被拒绝的笔画没有创建：强制结束后的快照只包含 stroke1 与 stroke2（均为 finished）
            val snap = server.strokes.value
            assertEquals(listOf(stroke1, stroke2), snap.strokes.map { it.strokeId })
            assertTrue(snap.strokes.all { it.finished })
            assertEquals(2, snap.strokes[1].points.size, "强制结束时未移动过的 rect 应补成两点")

            // 恢复允许：广播 permission_update(true)
            server.setAllowAnnotation(true)
            assertTrue(a.awaitMessage { it.contains("permission_update") && it.contains("\"allowAnnotation\":true") }.isNotEmpty())
            assertTrue(b.awaitMessage { it.contains("permission_update") && it.contains("\"allowAnnotation\":true") }.isNotEmpty())

            // 5) 畸形 JSON → INVALID_MESSAGE（非致命，连接保持）；客户端发送服务端消息也被拒绝
            a.send("{not json")
            assertTrue(a.awaitMessage { it.contains("INVALID_MESSAGE") }.isNotEmpty())
            a.send("""{"type":"permission_update","allowAnnotation":true,"revision":1}""")
            assertTrue(a.awaitMessage { it.contains("INVALID_MESSAGE") }.isNotEmpty())
            a.send("""{"type":"hello","code":"${session.pairingCode}","protocolVersion":1}""")
            assertTrue(a.awaitMessage { it.contains("INVALID_MESSAGE") }.isNotEmpty())

            // 6) 撤销：A 撤销自己的 stroke2 → 全部客户端收到 undo_ack
            a.send("""{"type":"undo"}""")
            val undoOnA = a.awaitMessage { it.contains("undo_ack") && it.contains(stroke2) }
            val undoOnB = b.awaitMessage { it.contains("undo_ack") && it.contains(stroke2) }
            assertTrue(undoOnA.contains("\"clientId\":\"$clientIdA\""))
            assertTrue(undoOnB.contains("\"removedStrokeId\":\"$stroke2\""))
            assertEquals(listOf(stroke1), server.strokes.value.strokes.map { it.strokeId })

            // 7) 同一 clientId 重连接管：旧连接收到 SUPERSEDED 并以 4003 关闭
            val takeoverId = "c-itest-takeover"
            val oldConn = TestWsClient(uri).connect().also { clients += it }
            oldConn.send(helloJson(session.pairingCode, clientId = takeoverId, name = "旧页面"))
            assertTrue(oldConn.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }.contains("\"clientId\":\"$takeoverId\""))

            val newConn = TestWsClient(uri).connect().also { clients += it }
            newConn.send(helloJson(session.pairingCode, clientId = takeoverId, name = "新页面"))
            val newSnap = newConn.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
            val newSnapObj = Json.parseToJsonElement(newSnap).jsonObject
            assertEquals(takeoverId, newSnapObj["clientId"]!!.jsonPrimitive.content)
            val clientIds = newSnapObj["clients"]!!.jsonArray.map { it.jsonObject["clientId"]!!.jsonPrimitive.content }
            assertEquals(1, clientIds.count { it == takeoverId }, "重连后 clients 中同一 clientId 只能出现一次")
            val takeoverError = oldConn.awaitMessage { it.contains("SUPERSEDED") }
            assertTrue(takeoverError.contains("\"type\":\"error\""))
            assertEquals(4003, oldConn.awaitClose())

            // 8) 认证限流：同一 IP 连续失败达到 10 次后第 11 次返回 RATE_LIMITED / 4005
            val wrong2 = ((session.pairingCode.toInt() + 2) % 1_000_000).toString().padStart(6, '0')
            var sawRateLimited = false
            var closeCode = -1
            for (attempt in 1..11) {
                val c = TestWsClient(uri).connect()
                c.send(helloJson(wrong2))
                val first = c.awaitMessage { it.contains("\"type\":\"error\"") }
                if (first.contains("RATE_LIMITED")) {
                    sawRateLimited = true
                    closeCode = c.awaitClose()
                    c.abort()
                    break
                }
                assertTrue(first.contains("INVALID_CODE"), "第 $attempt 次应为 INVALID_CODE：$first")
                assertEquals(4001, c.awaitClose())
                c.abort()
            }
            assertTrue(sawRateLimited, "同一 IP 失败达到 10 次后应触发 RATE_LIMITED")
            assertEquals(4005, closeCode)
        } finally {
            clients.forEach { it.abort() }
            runCatching { server.stop() }
        }
    }

    @Test
    fun annotationsHiddenCombinationMatrixForceFinishAndReconnectSync() = runBlocking {
        val running = startServer()
        val server = running.server
        val session = running.session
        val uri = URI.create("ws://127.0.0.1:${session.port}/ws")
        val clients = ArrayList<TestWsClient>()
        try {
            val a = TestWsClient(uri).connect().also { clients += it }
            a.send(helloJson(session.pairingCode, name = "A"))
            val snapA = a.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
            assertTrue(snapA.contains("\"allowAnnotation\":true"), snapA)
            assertFalse(server.annotationsHidden.value)
            assertTrue(server.status.value.allowAnnotation)

            // 组合 1：user=true × hidden=false → allowAnnotation=true，annotationsVisible 缺省 true（序列化省略）
            server.setAnnotationsHidden(false)
            val combo1 = a.awaitMessage { it.contains("permission_update") }
            assertTrue(combo1.contains("\"allowAnnotation\":true"), combo1)
            assertFalse(combo1.contains("annotationsVisible"), combo1)

            // 先创建一条进行中笔画，验证隐藏时先强制结束再广播 permission_update
            val active = "itest-hidden-active-01"
            a.send("""{"type":"draw_start","strokeId":"$active","tool":"pen","lineWidth":4,"point":{"x":0.1,"y":0.1}}""")
            waitUntil { server.strokes.value.strokes.any { it.strokeId == active } }

            // 组合 2：user=true × hidden=true → allowAnnotation=false + annotationsVisible=false；强制结束进行中笔画
            server.setAnnotationsHidden(true)
            val forcedEnd = a.awaitMessage { it.contains("draw_relay") && it.contains(active) && it.contains("\"event\":\"end\"") }
            assertTrue(forcedEnd.contains("\"clientId\":\""), forcedEnd)
            val combo2 = a.awaitMessage { it.contains("permission_update") }
            assertTrue(combo2.contains("\"allowAnnotation\":false"), combo2)
            assertTrue(combo2.contains("\"annotationsVisible\":false"), combo2)
            assertTrue(server.annotationsHidden.value)
            assertFalse(server.status.value.allowAnnotation)
            assertTrue(server.strokes.value.strokes.single { it.strokeId == active }.finished, "隐藏批注层应强制结束进行中笔画")
            assertEquals(1, server.strokes.value.strokes.size, "隐藏批注层不清空已有笔画数据")

            // 隐藏期间浏览器绘制被拒绝（ANNOTATION_DISABLED），连接保持
            a.send("""{"type":"draw_start","strokeId":"itest-hidden-blocked-01","tool":"pen","lineWidth":4,"point":{"x":0.2,"y":0.2}}""")
            assertTrue(a.awaitMessage { it.contains("ANNOTATION_DISABLED") }.isNotEmpty())

            // 隐藏期间新接入浏览器：state_snapshot(allowAnnotation=false) 后立即收到 permission_update(false, false)
            val b = TestWsClient(uri).connect().also { clients += it }
            b.send(helloJson(session.pairingCode, name = "B"))
            val snapB = b.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
            assertTrue(snapB.contains("\"allowAnnotation\":false"), snapB)
            val lateSync = b.awaitMessage { it.contains("permission_update") }
            assertTrue(lateSync.contains("\"allowAnnotation\":false"), lateSync)
            assertTrue(lateSync.contains("\"annotationsVisible\":false"), lateSync)

            // 组合 4：user=false × hidden=true → 隐藏期间关闭“允许浏览器标注”，仍为 (false, 隐藏)
            server.setAllowAnnotation(false)
            val combo4 = a.awaitMessage { it.contains("permission_update") }
            assertTrue(combo4.contains("\"allowAnnotation\":false"), combo4)
            assertTrue(combo4.contains("\"annotationsVisible\":false"), combo4)

            // 组合 3：user=false × hidden=false → 恢复可见但仍只读（保留用户设置 false，不清零为 true）
            server.setAnnotationsHidden(false)
            val combo3 = a.awaitMessage { it.contains("permission_update") }
            assertTrue(combo3.contains("\"allowAnnotation\":false"), combo3)
            assertFalse(combo3.contains("annotationsVisible"), combo3)
            assertFalse(server.annotationsHidden.value)
            assertFalse(server.status.value.allowAnnotation)
            assertTrue(server.strokes.value.strokes.any { it.strokeId == active }, "恢复显示后历史笔画数据仍在")
            assertTrue(b.awaitMessage { it.contains("permission_update") }.contains("\"allowAnnotation\":false"))
            a.send("""{"type":"draw_start","strokeId":"itest-still-readonly-01","tool":"pen","lineWidth":4,"point":{"x":0.3,"y":0.3}}""")
            assertTrue(a.awaitMessage { it.contains("ANNOTATION_DISABLED") }.isNotEmpty())

            // 用户重新开启“允许浏览器标注” → 回到 (true, 可见)
            server.setAllowAnnotation(true)
            val restored = a.awaitMessage { it.contains("permission_update") }
            assertTrue(restored.contains("\"allowAnnotation\":true"), restored)
            assertFalse(restored.contains("annotationsVisible"), restored)
            assertTrue(server.status.value.allowAnnotation)

            // 停止服务：隐藏状态不持久化，服务重启默认 false / 允许标注
            server.setAnnotationsHidden(true)
            a.awaitMessage { it.contains("permission_update") && it.contains("\"annotationsVisible\":false") }
            assertTrue(server.annotationsHidden.value)
            server.stop()
            assertFalse(server.annotationsHidden.value)
            assertTrue(server.status.value.allowAnnotation)
            val restarted = server.start(ServerConfig(bindHost = "127.0.0.1", preferredPort = randomBasePort(), portAttempts = 20))
            assertIs<ServerStartResult.Started>(restarted)
            assertFalse(server.annotationsHidden.value)
            assertTrue(server.status.value.allowAnnotation)
            assertTrue(server.currentStatus().allowAnnotation)
        } finally {
            clients.forEach { it.abort() }
            runCatching { server.stop() }
        }
    }

    // ------------------------------------------------------------------------
    // 慢客户端：出站队列溢出 → 服务端关闭连接 → 重连以 state_snapshot 自愈
    // ------------------------------------------------------------------------

    @Test
    fun slowClientOutgoingQueueOverflowClosesConnectionAndReconnectRestoresSnapshot() = runBlocking {
        val server = KtorAirBoardServer(
            networkInfo = createLocalNetworkInfo(),
            outgoingCapacity = 4,
        )
        val started = server.start(ServerConfig(bindHost = "127.0.0.1", preferredPort = randomBasePort(), portAttempts = 20))
        val session = (started as? ServerStartResult.Started ?: fail("服务启动失败：$started")).session
        val uri = URI.create("ws://127.0.0.1:${session.port}/ws")
        val clients = ArrayList<TestWsClient>()
        try {
            // A：正常客户端（持续读）；B：慢客户端（首条快照后停止从 socket 读取）
            val a = TestWsClient(uri).connect().also { clients += it }
            a.send(helloJson(session.pairingCode, name = "A"))
            a.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }

            val b = TestWsClient(uri).connect(paused = true).also { clients += it }
            b.send(helloJson(session.pairingCode, clientId = "c-itest-slow-0001", name = "B"))
            waitUntil { server.clientCount.value == 2 }
            val snapB = b.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
            val clientIdB = Regex(""""clientId":"([^"]+)"""").find(snapB)!!.groupValues[1]

            // A 持续绘制触发广播（每条 draw_relay 含当前笔画全量点），逐步填满 B 的出站队列与发送缓冲
            val strokeId = "itest-slow-stroke-01"
            a.send("""{"type":"draw_start","strokeId":"$strokeId","tool":"pen","lineWidth":4,"point":{"x":0.1,"y":0.1}}""")
            waitUntil { server.strokes.value.strokes.any { it.strokeId == strokeId } }

            var overflowAt = -1
            for (i in 1..2000) {
                val x = ((i % 900) + 1) / 1000.0
                val y = (i % 100) / 100.0
                a.send("""{"type":"draw_move","strokeId":"$strokeId","point":{"x":$x,"y":$y}}""")
                if (server.clientCount.value == 1) {
                    overflowAt = i
                    break
                }
            }
            assertTrue(
                overflowAt in 1..2000,
                "慢客户端出站队列溢出后应被服务端移除（当前 clientCount=${server.clientCount.value}）",
            )
            waitUntil(timeoutMs = 5000) { server.clientCount.value == 1 }

            // A 未受影响：仍可正常收到自己的广播回执
            a.send("""{"type":"clear_all"}""")
            a.awaitMessage { it.contains("clear_ack") }

            // C 使用 B 的 clientId 重连：应收到 state_snapshot 自愈（含重连后的 clientId 与客户端列表）
            val c = TestWsClient(uri).connect().also { clients += it }
            c.send(helloJson(session.pairingCode, clientId = clientIdB, name = "B-重连"))
            val snapC = c.awaitMessage { it.contains("\"type\":\"state_snapshot\"") }
            val snapCObj = Json.parseToJsonElement(snapC).jsonObject
            assertEquals(clientIdB, snapCObj["clientId"]!!.jsonPrimitive.content)
            val snapClientIds = snapCObj["clients"]!!.jsonArray.map { it.jsonObject["clientId"]!!.jsonPrimitive.content }
            assertEquals(1, snapClientIds.count { it == clientIdB }, "重连后 clients 中同一 clientId 只能出现一次")
            assertEquals(2, server.clientCount.value)
        } finally {
            clients.forEach { it.abort() }
            runBlocking { runCatching { server.stop() } }
        }
    }

    // ------------------------------------------------------------------------
    // 可选：在真实服务上运行 protocol/relay-regression.js（8 个场景）
    // ------------------------------------------------------------------------

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).canonicalFile
        while (dir != null) {
            if (File(dir, "protocol/relay-regression.js").isFile && File(dir, "web/www/index.html").isFile) return dir
            dir = dir.parentFile
        }
        fail("无法从 ${System.getProperty("user.dir")} 向上找到仓库根目录")
        throw IllegalStateException()
    }

    private fun runRelayRegressionScript(
        protocolDir: File,
        session: SessionInfo,
        extraArgs: List<String>,
        expectedSummary: String,
    ) {
        val outputFile = Files.createTempFile("airboard-relay-regression-", ".log").toFile()
        try {
            val args = mutableListOf(
                "node", "relay-regression.js",
                "--host", "127.0.0.1",
                "--port", session.port.toString(),
                "--code", session.pairingCode,
                "--timeout", "8000",
            )
            args += extraArgs
            val process = ProcessBuilder(args)
                .directory(protocolDir)
                .redirectErrorStream(true)
                .redirectOutput(outputFile)
                .start()
            val finished = process.waitFor(60, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
                val timeoutOutput = outputFile.readText(Charsets.UTF_8)
                println("relay-regression timeout output:\n$timeoutOutput")
                fail("relay-regression.js $extraArgs 执行超时，当前输出：\n$timeoutOutput")
            }
            val output = outputFile.readText(Charsets.UTF_8)
            val exit = process.exitValue()
            println(output)
            assertEquals(0, exit, "relay-regression.js $extraArgs 退出码非 0，输出：\n$output")
            assertTrue(output.contains(expectedSummary), "期望 $expectedSummary，输出：\n$output")
        } finally {
            outputFile.delete()
        }
    }

    @Test
    fun relayRegressionScriptPassesAgainstRealServer() {
        if (System.getenv("AIRBOARD_RUN_REGRESSION") != "1") {
            println("[skip] 设置 AIRBOARD_RUN_REGRESSION=1 后在真实服务上执行 protocol/relay-regression.js（基础 8 项 + --edges 6 项边界）")
            return
        }
        val repoRoot = findRepoRoot()
        val protocolDir = File(repoRoot, "protocol")
        assertTrue(File(protocolDir, "node_modules/ws").isDirectory, "请先在 protocol/ 目录执行 npm install")

        val running = startServer(preferredPort = randomBasePort())
        val server = running.server
        val session = running.session
        try {
            runBlocking {
                // 提供真实帧并标记共享中，让脚本的 /status 健康检查同时覆盖画面链路
                server.frameCache.update(createJpegBytes(1920, 1080), currentEpochMs())
                server.setSharing(true)
            }
            // 基础回归：8 个既有场景，数量与语义保持不变
            runRelayRegressionScript(protocolDir, session, emptyList(), "全部通过：8 项")
            // 边界回归：--edges 追加 6 个协议边界场景（总计 14 项）
            runRelayRegressionScript(protocolDir, session, listOf("--edges"), "全部通过：14 项")
        } finally {
            runBlocking { runCatching { server.stop() } }
        }
    }
}
