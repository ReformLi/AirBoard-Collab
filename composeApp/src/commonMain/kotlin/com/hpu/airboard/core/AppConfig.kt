package com.hpu.airboard.core

/**
 * AirBoard 全局配置常量（commonMain）。
 *
 * 这里只放跨平台共享的协议/业务参数；平台相关的采集参数与打包配置放在各 target 中。
 */
object AppConfig {
    // ===== 品牌与版本 =====
    const val APP_NAME: String = "AirBoard"
    const val APP_NAME_ZH: String = "同屏批注"
    const val APP_SLOGAN: String = "免安装的局域网同屏与实时批注工具"
    const val APP_VERSION: String = "1.0.0"
    const val PROTOCOL_VERSION: Int = 1

    // ===== 本地服务 =====
    const val DEFAULT_PORT: Int = 8080

    /** 端口冲突时依次尝试 [DEFAULT_PORT, DEFAULT_PORT + PORT_ATTEMPTS)，即 8080..8099。 */
    const val PORT_ATTEMPTS: Int = 20
    const val BIND_HOST_ALL: String = "0.0.0.0"

    // ===== 配对码 =====
    const val PAIRING_CODE_LENGTH: Int = 6
    const val PAIRING_MAX_ATTEMPTS: Int = 10
    const val PAIRING_WINDOW_MS: Long = 60_000L

    // ===== 画面采集与编码 =====
    /** 最长边上限（像素），横竖屏均按最长边等比缩放（优化后 1280，改善放大清晰度）。 */
    const val MAX_FRAME_LONG_EDGE: Int = 1280
    /** JPEG 质量（优化后 80，减少压缩痕迹）。 */
    const val JPEG_QUALITY: Int = 80
    /** 浏览器轮询 /frame.jpg 的基准间隔（毫秒）。 */
    const val FRAME_POLL_INTERVAL_MS: Long = 200L

    // ===== 变化检测与按需推帧（Phase 3-2） =====
    /** 变化检测阈值：差异采样点占比超过该比例才视为画面变化（0.2%，优化后更灵敏）。 */
    const val FRAME_CHANGE_THRESHOLD_RATIO: Double = 0.002
    /** 变化检测采样网格边长：32 → 32×32 = 1024 个采样点（避免逐像素对比）。 */
    const val FRAME_CHANGE_SAMPLE_GRID: Int = 32
    /** 无客户端且无 HTTP 请求持续该毫秒数后暂停采集与编码（15 秒）。 */
    const val IDLE_PAUSE_TIMEOUT_MS: Long = 15_000L
    /** 连续多少次采样对比无变化后降低采集频率（10 次）。 */
    const val ADAPTIVE_IDLE_AFTER_N_UNCHANGED: Int = 10
    /** 降频后的采集间隔（毫秒）：1fps（原 500ms / 2fps 进一步降低静态开销）。 */
    const val ADAPTIVE_IDLE_INTERVAL_MS: Long = 1000L
    /** 检测到变化后保持高频采集的时间窗口（5 秒）。 */
    const val ADAPTIVE_RECOVER_MS: Long = 5_000L

    // ===== WebSocket / 协议限制 =====
    /** 单条文本消息 UTF-8 字节上限：64 KiB。 */
    const val MAX_MESSAGE_BYTES: Int = 64 * 1024
    /** 握手完成后必须在此时间内发送 hello。 */
    const val WS_HELLO_TIMEOUT_MS: Long = 5_000L
    const val MIN_STROKE_ID_LENGTH: Int = 8
    const val MAX_STROKE_ID_LENGTH: Int = 64
    const val MIN_CLIENT_ID_LENGTH: Int = 8
    const val MAX_CLIENT_ID_LENGTH: Int = 64
    const val MAX_CLIENT_NAME_LENGTH: Int = 32

    // ===== 标注状态机 =====
    /** 单会话最多保留的笔画数；达到上限后拒绝新笔画（不淘汰旧笔画）。 */
    const val MAX_STROKES: Int = 2_000
    /** 单条自由笔画最多保留的采样点数；超出部分丢弃。 */
    const val MAX_POINTS_PER_STROKE: Int = 4_096
    /** lineWidth 允许档位。 */
    val ALLOWED_LINE_WIDTHS: List<Int> = listOf(2, 4, 8)
    /** lineWidth 的参考长边（渲染时按显示区域最长边等比缩放）。 */
    const val WIDTH_REFERENCE_LONG_EDGE: Int = 960

    // ===== 画笔颜色（协议 draw_start.color 可选字段 / Stroke.color） =====
    /** 协议缺省画笔色与非法颜色回退值（与 UI Accent `#FF6B35` 一致，旧客户端兜底）。 */
    const val STROKE_COLOR_DEFAULT: String = "#FF6B35"

    /** UI 默认画笔色（红，高饱和色板；首次绘制由发起端显式随 `draw_start.color` 发送）。 */
    const val STROKE_COLOR_UI_DEFAULT: String = "#FF3B30"

    /**
     * 画笔调色板预设（高饱和 6 色：红 / 黄 / 绿 / 蓝 / 黑 / 白）。
     * 首项与 [STROKE_COLOR_UI_DEFAULT] 一致；黑色为纯黑 `#000000`，在深色画面上需可辨识。
     * 仅作为 UI 色板预设，协议字段 `Stroke.color` 仍接受任意合法 `#RRGGBB`。
     */
    val STROKE_COLOR_PRESETS: List<String> = listOf(
        "#FF3B30", // 红（UI 默认）
        "#FFCC00", // 黄
        "#34C759", // 绿
        "#007AFF", // 蓝
        "#000000", // 黑
        "#FFFFFF", // 白
    )

    private val STROKE_COLOR_REGEX: Regex = Regex("^#[0-9A-Fa-f]{6}$")
    /** 橡皮擦有效直径相对 lineWidth 的倍数。 */
    const val ERASER_WIDTH_MULTIPLIER: Int = 2
    /** 自由笔画最小采样距离（归一化坐标），浏览器与 Android 悬浮层一致（约 0.0015）。 */
    const val MIN_POINT_DISTANCE: Float = 0.0015f

    // ===== 悬浮层本地绘制（Phase 3-2 子批次 1） =====
    /**
     * 发起端（Android 悬浮层）本地绘制的固定 clientId（满足 `^[A-Za-z0-9_-]{8,64}$`）。
     * 不占用任何 WebSocket 会话：服务端在 `hello` 中遇到浏览器声明该 ID 时会重新分配随机 clientId。
     */
    const val LOCAL_OVERLAY_CLIENT_ID: String = "android-overlay"
    /** 悬浮层本地笔画 strokeId 前缀（完整形如 `android-overlay-1`，满足协议 strokeId 规则）。 */
    const val LOCAL_OVERLAY_STROKE_PREFIX: String = "android-overlay-"

    // ===== 桌面置顶批注层本地绘制（Phase 3-3） =====
    /** PC 桌面置顶批注层本地绘制的固定 clientId（与 Android 悬浮层隔离，避免撤销归属混淆）。 */
    const val LOCAL_DESKTOP_OVERLAY_CLIENT_ID: String = "desktop-overlay"
    /** 桌面置顶批注层本地笔画 strokeId 前缀（完整形如 `desktop-overlay-1`）。 */
    const val LOCAL_DESKTOP_OVERLAY_STROKE_PREFIX: String = "desktop-overlay-"

    // ===== WebSocket 自定义关闭码 =====
    const val WS_CLOSE_AUTH_FAILED: Int = 4001
    const val WS_CLOSE_HELLO_TIMEOUT: Int = 4002
    const val WS_CLOSE_SUPERSEDED: Int = 4003
    const val WS_CLOSE_MESSAGE_TOO_LARGE: Int = 4004
    const val WS_CLOSE_RATE_LIMITED: Int = 4005
    const val WS_CLOSE_POLICY_VIOLATION: Int = 1008
    const val WS_CLOSE_INTERNAL_ERROR: Int = 1011
    const val WS_CLOSE_GOING_AWAY: Int = 1001

    // ===== HTTP 内容类型 =====
    const val CONTENT_TYPE_HTML: String = "text/html; charset=utf-8"
    const val CONTENT_TYPE_JPEG: String = "image/jpeg"
    const val CONTENT_TYPE_JSON: String = "application/json; charset=utf-8"

    /** 校验 lineWidth 是否为协议允许的 2 / 4 / 8。 */
    fun isValidLineWidth(value: Int): Boolean = value == 2 || value == 4 || value == 8

    /** 校验画笔颜色是否为 `#RRGGBB`（6 位十六进制，大小写均可）。 */
    fun isValidStrokeColor(value: String?): Boolean = value != null && STROKE_COLOR_REGEX.matches(value)

    /**
     * 规范化画笔颜色：合法值统一大写（`#rrggbb` → `#RRGGBB`），缺省或非法值回退 [STROKE_COLOR_DEFAULT]。
     * 服务端/本地提交均用此规则，保证非法值不报错且各端渲染一致。
     */
    fun normalizeStrokeColor(value: String?): String =
        if (isValidStrokeColor(value)) value!!.uppercase() else STROKE_COLOR_DEFAULT

    /**
     * 是否为发起端本地（悬浮层 / 置顶批注层）专用 clientId。
     * 服务端在 `hello` 中遇到浏览器声明这些 ID 时会重新分配随机 clientId，防止冒用本地身份。
     */
    fun isLocalClientId(value: String): Boolean =
        value == LOCAL_OVERLAY_CLIENT_ID || value == LOCAL_DESKTOP_OVERLAY_CLIENT_ID

    /** 本地提交使用的笔画 ID 前缀：桌面置顶批注层与 Android 悬浮层各自独立。 */
    fun localStrokePrefix(clientId: String): String =
        if (clientId == LOCAL_DESKTOP_OVERLAY_CLIENT_ID) {
            LOCAL_DESKTOP_OVERLAY_STROKE_PREFIX
        } else {
            LOCAL_OVERLAY_STROKE_PREFIX
        }
}
