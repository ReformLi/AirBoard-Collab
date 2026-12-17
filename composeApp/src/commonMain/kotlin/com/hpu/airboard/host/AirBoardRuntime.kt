package com.hpu.airboard.host

import com.hpu.airboard.capture.createFrameChangeDetector
import com.hpu.airboard.capture.createFrameEncoder
import com.hpu.airboard.capture.createScreenCapture
import com.hpu.airboard.server.KtorAirBoardServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * 发起端进程级运行时（commonMain 单例）：
 * 控制器持有长生命周期协程作用域，避免 Activity 旋转/重组导致采集帧管线被取消。
 */
object AirBoardRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val controller: AirBoardController by lazy {
        AirBoardController(
            server = KtorAirBoardServer(),
            capture = createScreenCapture(),
            encoder = createFrameEncoder(),
            scope = scope,
            changeDetector = createFrameChangeDetector(),
        )
    }
}
