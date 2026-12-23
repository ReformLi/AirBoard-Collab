package com.hpu.airboard.capture

import com.hpu.airboard.DesktopGuidance
import com.hpu.airboard.DesktopOs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.Rectangle
import java.awt.Robot
import java.awt.image.BufferedImage
import kotlin.math.roundToInt

/**
 * Desktop JVM 屏幕采集实现（基于 `java.awt.Robot`，供桌面联调与 Phase 2 复用）。
 *
 * - 支持多屏：按 `screen-<index>` 选择目标屏，默认主屏（`start()` 等价于 `startForScreen(null)`）；
 * - 支持 HiDPI / Retina：通过目标屏 `GraphicsConfiguration.defaultTransform` 的 scaleX/scaleY
 *   计算期望物理像素尺寸，并用 `Robot.createMultiResolutionScreenCapture` 取原生分辨率变体
 *   （变体尺寸等于逻辑尺寸 × scale 时优先，否则取面积最大的变体），避免只抓到逻辑像素；
 * - 约 8 fps（120 ms 间隔），只保留最新一帧，旧帧直接丢弃；
 * - 无图形环境（headless）或系统拒绝时返回 [CaptureStartResult.Failure]，不抛异常；
 * - 编码阶段仍由 [DesktopFrameEncoder] 约束最长边不超过 `maxLongEdge`（AppConfig 为 1280）。
 */
class DesktopScreenCapture : ScreenCapture {

    companion object {
        internal val instance: DesktopScreenCapture by lazy { DesktopScreenCapture() }
        private const val CAPTURE_INTERVAL_MS = 120L

        /** 暂停期间检查是否恢复的轮询间隔（毫秒）。 */
        private const val PAUSED_POLL_INTERVAL_MS = 100L
    }

    private data class CaptureTarget(
        val bounds: Rectangle,
        val scaleX: Double,
        val scaleY: Double,
    )

    private val _state = MutableStateFlow<CaptureState>(CaptureState.Idle)
    override val state: StateFlow<CaptureState> = _state.asStateFlow()

    @Volatile
    private var latest: PlatformImage? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var captureJob: Job? = null

    /** Phase 3-2：无客户端暂停（跳过 Robot 抓屏）与自适应最小帧间隔。 */
    @Volatile
    private var capturePaused: Boolean = false

    @Volatile
    private var minFrameIntervalMs: Long = CAPTURE_INTERVAL_MS

    override suspend fun start(): CaptureStartResult = startForScreen(null)

    /**
     * 在指定屏幕上开始采集（desktopMain 专用入口，供 [com.hpu.airboard.host.DesktopSharingHost] 调用）。
     *
     * @param screenId 目标屏 id（`screen-<index>`，由 desktopMain 屏幕枚举生成）；null 或无法解析时使用主屏。
     */
    suspend fun startForScreen(screenId: String? = null): CaptureStartResult {
        if (_state.value is CaptureState.Running) return CaptureStartResult.Started
        _state.value = CaptureState.Starting
        return try {
            if (GraphicsEnvironment.isHeadless()) {
                _state.value = CaptureState.Error(DesktopGuidance.HEADLESS_FAILURE_REASON)
                return CaptureStartResult.Failure(DesktopGuidance.HEADLESS_FAILURE_REASON)
            }
            val target = resolveTarget(screenId)
            if (target == null) {
                val message = DesktopGuidance.withPlatformHint("无法获取目标屏幕尺寸", DesktopOs.current)
                _state.value = CaptureState.Error(message)
                return CaptureStartResult.Failure(message)
            }
            val robot = Robot()
            captureJob?.cancel()
            capturePaused = false
            minFrameIntervalMs = CAPTURE_INTERVAL_MS
            captureJob = scope.launch {
                while (isActive) {
                    // 无客户端暂停期间不抓屏、不分配/编码新帧，仅低频检查是否恢复
                    if (capturePaused) {
                        delay(PAUSED_POLL_INTERVAL_MS)
                        continue
                    }
                    // 固定周期节拍：扣除抓屏耗时，避免 delay(interval) 叠加处理时间降低采集帧率。
                    val cycleStartNs = System.nanoTime()
                    try {
                        val image = captureFrame(robot, target)
                        latest = PlatformImage(image)
                    } catch (t: Throwable) {
                        val detail = t.message ?: t.javaClass.simpleName
                        _state.value = CaptureState.Error(
                            DesktopGuidance.withPlatformHint("桌面屏幕采集失败：$detail", DesktopOs.current),
                        )
                        break
                    }
                    val elapsedMs = (System.nanoTime() - cycleStartNs) / 1_000_000L
                    delay((minFrameIntervalMs - elapsedMs).coerceAtLeast(1L))
                }
            }
            _state.value = CaptureState.Running
            CaptureStartResult.Started
        } catch (t: Throwable) {
            // HeadlessException / AWTException / SecurityException 等统一兜底
            latest = null
            val detail = t.message ?: t.javaClass.simpleName
            val message = DesktopGuidance.withPlatformHint("无法开始桌面屏幕采集：$detail", DesktopOs.current)
            _state.value = CaptureState.Error(message)
            CaptureStartResult.Failure(message)
        }
    }

    override suspend fun stop() {
        captureJob?.cancel()
        captureJob = null
        capturePaused = false
        minFrameIntervalMs = CAPTURE_INTERVAL_MS
        latest = null
        _state.value = CaptureState.Stopped
    }

    override fun latestFrame(): PlatformImage? = latest

    override fun setCaptureMode(paused: Boolean, minIntervalMs: Long) {
        capturePaused = paused
        minFrameIntervalMs = minIntervalMs.coerceAtLeast(1L)
    }

    /** 解析目标屏：`screen-<index>` → 对应设备；null/越界时回退到系统主屏（再回退首屏）。 */
    private fun resolveTarget(screenId: String?): CaptureTarget? {
        return try {
            val env = GraphicsEnvironment.getLocalGraphicsEnvironment()
            val devices = env.screenDevices
            if (devices.isEmpty()) return null
            val index = screenId
                ?.removePrefix("screen-")
                ?.toIntOrNull()
                ?.takeIf { it in devices.indices }
            val device = if (index != null) devices[index] else (env.defaultScreenDevice ?: devices[0])
            val config = device.defaultConfiguration
            val bounds = Rectangle(config.bounds)
            if (bounds.width <= 0 || bounds.height <= 0) return null
            val transform = config.defaultTransform
            CaptureTarget(bounds = bounds, scaleX = transform.scaleX, scaleY = transform.scaleY)
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * 抓取一帧：优先取原生物理分辨率变体，避免 HiDPI 屏只得到逻辑像素。
     * 若平台不支持多分辨率采集或失败，则退回普通 `createScreenCapture`。
     */
    private fun captureFrame(robot: Robot, target: CaptureTarget): BufferedImage {
        val expectedWidth = (target.bounds.width * target.scaleX).roundToInt().coerceAtLeast(1)
        val expectedHeight = (target.bounds.height * target.scaleY).roundToInt().coerceAtLeast(1)
        return try {
            val multi = robot.createMultiResolutionScreenCapture(target.bounds)
            val variants = multi.resolutionVariants
            val chosen = variants.firstOrNull {
                it.getWidth(null) == expectedWidth && it.getHeight(null) == expectedHeight
            } ?: variants.maxByOrNull { it.getWidth(null).toLong() * it.getHeight(null).toLong() }
            when (chosen) {
                null -> robot.createScreenCapture(target.bounds)
                is BufferedImage -> chosen
                else -> toBufferedImage(chosen)
            }
        } catch (t: Throwable) {
            robot.createScreenCapture(target.bounds)
        }
    }

    private fun toBufferedImage(image: Image): BufferedImage {
        val width = image.getWidth(null).coerceAtLeast(1)
        val height = image.getHeight(null).coerceAtLeast(1)
        val out = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        try {
            g.drawImage(image, 0, 0, null)
        } finally {
            g.dispose()
        }
        return out
    }
}

actual fun createScreenCapture(): ScreenCapture = DesktopScreenCapture.instance
