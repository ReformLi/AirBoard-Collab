package com.hpu.airboard.protocol

import com.hpu.airboard.core.AppConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// ============================================================================
// 枚举
// ============================================================================

/** 标注工具；序列化为小写英文（pen / rect / arrow / eraser）。 */
@Serializable
enum class Tool {
    @SerialName("pen")
    PEN,

    @SerialName("rect")
    RECT,

    @SerialName("arrow")
    ARROW,

    @SerialName("eraser")
    ERASER,
}

/** draw_relay 的事件阶段。 */
@Serializable
enum class DrawEvent {
    @SerialName("start")
    START,

    @SerialName("move")
    MOVE,

    @SerialName("end")
    END,
}

/**
 * 应用错误码（协议 error.code，序列化为大写英文）。
 * 关闭码与处理方式见 protocol/PROTOCOL.md 第 5.8 节。
 */
@Serializable
enum class ErrorCode {
    INVALID_MESSAGE,
    NOT_AUTHENTICATED,
    INVALID_CODE,
    UNSUPPORTED_VERSION,
    HELLO_TIMEOUT,
    SUPERSEDED,
    MESSAGE_TOO_LARGE,
    RATE_LIMITED,
    ANNOTATION_DISABLED,
    STROKE_LIMIT_REACHED,
    STROKE_ID_CONFLICT,
    STROKE_NOT_OWNED,
    INTERNAL_ERROR,
}

// ============================================================================
// 公共数据结构
// ============================================================================

/** 归一化坐标：x、y ∈ [0,1]，相对当前帧显示矩形，原点在左上角。 */
@Serializable
data class Point(
    val x: Float,
    val y: Float,
) {
    /**
     * 返回裁剪到 [0,1] 的副本；含 NaN / Infinity 时返回 null（协议非法消息）。
     */
    fun clampedOrNull(): Point? {
        if (!x.isFinite() || !y.isFinite()) return null
        return Point(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
    }

    fun isWithinUnitSquare(): Boolean =
        x.isFinite() && y.isFinite() && x in 0f..1f && y in 0f..1f
}

/**
 * 一条标注笔画。
 *
 * [finished] 没有默认值，保证序列化时始终显式输出 true / false，便于快照与调试。
 * [color] 为每笔独立的画笔颜色 `#RRGGBB`；缺省（或等于默认 accent `#FF6B35`）时可省略编码，
 * 解码方缺省按 [AppConfig.STROKE_COLOR_DEFAULT] 处理；服务端写入前经 [AppConfig.normalizeStrokeColor] 规范化。
 */
@Serializable
data class Stroke(
    val strokeId: String,
    val clientId: String,
    val tool: Tool,
    val lineWidth: Int,
    val points: List<Point>,
    val finished: Boolean,
    val color: String = AppConfig.STROKE_COLOR_DEFAULT,
)

/** 在线客户端信息（快照中的 clients）。 */
@Serializable
data class ClientInfo(
    val clientId: String,
    val name: String,
)

/**
 * 发起端本地会话信息（用于首页展示与组合根传参）。
 *
 * 注意：包含 pairingCode，**禁止**整对象直接通过 HTTP/WS 下发；下发字段必须显式挑选。
 */
@Serializable
data class SessionInfo(
    val sessionId: String,
    val hostName: String,
    val protocolVersion: Int,
    val port: Int,
    val addresses: List<String>,
    val pairingCode: String,
    val allowAnnotation: Boolean,
    val startedAtEpochMs: Long,
) {
    /** 首选访问 URL（取第一个局域网 IPv4；无地址时退回 127.0.0.1）。 */
    val primaryUrl: String
        get() = "http://${addresses.firstOrNull() ?: "127.0.0.1"}:$port"
}

/** GET /status 响应体（不包含配对码或任何画面/标注内容）。 */
@Serializable
data class ServerStatus(
    val app: String = AppConfig.APP_NAME,
    val version: String = AppConfig.APP_VERSION,
    val protocolVersion: Int = AppConfig.PROTOCOL_VERSION,
    val running: Boolean = false,
    val sharing: Boolean = false,
    val frameAvailable: Boolean = false,
    val frameSeq: Long = 0L,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val clients: Int = 0,
    val allowAnnotation: Boolean = true,
    val port: Int = AppConfig.DEFAULT_PORT,
    val addresses: List<String> = emptyList(),
    val uptimeMs: Long = 0L,
)

// ============================================================================
// 消息模型（sealed，type 作为 classDiscriminator）
// ============================================================================

@Serializable
sealed interface ProtocolMessage

/** 浏览器 → 服务端。 */
@Serializable
sealed interface ClientMessage : ProtocolMessage

/** 服务端 → 浏览器。 */
@Serializable
sealed interface ServerMessage : ProtocolMessage

/**
 * hello：配对码认证请求。
 * 成功时不单独回复 hello_ack，而是直接返回 [StateSnapshotMessage]；失败返回 [ErrorMessage] 并关闭连接。
 */
@Serializable
@SerialName("hello")
data class HelloMessage(
    val protocolVersion: Int = AppConfig.PROTOCOL_VERSION,
    val code: String,
    val clientId: String? = null,
    val name: String? = null,
) : ClientMessage

/** 开始一条笔画；`color` 可选（`#RRGGBB`），缺省或非法值由服务端回退为默认 accent。 */
@Serializable
@SerialName("draw_start")
data class DrawStartMessage(
    val strokeId: String,
    val tool: Tool,
    val lineWidth: Int,
    val point: Point,
    val color: String? = null,
) : ClientMessage

/** 追加/更新一条进行中的笔画。 */
@Serializable
@SerialName("draw_move")
data class DrawMoveMessage(
    val strokeId: String,
    val point: Point,
) : ClientMessage

/** 结束一条笔画；point 为终点（矩形/箭头确定第二个点，自由笔画追加末点）。 */
@Serializable
@SerialName("draw_end")
data class DrawEndMessage(
    val strokeId: String,
    val point: Point,
) : ClientMessage

/** 撤销自己的一条已完成笔画；缺省 targetStrokeId 时撤销最近完成的一条。 */
@Serializable
@SerialName("undo")
data class UndoMessage(
    val targetStrokeId: String? = null,
) : ClientMessage

/** 清空全部标注（不可撤销）。 */
@Serializable
@SerialName("clear_all")
data object ClearAllMessage : ClientMessage

/**
 * 全量状态快照：认证成功回执（携带 clientId、sessionId 等会话信息）。
 * 客户端必须用其整体替换本地状态。
 */
@Serializable
@SerialName("state_snapshot")
data class StateSnapshotMessage(
    val protocolVersion: Int,
    val sessionId: String,
    val clientId: String,
    val revision: Long,
    val allowAnnotation: Boolean,
    val hostName: String,
    val clients: List<ClientInfo>,
    val strokes: List<Stroke>,
) : ServerMessage

/** 已提交笔画的增量转发；tool / lineWidth / color 仅在 event=start 时携带。 */
@Serializable
@SerialName("draw_relay")
data class DrawRelayMessage(
    val event: DrawEvent,
    val strokeId: String,
    val clientId: String,
    val point: Point,
    val revision: Long,
    val tool: Tool? = null,
    val lineWidth: Int? = null,
    val color: String? = null,
) : ServerMessage

/** 撤销结果；removedStrokeId 为空表示本次撤销未生效（仅发给请求者）。 */
@Serializable
@SerialName("undo_ack")
data class UndoAckMessage(
    val removedStrokeId: String? = null,
    val clientId: String,
    val revision: Long,
) : ServerMessage

/** 清空结果广播。by 为发起清空的客户端 ID。 */
@Serializable
@SerialName("clear_ack")
data class ClearAckMessage(
    val by: String,
    val revision: Long,
) : ServerMessage

/**
 * 发起端切换浏览器标注权限 / 隐藏或恢复批注层。
 *
 * [annotationsVisible] 为可选扩展字段（缺省 `true`，向后兼容）：
 * - `false`：发起端隐藏了批注层，浏览器隐藏 canvas 标注且不可绘制（即使 allowAnnotation 为 true）；
 * - `true`（或消息未携带）：批注层可见，按 [allowAnnotation] 决定是否允许绘制。
 * 因 [ProtocolJson] 使用 `encodeDefaults = false`，默认值 `true` 时序列化省略该字段。
 */
@Serializable
@SerialName("permission_update")
data class PermissionUpdateMessage(
    val allowAnnotation: Boolean,
    val revision: Long,
    val annotationsVisible: Boolean = true,
) : ServerMessage

/** 错误通知；revision 可为空（握手阶段尚无会话）。 */
@Serializable
@SerialName("error")
data class ErrorMessage(
    val code: ErrorCode,
    val message: String,
    val revision: Long? = null,
) : ServerMessage

// ============================================================================
// JSON 配置与辅助函数
// ============================================================================

/**
 * WebSocket 协议 JSON：
 * - classDiscriminator = "type"
 * - 忽略未知字段（向前兼容）；默认值不编码（null 的可选字段通常省略；Stroke.finished 无默认值，始终输出）
 */
val ProtocolJson: Json = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    encodeDefaults = false
    explicitNulls = true
    isLenient = false
}

/** /status 等 HTTP JSON：始终输出全部字段（包含默认值），便于外部脚本/用户查看。 */
val StatusJson: Json = Json {
    encodeDefaults = true
    explicitNulls = true
    ignoreUnknownKeys = true
    prettyPrint = false
}

/**
 * 以协议根类型 [ProtocolMessage] 为静态类型编码，确保多态序列化器始终写入 `type` 判别字段。
 * （直接用具体类型编码会省略 discriminator，客户端无法识别消息类型。）
 */
inline fun <reified T : ProtocolMessage> encodeMessage(message: T): String =
    ProtocolJson.encodeToString<ProtocolMessage>(message)

inline fun <reified T : ProtocolMessage> decodeMessage(json: String): T =
    ProtocolJson.decodeFromString<T>(json)

// ============================================================================
// 标识符校验（协议公共规则）
// ============================================================================

private fun isIdChar(ch: Char): Boolean =
    ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '_' || ch == '-'

/** strokeId：8..64 位，仅允许 [A-Za-z0-9_-]。 */
fun isValidStrokeId(value: String): Boolean =
    value.length in AppConfig.MIN_STROKE_ID_LENGTH..AppConfig.MAX_STROKE_ID_LENGTH && value.all(::isIdChar)

/** clientId：8..64 位，仅允许 [A-Za-z0-9_-]。 */
fun isValidClientId(value: String): Boolean =
    value.length in AppConfig.MIN_CLIENT_ID_LENGTH..AppConfig.MAX_CLIENT_ID_LENGTH && value.all(::isIdChar)
