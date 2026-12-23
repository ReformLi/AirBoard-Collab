package com.hpu.airboard.server

import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CompletionStage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * desktopTest 共用的最小 WebSocket 测试客户端（java.net.http.WebSocket）。
 *
 * 提供：按谓词等待文本消息、等待关闭码、发送文本/二进制帧、abort 清理。
 * 由 [KtorAirBoardServerIntegrationTest] 与 [KtorAirBoardServerEdgeTest] 共用。
 */
internal class TestWsClient(private val uri: URI) {
    val messages = LinkedBlockingQueue<String>()

    @Volatile
    private var closedCode: Int? = null

    private lateinit var socket: WebSocket

    /**
     * 建立连接。
     *
     * @param paused 为 true 时模拟慢客户端：首条消息后不再调用 [WebSocket.request]，
     *   接收需求归零后停止从 socket 读取，让服务端出站队列/发送缓冲逐步积压。
     */
    fun connect(paused: Boolean = false): TestWsClient {
        val listener = object : WebSocket.Listener {
            private val buffer = StringBuilder()

            override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                buffer.append(data)
                if (last) {
                    messages.add(buffer.toString())
                    buffer.setLength(0)
                }
                if (!paused) webSocket.request(1)
                return null
            }

            override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
                closedCode = statusCode
                return null
            }

            override fun onError(webSocket: WebSocket, error: Throwable) {
                // 忽略：测试通过消息/关闭码断言
            }
        }
        socket = HttpClient.newHttpClient()
            .newWebSocketBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .buildAsync(uri, listener)
            .get(5, TimeUnit.SECONDS)
        return this
    }

    fun send(text: String) {
        socket.sendText(text, true).get(5, TimeUnit.SECONDS)
    }

    fun sendBinary(bytes: ByteArray) {
        socket.sendBinary(ByteBuffer.wrap(bytes), true).get(5, TimeUnit.SECONDS)
    }

    fun awaitMessage(timeoutMs: Long = 3000, predicate: (String) -> Boolean): String {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
            val message = messages.poll(remaining, TimeUnit.MILLISECONDS) ?: continue
            if (predicate(message)) return message
        }
        throw AssertionError("等待 WebSocket 消息超时（已收到 ${messages.size} 条未匹配消息）")
    }

    fun awaitClose(timeoutMs: Long = 3000): Int {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            closedCode?.let { return it }
            Thread.sleep(20)
        }
        throw AssertionError("等待 WebSocket 关闭超时")
    }

    fun abort() {
        runCatching { socket.abort() }
    }
}
