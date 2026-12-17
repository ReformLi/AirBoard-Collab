package com.hpu.airboard

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.hpu.airboard.overlay.AndroidFloatingOverlay

/**
 * Android 唯一入口 Activity（Compose）。
 * 录屏授权（MediaProjection）与通知权限通过 `rememberSharingHost()` 的 ActivityResult 启动器在首页触发，
 * 授权成功后由 `ScreenCaptureService` 以媒体投影前台服务保活采集。
 *
 * 悬浮窗权限（`SYSTEM_ALERT_WINDOW`）不在此申请也不自动跳转：用户点击首页“悬浮批注层”卡片中的
 * “去系统设置开启”后才会打开系统设置页；返回前台时在 [onResume] 重新检查授权并刷新入口状态。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            App()
        }
    }

    override fun onResume() {
        super.onResume()
        // 从系统“显示在其他应用上层”设置页返回（或首次进入）时刷新悬浮层权限状态与入口卡片
        AndroidFloatingOverlay.refreshPermission(applicationContext)
    }
}
