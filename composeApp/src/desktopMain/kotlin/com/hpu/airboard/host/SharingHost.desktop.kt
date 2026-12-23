package com.hpu.airboard.host

import androidx.compose.runtime.Composable
import com.hpu.airboard.DesktopGuidance
import com.hpu.airboard.DesktopOs
import com.hpu.airboard.capture.CaptureStartResult
import com.hpu.airboard.capture.DesktopScreenCapture
import java.awt.GraphicsEnvironment

/** `chooseScreen` 的结果：成功返回选中的屏幕信息，失败返回明确原因。 */
sealed interface ScreenChoiceResult {
    data class Success(val screen: DesktopScreenInfo) : ScreenChoiceResult
    data class Failure(val reason: String) : ScreenChoiceResult
}

/**
 * Desktop 共享宿主（Phase 2）：驱动 [DesktopScreenCapture]，并补齐多屏、DPI 与平台引导。
 *
 * - 多屏：`listScreens()` 枚举屏幕（headless 时为空）；`chooseScreen(screenId)` 选择目标屏，默认主屏；
 *   共享进行中禁止切换（返回 [ScreenChoiceResult.Failure] 且原因为
 *   [DesktopGuidance.SWITCH_SCREEN_WHILE_SHARING]），不静默失败。
 * - DPI：屏幕的 `scaleX`/`scaleY` 来自 `GraphicsConfiguration.defaultTransform`，
 *   采集端按目标屏物理像素取帧，编码仍由 `DesktopFrameEncoder` 约束最长边 ≤ 1280。
 * - 权限/环境引导（仅文案）：
 *   - macOS 采集失败信息附带 [DesktopGuidance.MACOS_SCREEN_RECORDING_HINT]；
 *   - Windows 首次共享成功后由批次 2 的 UI 展示 [DesktopGuidance.WINDOWS_FIREWALL_HINT]；
 *   - headless 时 `listScreens()` 返回空、`requestScreenCapture()` 返回
 *     [DesktopGuidance.HEADLESS_FAILURE_REASON]，不抛未捕获异常。
 *
 * 构造时不创建 Window，也不触发真实采集；采集仅在 [requestScreenCapture] 被调用时开始，
 * 因此可在 desktopTest 中通过注入 [DesktopHostEnvironment] 进行无头测试。
 * 本类提供进程级共享实例 [shared]（[rememberSharingHost] 返回该实例），桌面 UI 的屏幕选择、
 * 开始/停止共享与关闭确认均操作同一实例。
 */
class DesktopSharingHost internal constructor(
    private val env: DesktopHostEnvironment = defaultDesktopHostEnvironment(),
) : SharingHost {

    companion object {
        /**
         * 进程级共享实例：首页 `App()` 与桌面屏幕选择/关闭确认必须操作同一个宿主，
         * 否则 `chooseScreen` 或 `stopScreenCapture` 不会作用于实际采集实例。
         */
        internal val shared: DesktopSharingHost by lazy { DesktopSharingHost() }
    }

    /** 用户显式选择的屏幕 id；null 表示默认主屏。 */
    @Volatile
    private var chosenScreenId: String? = null

    /** 当前是否处于共享进行中（成功启动后置 true，停止后置 false）。 */
    @Volatile
    internal var sharingActive: Boolean = false
        private set

    /** 当前选中的屏幕（未显式选择时为主屏；headless 时为 null）。 */
    val selectedScreen: DesktopScreenInfo?
        get() {
            val screens = listScreens()
            if (screens.isEmpty()) return null
            return screens.firstOrNull { it.id == chosenScreenId }
                ?: screens.firstOrNull { it.isPrimary }
                ?: screens.first()
        }

    /** 枚举当前可用屏幕；headless 环境返回空列表。 */
    fun listScreens(): List<DesktopScreenInfo> {
        if (env.isHeadless()) return emptyList()
        return env.listScreens()
    }

    /**
     * 选择目标屏（UI 入口在批次 2 接入）。
     * - 共享进行中：返回 Failure("共享中不能切换屏幕，请先停止共享")，不改变当前选择；
     * - headless：返回 Failure(headless environment ...)；
     * - 非法 id：返回 Failure("未找到屏幕：<id>")。
     */
    fun chooseScreen(screenId: String): ScreenChoiceResult {
        if (sharingActive) return ScreenChoiceResult.Failure(DesktopGuidance.SWITCH_SCREEN_WHILE_SHARING)
        if (env.isHeadless()) return ScreenChoiceResult.Failure(DesktopGuidance.HEADLESS_FAILURE_REASON)
        val screen = env.listScreens().firstOrNull { it.id == screenId }
            ?: return ScreenChoiceResult.Failure("未找到屏幕：$screenId")
        chosenScreenId = screen.id
        return ScreenChoiceResult.Success(screen)
    }

    override suspend fun requestScreenCapture(): CaptureStartResult {
        if (env.isHeadless()) {
            return CaptureStartResult.Failure(DesktopGuidance.HEADLESS_FAILURE_REASON)
        }
        val screens = env.listScreens()
        if (screens.isEmpty()) {
            return CaptureStartResult.Failure(DesktopGuidance.HEADLESS_FAILURE_REASON)
        }
        val target = screens.firstOrNull { it.id == chosenScreenId }
            ?: screens.firstOrNull { it.isPrimary }
            ?: screens.first()
        val result = env.startCapture(target.id)
        return when (result) {
            CaptureStartResult.Started -> {
                sharingActive = true
                CaptureStartResult.Started
            }
            is CaptureStartResult.Failure -> CaptureStartResult.Failure(
                DesktopGuidance.withPlatformHint(result.message, env.os()),
            )
            else -> result
        }
    }

    override suspend fun stopScreenCapture() {
        try {
            env.stopCapture()
        } finally {
            sharingActive = false
        }
    }
}

/**
 * DesktopSharingHost 的可测试环境抽象：默认实现走 AWT `GraphicsEnvironment` 与
 * [DesktopScreenCapture] 单例；测试可注入假实现以覆盖 headless、多屏与共享中切换路径，
 * 无需真实图形设备或窗口。
 */
internal class DesktopHostEnvironment(
    val isHeadless: () -> Boolean = { GraphicsEnvironment.isHeadless() },
    val listScreens: () -> List<DesktopScreenInfo> = { enumerateDesktopScreens() },
    val os: () -> DesktopOs = { DesktopOs.current },
    val startCapture: suspend (screenId: String) -> CaptureStartResult = { screenId ->
        DesktopScreenCapture.instance.startForScreen(screenId)
    },
    val stopCapture: suspend () -> Unit = { DesktopScreenCapture.instance.stop() },
)

internal fun defaultDesktopHostEnvironment(): DesktopHostEnvironment = DesktopHostEnvironment()

@Composable
actual fun rememberSharingHost(): SharingHost = DesktopSharingHost.shared
