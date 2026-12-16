package com.hpu.airboard

import android.app.Application

/**
 * 应用级入口。
 * 进程内运行时（[com.hpu.airboard.host.AirBoardRuntime]）按需惰性初始化，不在此申请权限或启动服务；
 * 前台服务通知渠道由 `ScreenCaptureService` 在启动时创建。
 */
class AirBoardApplication : Application() {
    override fun onCreate() {
        super.onCreate()
    }
}
