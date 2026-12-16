package com.hpu.airboard

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/**
 * Android 唯一入口 Activity（Compose）。
 * 录屏授权（MediaProjection）与通知权限通过 `rememberSharingHost()` 的 ActivityResult 启动器在首页触发，
 * 授权成功后由 `ScreenCaptureService` 以媒体投影前台服务保活采集。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            App()
        }
    }
}
