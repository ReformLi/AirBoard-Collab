package com.hpu.airboard.host

import com.hpu.airboard.DesktopGuidance
import com.hpu.airboard.DesktopOs
import com.hpu.airboard.capture.CaptureStartResult
import kotlinx.coroutines.runBlocking
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * DesktopSharingHost 采集宿主测试（无需真实窗口，headless 环境也可运行）：
 * 1. headless：listScreens 为空、requestScreenCapture 返回明确 headless environment 失败；
 * 2. 多屏枚举与 DPI 读取：非 headless 时枚举非空，scaleX/scaleY 为正；
 * 3. chooseScreen 非法 id 返回错误；
 * 4. 共享进行中 chooseScreen 返回明确错误且不改变选择；停止后可切换并用于下一次采集；
 * 5. macOS 采集失败文案附带屏幕录制引导，非 macOS 不附带。
 */
class DesktopSharingHostTest {

    private fun screen(
        id: String,
        x: Int = 0,
        y: Int = 0,
        width: Int = 1920,
        height: Int = 1080,
        scaleX: Double = 1.0,
        scaleY: Double = 1.0,
        primary: Boolean = false,
    ) = DesktopScreenInfo(
        id = id,
        bounds = Rectangle(x, y, width, height),
        scaleX = scaleX,
        scaleY = scaleY,
        isPrimary = primary,
    )

    private fun fakeEnv(
        headless: Boolean = false,
        screens: List<DesktopScreenInfo> = listOf(
            screen("screen-0", primary = true),
            screen("screen-1", x = 1920, width = 1280, height = 720),
        ),
        os: DesktopOs = DesktopOs.WINDOWS,
        startResult: CaptureStartResult = CaptureStartResult.Started,
        startedOn: MutableList<String>? = null,
        stoppedCount: IntArray? = null,
    ): DesktopHostEnvironment = DesktopHostEnvironment(
        isHeadless = { headless },
        listScreens = { screens },
        os = { os },
        startCapture = { screenId ->
            startedOn?.add(screenId)
            startResult
        },
        stopCapture = {
            if (stoppedCount != null) stoppedCount[0] += 1
        },
    )

    @Test
    fun headlessEnvironmentReturnsEmptyScreensAndExplicitFailure() = runBlocking {
        val host = DesktopSharingHost(fakeEnv(headless = true, screens = emptyList()))
        assertTrue(host.listScreens().isEmpty(), "headless 环境 listScreens 应为空")
        assertEquals(null, host.selectedScreen)

        val result = host.requestScreenCapture()
        assertIs<CaptureStartResult.Failure>(result)
        assertTrue(
            result.message.contains("headless environment"),
            "失败原因应包含 headless environment，实际：${result.message}",
        )
        assertEquals(DesktopGuidance.HEADLESS_FAILURE_REASON, result.message)
        assertFalse(host.sharingActive, "headless 启动失败不应进入共享状态")
    }

    @Test
    fun enumeratesNonEmptyScreensAndDpiWhenNotHeadless() {
        if (GraphicsEnvironment.isHeadless()) {
            // CI/无图形会话下跳过真实枚举断言（headless 路径已由上一个用例覆盖）
            return
        }
        val screens = enumerateDesktopScreens()
        assertTrue(screens.isNotEmpty(), "非 headless 环境应至少枚举到 1 块屏幕")
        assertTrue(screens.any { it.isPrimary }, "应存在主屏标记")
        screens.forEachIndexed { index, info ->
            assertEquals("screen-$index", info.id)
            assertTrue(info.bounds.width > 0 && info.bounds.height > 0, "屏幕边界尺寸应为正")
            assertTrue(info.scaleX > 0.0 && info.scaleY > 0.0, "DPI scaleX/scaleY 应大于 0")
            assertTrue(info.physicalWidth >= info.bounds.width)
            assertTrue(info.physicalHeight >= info.bounds.height)
        }
        val host = DesktopSharingHost()
        val hostScreens = host.listScreens()
        assertEquals(screens.size, hostScreens.size)
        assertNotNull(host.selectedScreen, "默认应选中主屏")
        assertTrue(host.selectedScreen!!.isPrimary, "未显式选择时应默认主屏")
    }

    @Test
    fun chooseScreenRejectsUnknownId() {
        val host = DesktopSharingHost(fakeEnv())
        val primaryId = host.selectedScreen?.id

        val result = host.chooseScreen("screen-404")
        assertIs<ScreenChoiceResult.Failure>(result)
        assertTrue(result.reason.contains("screen-404"), "错误信息应包含非法 id，实际：${result.reason}")
        assertEquals(primaryId, host.selectedScreen?.id, "非法 id 不应改变当前选择")
        assertFalse(host.sharingActive)
    }

    @Test
    fun chooseScreenIsRejectedWhileSharingAndWorksAfterStop() = runBlocking {
        val startedOn = mutableListOf<String>()
        val stoppedCount = intArrayOf(0)
        val host = DesktopSharingHost(fakeEnv(startedOn = startedOn, stoppedCount = stoppedCount))

        val start = host.requestScreenCapture()
        assertEquals(CaptureStartResult.Started, start)
        assertTrue(host.sharingActive, "启动成功后应标记共享进行中")
        assertEquals(listOf("screen-0"), startedOn, "默认应在主屏开始采集")

        val rejected = host.chooseScreen("screen-1")
        assertIs<ScreenChoiceResult.Failure>(rejected)
        assertEquals(DesktopGuidance.SWITCH_SCREEN_WHILE_SHARING, rejected.reason)
        assertEquals("screen-0", host.selectedScreen?.id, "共享中切换失败不应改变选择")

        host.stopScreenCapture()
        assertFalse(host.sharingActive)
        assertEquals(1, stoppedCount[0], "停止时应调用一次采集停止")

        val switched = host.chooseScreen("screen-1")
        assertIs<ScreenChoiceResult.Success>(switched)
        assertEquals("screen-1", switched.screen.id)
        assertEquals("screen-1", host.selectedScreen?.id)

        val restart = host.requestScreenCapture()
        assertEquals(CaptureStartResult.Started, restart)
        assertEquals(listOf("screen-0", "screen-1"), startedOn, "切换后应从新屏幕开始采集")
    }

    @Test
    fun macOsCaptureFailureCarriesScreenRecordingGuidance() = runBlocking {
        val failure = CaptureStartResult.Failure("无法开始桌面屏幕采集：Robot 初始化失败")
        val macHost = DesktopSharingHost(fakeEnv(os = DesktopOs.MACOS, startResult = failure))
        val macResult = macHost.requestScreenCapture()
        assertIs<CaptureStartResult.Failure>(macResult)
        assertTrue(
            macResult.message.contains(DesktopGuidance.MACOS_SCREEN_RECORDING_HINT),
            "macOS 采集失败应附带屏幕录制引导，实际：${macResult.message}",
        )
        assertFalse(macHost.sharingActive)

        val winHost = DesktopSharingHost(fakeEnv(os = DesktopOs.WINDOWS, startResult = failure))
        val winResult = winHost.requestScreenCapture()
        assertIs<CaptureStartResult.Failure>(winResult)
        assertFalse(
            winResult.message.contains(DesktopGuidance.MACOS_SCREEN_RECORDING_HINT),
            "非 macOS 不应附带 macOS 屏幕录制引导",
        )

        assertEquals(DesktopOs.MACOS, DesktopOs.detect("Mac OS X"))
        assertEquals(DesktopOs.WINDOWS, DesktopOs.detect("Windows 11"))
        assertEquals(DesktopOs.LINUX, DesktopOs.detect("Linux"))
    }
}
