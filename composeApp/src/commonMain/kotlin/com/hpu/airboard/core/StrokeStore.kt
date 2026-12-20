package com.hpu.airboard.core

import com.hpu.airboard.protocol.ErrorCode
import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.Stroke
import com.hpu.airboard.protocol.Tool
import com.hpu.airboard.protocol.isValidClientId
import com.hpu.airboard.protocol.isValidStrokeId
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// ============================================================================
// 操作结果（供后续 Ktor 会话层直接映射为广播 / error 消息）
// ============================================================================

sealed interface StartStrokeResult {
    /** 新笔画已创建，revision 已自增。 */
    data class Started(val stroke: Stroke, val revision: Long) : StartStrokeResult

    /** 相同 strokeId 且属于同一客户端：幂等忽略，不改变 revision，不广播。 */
    data class Duplicate(val stroke: Stroke, val revision: Long) : StartStrokeResult

    /** strokeId 已被其他客户端占用。 */
    data class IdConflict(val revision: Long) : StartStrokeResult

    /** 已达到 MAX_STROKES 上限；不淘汰旧笔画。 */
    data class LimitReached(val revision: Long) : StartStrokeResult

    /** 参数不合法（非法 strokId / clientId / lineWidth / 非有限坐标）。 */
    data class Rejected(val code: ErrorCode, val message: String) : StartStrokeResult
}

sealed interface AppendPointResult {
    /** 点已追加/更新，revision 已自增。 */
    data class Appended(val stroke: Stroke, val revision: Long) : AppendPointResult

    /** 笔画不存在、已完成、重复点或超过点数上限：幂等忽略，不递增 revision。 */
    data object NoOp : AppendPointResult

    /** 该笔画存在但属于其他客户端。 */
    data object NotOwned : AppendPointResult

    /** 点不合法（NaN / Infinity）。 */
    data class Rejected(val code: ErrorCode, val message: String) : AppendPointResult
}

sealed interface FinishStrokeResult {
    /** 笔画已完成，revision 已自增。 */
    data class Finished(val stroke: Stroke, val revision: Long) : FinishStrokeResult

    /** 笔画不存在或已经完成：幂等忽略。 */
    data object NoOp : FinishStrokeResult

    /** 该笔画存在但属于其他客户端。 */
    data object NotOwned : FinishStrokeResult

    /** 终点不合法（NaN / Infinity）。 */
    data class Rejected(val code: ErrorCode, val message: String) : FinishStrokeResult
}

sealed interface UndoResult {
    /** 已删除一条笔画，revision 已自增。 */
    data class Undone(val removedStrokeId: String, val revision: Long) : UndoResult

    /** 没有可撤销对象；revision 不变。 */
    data class Nothing(val revision: Long) : UndoResult
}

/** clearAll 结果；[clearedCount] 为 0 时 revision 不变。 */
data class ClearResult(
    val clearedCount: Int,
    val revision: Long,
)

/** 强制结束全部进行中笔画的结果；[finishedStrokes] 按绘制顺序排列。 */
data class FinishActiveResult(
    val finishedStrokes: List<Stroke>,
    val revision: Long,
)

/** 状态机不可变快照。 */
data class StrokeSnapshot(
    val strokes: List<Stroke>,
    val revision: Long,
)

/**
 * 纯 Kotlin 内存标注状态机（commonMain）。
 *
 * 语义严格对应 protocol/PROTOCOL.md：
 * - 所有公开方法由 [Mutex] 串行化，返回不可变副本；
 * - `revision` 仅在状态实际变化时自增；
 * - 撤销只删除请求者自己的已完成笔画，不保留墓碑；
 * - 每笔独立保存 `color`（`startStroke` 传入，非法/缺省回退 accent），后续改色不影响已有笔画；
 * - 清空移除全部笔画且不可撤销；
 * - 达到笔画上限时拒绝新笔画（不淘汰旧笔画），保持所有客户端一致。
 *
 * 后续 Ktor 会话层应直接调用本类，并负责权限开关、消息长度校验与广播。
 */
class StrokeStore(
    private val maxStrokes: Int = AppConfig.MAX_STROKES,
    private val maxPointsPerStroke: Int = AppConfig.MAX_POINTS_PER_STROKE,
) {
    init {
        require(maxStrokes > 0) { "maxStrokes 必须大于 0" }
        require(maxPointsPerStroke > 0) { "maxPointsPerStroke 必须大于 0" }
    }

    private class MutableStroke(
        val strokeId: String,
        val clientId: String,
        val tool: Tool,
        val lineWidth: Int,
        val color: String,
        val points: ArrayList<Point> = ArrayList(),
        var finished: Boolean = false,
    ) {
        fun toStroke(): Stroke = Stroke(
            strokeId = strokeId,
            clientId = clientId,
            tool = tool,
            lineWidth = lineWidth,
            points = points.toList(),
            finished = finished,
            color = color,
        )
    }

    private val mutex = Mutex()

    /** LinkedHashMap 保持插入（绘制）顺序。 */
    private val strokes = LinkedHashMap<String, MutableStroke>()
    private var revision: Long = 0L

    // ------------------------------------------------------------------------
    // 新增 / 追加 / 结束
    // ------------------------------------------------------------------------

    suspend fun startStroke(
        strokeId: String,
        clientId: String,
        tool: Tool,
        lineWidth: Int,
        point: Point,
        color: String = AppConfig.STROKE_COLOR_DEFAULT,
    ): StartStrokeResult = mutex.withLock {
        if (!isValidStrokeId(strokeId)) {
            return@withLock StartStrokeResult.Rejected(
                ErrorCode.INVALID_MESSAGE,
                "strokeId 必须为 8..64 位 [A-Za-z0-9_-]",
            )
        }
        if (!isValidClientId(clientId)) {
            return@withLock StartStrokeResult.Rejected(
                ErrorCode.INVALID_MESSAGE,
                "clientId 必须为 8..64 位 [A-Za-z0-9_-]",
            )
        }
        if (!AppConfig.isValidLineWidth(lineWidth)) {
            return@withLock StartStrokeResult.Rejected(
                ErrorCode.INVALID_MESSAGE,
                "lineWidth 仅允许 2 / 4 / 8",
            )
        }
        val safePoint = point.clampedOrNull()
            ?: return@withLock StartStrokeResult.Rejected(
                ErrorCode.INVALID_MESSAGE,
                "坐标必须为有限数值",
            )

        val existing = strokes[strokeId]
        if (existing != null) {
            return@withLock if (existing.clientId == clientId) {
                StartStrokeResult.Duplicate(existing.toStroke(), revision)
            } else {
                StartStrokeResult.IdConflict(revision)
            }
        }
        if (strokes.size >= maxStrokes) {
            return@withLock StartStrokeResult.LimitReached(revision)
        }

        val created = MutableStroke(
            strokeId = strokeId,
            clientId = clientId,
            tool = tool,
            lineWidth = lineWidth,
            color = AppConfig.normalizeStrokeColor(color),
            points = arrayListOf(safePoint),
            finished = false,
        )
        strokes[strokeId] = created
        revision += 1
        StartStrokeResult.Started(created.toStroke(), revision)
    }

    suspend fun appendPoint(
        strokeId: String,
        clientId: String,
        point: Point,
    ): AppendPointResult = mutex.withLock {
        val safePoint = point.clampedOrNull()
            ?: return@withLock AppendPointResult.Rejected(
                ErrorCode.INVALID_MESSAGE,
                "坐标必须为有限数值",
            )

        val stroke = strokes[strokeId] ?: return@withLock AppendPointResult.NoOp
        if (stroke.clientId != clientId) {
            return@withLock AppendPointResult.NotOwned
        }
        if (stroke.finished) {
            return@withLock AppendPointResult.NoOp
        }

        when (stroke.tool) {
            Tool.RECT, Tool.ARROW -> {
                if (stroke.points.size >= 2 && stroke.points[1] == safePoint) {
                    return@withLock AppendPointResult.NoOp
                }
                if (stroke.points.size >= 2) {
                    stroke.points[1] = safePoint
                } else {
                    stroke.points.add(safePoint)
                }
            }

            Tool.PEN, Tool.ERASER -> {
                if (stroke.points.lastOrNull() == safePoint) {
                    return@withLock AppendPointResult.NoOp
                }
                if (stroke.points.size >= maxPointsPerStroke) {
                    return@withLock AppendPointResult.NoOp
                }
                stroke.points.add(safePoint)
            }
        }
        revision += 1
        AppendPointResult.Appended(stroke.toStroke(), revision)
    }

    suspend fun finishStroke(
        strokeId: String,
        clientId: String,
        point: Point,
    ): FinishStrokeResult = mutex.withLock {
        val safePoint = point.clampedOrNull()
            ?: return@withLock FinishStrokeResult.Rejected(
                ErrorCode.INVALID_MESSAGE,
                "坐标必须为有限数值",
            )

        val stroke = strokes[strokeId] ?: return@withLock FinishStrokeResult.NoOp
        if (stroke.clientId != clientId) {
            return@withLock FinishStrokeResult.NotOwned
        }
        if (stroke.finished) {
            return@withLock FinishStrokeResult.NoOp
        }

        when (stroke.tool) {
            Tool.RECT, Tool.ARROW -> {
                // 形状始终保存为 [起点, 终点]。
                if (stroke.points.size >= 2) {
                    stroke.points[1] = safePoint
                } else {
                    stroke.points.add(safePoint)
                }
            }

            Tool.PEN, Tool.ERASER -> {
                if (stroke.points.lastOrNull() != safePoint && stroke.points.size < maxPointsPerStroke) {
                    stroke.points.add(safePoint)
                }
            }
        }
        stroke.finished = true
        revision += 1
        FinishStrokeResult.Finished(stroke.toStroke(), revision)
    }

    // ------------------------------------------------------------------------
    // 撤销 / 清空 / 强制结束
    // ------------------------------------------------------------------------

    /**
     * 撤销请求者自己的已完成笔画。
     * - [targetStrokeId] 为 null：选择当前绘制顺序中该客户端最后一条已完成笔画；
     * - 指定目标时，仅当目标存在、属于请求者且已完成才生效；
     * - 未生效时返回 [UndoResult.Nothing]，revision 不变。
     */
    suspend fun undo(
        clientId: String,
        targetStrokeId: String? = null,
    ): UndoResult = mutex.withLock {
        val target = (if (targetStrokeId != null) {
            strokes[targetStrokeId]?.takeIf { it.clientId == clientId && it.finished }
        } else {
            strokes.values.toList().asReversed().firstOrNull { it.clientId == clientId && it.finished }
        }) ?: return@withLock UndoResult.Nothing(revision)

        strokes.remove(target.strokeId)
        revision += 1
        UndoResult.Undone(target.strokeId, revision)
    }

    /**
     * 清空全部笔画（包含进行中笔画）。
     * 仅当清空前存在至少一条笔画时 revision 自增；清空不进入撤销历史。
     */
    suspend fun clearAll(): ClearResult = mutex.withLock {
        val count = strokes.size
        if (count > 0) {
            strokes.clear()
            revision += 1
        }
        ClearResult(clearedCount = count, revision = revision)
    }

    /**
     * 强制结束全部进行中的笔画（用于 permission_update(false) 之前）。
     * 每条被结束的笔画按绘制顺序返回，且各自使 revision 自增 1。
     */
    suspend fun finishActiveStrokes(): FinishActiveResult = mutex.withLock {
        val finished = ArrayList<Stroke>()
        for (stroke in strokes.values) {
            if (stroke.finished) continue
            if ((stroke.tool == Tool.RECT || stroke.tool == Tool.ARROW) && stroke.points.size == 1) {
                // 尚未移动过的形状补一个与起点重合的终点，保持“形状恰有两个点”的约定。
                stroke.points.add(stroke.points[0])
            }
            stroke.finished = true
            revision += 1
            finished.add(stroke.toStroke())
        }
        FinishActiveResult(finishedStrokes = finished, revision = revision)
    }

    // ------------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------------

    /** 当前全部有效笔画的不可变副本（按绘制顺序，含进行中与 eraser 笔画）。 */
    suspend fun snapshot(): StrokeSnapshot = mutex.withLock {
        StrokeSnapshot(
            strokes = strokes.values.map { it.toStroke() },
            revision = revision,
        )
    }

    suspend fun strokeCount(): Int = mutex.withLock { strokes.size }

    suspend fun activeStrokeCount(): Int = mutex.withLock { strokes.values.count { !it.finished } }

    suspend fun currentRevision(): Long = mutex.withLock { revision }

    /** 请求者最近一条已完成笔画（用于 UI 判断撤销按钮是否可用等）。 */
    suspend fun lastCompletedStroke(clientId: String): Stroke? = mutex.withLock {
        strokes.values.toList().asReversed()
            .firstOrNull { it.clientId == clientId && it.finished }
            ?.toStroke()
    }
}
