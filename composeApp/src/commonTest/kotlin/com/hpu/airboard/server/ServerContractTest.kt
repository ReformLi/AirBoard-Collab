package com.hpu.airboard.server

import com.hpu.airboard.capture.EncodedJpeg
import com.hpu.airboard.core.AppConfig
import com.hpu.airboard.protocol.ServerStatus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerContractTest {

    private fun jpeg(marker: Int, width: Int = 640, height: Int = 360) =
        EncodedJpeg(bytes = byteArrayOf(marker.toByte(), 1, 2, 3), width = width, height = height)

    @Test
    fun frameCacheKeepsOnlyLatestFrameAndMonotonicSequence() = runTest {
        val cache = LatestFrameCache()
        assertNull(cache.latest())

        val first = cache.update(jpeg(1, 640, 360), capturedAtEpochMs = 1000L)
        assertEquals(1L, first.seq)
        assertEquals(640, first.width)
        assertEquals(360, first.height)

        val second = cache.update(jpeg(2, 960, 540), capturedAtEpochMs = 1200L)
        val latest = cache.latest()
        assertEquals(second, latest)
        assertEquals(2L, latest?.seq)
        assertEquals(960, latest?.width)
        assertTrue(latest!!.bytes.contentEquals(byteArrayOf(2, 1, 2, 3)))

        cache.clear()
        assertNull(cache.latest())

        // 清空后序号继续单调递增，不复用旧序号
        val third = cache.update(jpeg(3), capturedAtEpochMs = 1400L)
        assertEquals(3L, third.seq)
    }

    @Test
    fun frameCacheRejectsEmptyOrInvalidJpeg() = runTest {
        val cache = LatestFrameCache()
        val empty = runCatching { cache.update(EncodedJpeg(ByteArray(0), 1, 1), 0L) }
        assertTrue(empty.isFailure)
        val badSize = runCatching { cache.update(EncodedJpeg(byteArrayOf(1), 0, 1), 0L) }
        assertTrue(badSize.isFailure)
        assertNull(cache.latest())
    }

    @Test
    fun serverConfigPortRangeCoversDefaultAndAvoidanceWindow() {
        val config = ServerConfig()
        assertEquals(AppConfig.DEFAULT_PORT, config.preferredPort)
        assertEquals(8080..8099, config.portRange)
        assertEquals("0.0.0.0", config.bindHost)
        assertTrue(config.allowAnnotationByDefault)

        // 接近 65535 时上界裁剪
        val nearMax = ServerConfig(preferredPort = 65530, portAttempts = 20)
        assertEquals(65530..65535, nearMax.portRange)

        assertTrue(runCatching { ServerConfig(preferredPort = 0) }.isFailure)
        assertTrue(runCatching { ServerConfig(portAttempts = 0) }.isFailure)
    }

    @Test
    fun placeholderServerFailsGracefullyWithoutListening() = runTest {
        val server = PlaceholderAirBoardServer()
        assertIs<ServerState.Stopped>(server.state.value)
        assertEquals(ServerStatus(), server.status.value)

        val result = server.start(ServerConfig(preferredPort = 18080))
        val failure = assertIs<ServerStartResult.Failure>(result)
        assertTrue(failure.reason.contains("占位"))
        val state = assertIs<ServerState.Error>(server.state.value)
        assertEquals(failure.reason, state.message)

        val status = server.currentStatus()
        assertFalse(status.running)
        assertFalse(status.sharing)
        assertEquals(18080, status.port)
        assertEquals(AppConfig.DEFAULT_PORT, ServerStatus().port)

        assertFalse(server.annotationsHidden.value)
        server.setAllowAnnotation(false)
        assertFalse(server.status.value.allowAnnotation)
        assertEquals(false, server.annotationsHidden.value)

        // 隐藏批注层：allowAnnotation=false 且 annotationsHidden=true；隐藏期间用户开关不改变可见性
        server.setAnnotationsHidden(true)
        assertTrue(server.annotationsHidden.value)
        assertFalse(server.status.value.allowAnnotation)
        server.setAllowAnnotation(true)
        assertFalse(server.status.value.allowAnnotation, "批注层隐藏时有效 allowAnnotation 仍应为 false")
        // 恢复批注层：回到用户此前设置（true）
        server.setAnnotationsHidden(false)
        assertFalse(server.annotationsHidden.value)
        assertTrue(server.status.value.allowAnnotation)

        server.stop()
        assertIs<ServerState.Stopped>(server.state.value)
        assertTrue(server.currentStatus().allowAnnotation) // stop 后恢复默认状态
        assertFalse(server.annotationsHidden.value)
        assertNull(server.frameCache.latest())
    }
}
