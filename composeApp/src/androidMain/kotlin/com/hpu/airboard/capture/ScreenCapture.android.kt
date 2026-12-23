package com.hpu.airboard.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android 屏幕采集实现：MediaProjection + VirtualDisplay + ImageReader(RGBA_8888)。
 *
 * 生命周期（必须由 `ScreenCaptureService` 驱动，保证 Android 14+ 的前台服务顺序约束）：
 * 1. Activity 通过 `ActivityResult` 取得 MediaProjection 授权结果（resultCode + data）；
 * 2. 前台服务先调用 `startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)`，
 *    再调用 [beginProjection] 创建 MediaProjection；
 * 3. 先 `registerCallback` 再 `createVirtualDisplay`（Android 14+ 强制要求）；
 * 4. `ImageReader.OnImageAvailableListener` 只保留最新一张 Bitmap（限频 10 fps），旧帧直接丢弃；
 * 5. 停止时按 VirtualDisplay → ImageReader → MediaProjection → HandlerThread 顺序释放。
 *
 * 该类的实例为进程级单例（[createScreenCapture] 返回同一对象），供前台服务与 UI/帧管线共享。
 */
class AndroidScreenCapture private constructor() : ScreenCapture {

    companion object {
        internal val instance: AndroidScreenCapture by lazy { AndroidScreenCapture() }

        private const val VIRTUAL_DISPLAY_NAME = "AirBoardCapture"
        private const val MAX_IMAGES = 2

        /** 采集限频：最低帧间隔 100ms（约 10 fps），避免无条件编码拖垮中低端机。 */
        private const val MIN_FRAME_INTERVAL_MS = 100L
    }

    private val lock = Any()

    private val _state = MutableStateFlow<CaptureState>(CaptureState.Idle)
    override val state: StateFlow<CaptureState> = _state.asStateFlow()

    @Volatile
    private var latest: PlatformImage? = null

    private var projection: MediaProjection? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null
    private var screenWidth: Int = 0
    private var screenHeight: Int = 0
    private var screenDensityDpi: Int = 0
    @Volatile
    private var lastAcceptedMs: Long = 0L

    /** Phase 3-2：无客户端暂停时跳过位图拷贝；降频时按最小间隔丢弃多余帧。 */
    @Volatile
    private var capturePaused: Boolean = false

    @Volatile
    private var minFrameIntervalMs: Long = MIN_FRAME_INTERVAL_MS

    private var onSystemStop: (() -> Unit)? = null

    /**
     * 采集授权必须由 Activity 的 ActivityResult 取得，因此接口层的 [start] 不会自行申请授权，
     * 而是返回 [CaptureStartResult.PermissionRequired]；真实启动入口为 [beginProjection]。
     */
    override suspend fun start(): CaptureStartResult {
        synchronized(lock) {
            if (projection != null) return CaptureStartResult.Started
        }
        return CaptureStartResult.PermissionRequired
    }

    /**
     * 在前台服务已调用 `startForeground` 之后创建 MediaProjection 并开始采集。
     * [onSystemStop] 在系统结束投影（用户在状态栏停止、权限被回收等）时回调，用于停止前台服务。
     */
    internal fun beginProjection(
        context: Context,
        resultCode: Int,
        data: Intent,
        onSystemStop: () -> Unit,
    ): CaptureStartResult {
        synchronized(lock) {
            if (projection != null) return CaptureStartResult.Started
            _state.value = CaptureState.Starting
            this.onSystemStop = onSystemStop

            val appContext = context.applicationContext
            val manager = appContext.getSystemService(MediaProjectionManager::class.java)
            if (manager == null) {
                _state.value = CaptureState.Error("系统不支持 MediaProjection")
                return CaptureStartResult.Unsupported("系统不支持 MediaProjection")
            }
            val mp = try {
                manager.getMediaProjection(resultCode, data)
            } catch (t: Throwable) {
                null
            }
            if (mp == null) {
                val message = "无法创建 MediaProjection（授权无效或已过期），请重新点击开始共享"
                _state.value = CaptureState.Error(message)
                return CaptureStartResult.Failure(message)
            }

            val thread = HandlerThread("AirBoardCapture").also { it.start() }
            val captureHandler = Handler(thread.looper)
            handlerThread = thread
            handler = captureHandler

            val size = resolveDisplaySize(appContext)
            screenWidth = size.first
            screenHeight = size.second
            screenDensityDpi = size.third

            val reader = try {
                ImageReader.newInstance(size.first, size.second, PixelFormat.RGBA_8888, MAX_IMAGES)
            } catch (t: Throwable) {
                releaseResourcesLocked()
                val message = "无法创建图像读取器：${t.message ?: t.javaClass.simpleName}"
                _state.value = CaptureState.Error(message)
                return CaptureStartResult.Failure(message)
            }
            reader.setOnImageAvailableListener({ r -> onImageAvailable(r) }, captureHandler)
            imageReader = reader

            projection = mp
            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    handleProjectionStopped(mp)
                }

                override fun onCapturedContentResize(width: Int, height: Int) {
                    // Android 14+：内容尺寸/方向变化（含横竖屏旋转）时重建采集面
                    if (width > 0 && height > 0) resizeInternal(width, height)
                }
            }
            projectionCallback = callback

            try {
                // 顺序要求：必须先 registerCallback，再 createVirtualDisplay（Android 14+ 强制）
                mp.registerCallback(callback, captureHandler)
                val display = mp.createVirtualDisplay(
                    VIRTUAL_DISPLAY_NAME,
                    size.first,
                    size.second,
                    size.third,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface,
                    null,
                    captureHandler,
                )
                if (display == null) {
                    releaseResourcesLocked()
                    val message = "无法创建虚拟屏幕"
                    _state.value = CaptureState.Error(message)
                    return CaptureStartResult.Failure(message)
                }
                virtualDisplay = display
            } catch (t: Throwable) {
                releaseResourcesLocked()
                val message = "启动屏幕采集失败：${t.message ?: t.javaClass.simpleName}"
                _state.value = CaptureState.Error(message)
                return CaptureStartResult.Failure(message)
            }

            lastAcceptedMs = 0L
            _state.value = CaptureState.Running
            return CaptureStartResult.Started
        }
    }

    override suspend fun stop() {
        stopCaptureNow()
    }

    /** 立即停止采集并释放平台资源（幂等，可在任意线程调用）。 */
    internal fun stopCaptureNow() {
        synchronized(lock) {
            onSystemStop = null
            val wasActive = projection != null || imageReader != null || virtualDisplay != null
            val current = _state.value
            releaseResourcesLocked()
            if (wasActive || current is CaptureState.Running || current is CaptureState.Starting) {
                if (current !is CaptureState.Error) {
                    _state.value = CaptureState.Stopped
                }
            }
        }
    }

    /** 旧版本（API < 34）屏幕旋转时由前台服务 `onConfigurationChanged` 调用。 */
    internal fun resizeToDisplay(context: Context) {
        // Android 14+ 统一由 MediaProjection.Callback.onCapturedContentResize 驱动，避免两个来源互相覆盖
        if (Build.VERSION.SDK_INT >= 34) return
        val size = resolveDisplaySize(context.applicationContext)
        resizeInternal(size.first, size.second)
    }

    override fun latestFrame(): PlatformImage? = latest

    override fun setCaptureMode(paused: Boolean, minIntervalMs: Long) {
        synchronized(lock) {
            val wasPaused = capturePaused
            capturePaused = paused
            minFrameIntervalMs = minIntervalMs.coerceAtLeast(1L)
            if (wasPaused && !paused) {
                // 恢复后立即接受第一帧，不等上一个间隔
                lastAcceptedMs = 0L
            }
        }
    }

    // ------------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------------

    private fun handleProjectionStopped(mp: MediaProjection) {
        var callback: (() -> Unit)? = null
        synchronized(lock) {
            if (projection !== mp) return
            releaseResourcesLocked()
            _state.value = CaptureState.Stopped
            callback = onSystemStop
            onSystemStop = null
        }
        runCatching { callback?.invoke() }
    }

    private fun resizeInternal(width: Int, height: Int) {
        synchronized(lock) {
            val mp = projection ?: return
            if (_state.value !is CaptureState.Running) return
            if (width == screenWidth && height == screenHeight && virtualDisplay != null) return
            val captureHandler = handler ?: return
            try {
                // 先创建新采集面，成功后再替换，避免旋转过程中丢帧
                val newReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, MAX_IMAGES)
                newReader.setOnImageAvailableListener({ r -> onImageAvailable(r) }, captureHandler)
                val existingDisplay = virtualDisplay
                if (existingDisplay != null) {
                    // 复用同一个 VirtualDisplay：Android 14+ 对同一 MediaProjection token 再次调用
                    // createVirtualDisplay 会被系统判定 "Reusing token" 并直接停止整个投影
                    // （旋转后共享被系统结束）；resize + setSurface 是旋转/尺寸变化的正确重建方式。
                    try {
                        existingDisplay.resize(width, height, screenDensityDpi)
                        existingDisplay.surface = newReader.surface
                    } catch (t: Throwable) {
                        runCatching { newReader.close() }
                        return
                    }
                    val oldReader = imageReader
                    imageReader = newReader
                    screenWidth = width
                    screenHeight = height
                    lastAcceptedMs = 0L
                    runCatching { oldReader?.close() }
                } else {
                    val newDisplay = mp.createVirtualDisplay(
                        VIRTUAL_DISPLAY_NAME,
                        width,
                        height,
                        screenDensityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        newReader.surface,
                        null,
                        captureHandler,
                    )
                    if (newDisplay == null) {
                        runCatching { newReader.close() }
                        return
                    }
                    virtualDisplay = newDisplay
                    imageReader = newReader
                    screenWidth = width
                    screenHeight = height
                    lastAcceptedMs = 0L
                }
            } catch (t: Throwable) {
                // 旋转过程中的单次重建失败不终止采集：保留旧采集面继续工作
            }
        }
    }

    private fun onImageAvailable(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (t: Throwable) {
            null
        } ?: return
        try {
            if (_state.value !is CaptureState.Running) return
            // 无客户端暂停 / 低频自适应：直接丢弃多余帧，避免整屏位图分配与拷贝
            if (capturePaused) return
            val now = SystemClock.elapsedRealtime()
            if (lastAcceptedMs != 0L && now - lastAcceptedMs < minFrameIntervalMs) return
            lastAcceptedMs = now

            val plane = image.planes[0]
            val width = image.width
            val height = image.height
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            if (width <= 0 || height <= 0 || pixelStride <= 0 || rowStride < pixelStride * width) return

            val rowPadding = rowStride - pixelStride * width
            val paddedWidth = width + rowPadding / pixelStride
            val buffer = plane.buffer
            buffer.rewind()

            val raw = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
            raw.copyPixelsFromBuffer(buffer)
            val frameBitmap = if (paddedWidth != width) {
                // createBitmap 立即拷贝裁剪区域，之后即可回收带 rowPadding 的中间位图，避免双份全屏位图等待 GC
                Bitmap.createBitmap(raw, 0, 0, width, height).also { raw.recycle() }
            } else {
                raw
            }
            latest = PlatformImage(frameBitmap)
        } catch (t: Throwable) {
            // 单帧转换失败直接丢弃，继续等待下一帧
        } finally {
            runCatching { image.close() }
        }
    }

    /** 调用方必须持有 [lock]。 */
    private fun releaseResourcesLocked() {
        val display = virtualDisplay
        virtualDisplay = null
        runCatching { display?.release() }

        val reader = imageReader
        imageReader = null
        runCatching { reader?.close() }

        val mp = projection
        val callback = projectionCallback
        projection = null
        projectionCallback = null
        if (mp != null && callback != null) {
            runCatching { mp.unregisterCallback(callback) }
        }
        if (mp != null) {
            // 先把 projection 置空再 stop，避免 onStop 回调重入
            runCatching { mp.stop() }
        }

        val thread = handlerThread
        handlerThread = null
        handler = null
        runCatching { thread?.quitSafely() }

        latest = null
        screenWidth = 0
        screenHeight = 0
        lastAcceptedMs = 0L
        capturePaused = false
        minFrameIntervalMs = MIN_FRAME_INTERVAL_MS
    }

    private fun resolveDisplaySize(context: Context): Triple<Int, Int, Int> {
        val windowManager = context.getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= 30) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            val dpi = context.resources.displayMetrics.densityDpi
            Triple(bounds.width(), bounds.height(), dpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        }
    }
}

actual fun createScreenCapture(): ScreenCapture = AndroidScreenCapture.instance
