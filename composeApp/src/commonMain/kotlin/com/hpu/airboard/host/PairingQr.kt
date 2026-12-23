package com.hpu.airboard.host

/**
 * 配对二维码（组 19 组 1）：二维码内容 = `http://<IP>:<port>/?code=<6 位配对码>`。
 *
 * 扫码打开后浏览器自动提交配对码（见 web/www/index.html 的 `?code=` 自动配对），
 * 协议语义不变——二维码只是已有 URL 的另一种输入方式。
 */
fun pairingQrContent(host: String, port: Int, code: String): String =
    "http://$host:$port/?code=$code"

/**
 * 首页二维码可见性状态机：仅共享中可用；未共享时强制隐藏且不可切换。
 *
 * 纯函数便于 desktopTest 直接覆盖；UI 侧用弹窗承载二维码，卡片本身不变形。
 */
data class PairingQrUiState(
    val available: Boolean,
    val visible: Boolean,
)

fun pairingQrUiState(isSharing: Boolean, visible: Boolean): PairingQrUiState =
    PairingQrUiState(available = isSharing, visible = isSharing && visible)

/** 未共享时没有二维码功能，切换入口不显示。 */
fun canTogglePairingQr(isSharing: Boolean): Boolean = isSharing
