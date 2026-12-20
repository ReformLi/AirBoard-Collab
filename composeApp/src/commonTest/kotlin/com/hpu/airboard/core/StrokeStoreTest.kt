package com.hpu.airboard.core

import com.hpu.airboard.protocol.ErrorCode
import com.hpu.airboard.protocol.Point
import com.hpu.airboard.protocol.Stroke
import com.hpu.airboard.protocol.Tool
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StrokeStoreTest {
    private val alice = "c-alice-01"
    private val bob = "c-bob-0002"

    private suspend fun StrokeStore.startAndFinish(
        strokeId: String,
        clientId: String,
        tool: Tool = Tool.PEN,
        lineWidth: Int = 4,
        start: Point = Point(0.1f, 0.1f),
        end: Point = Point(0.2f, 0.2f),
    ): Stroke {
        val started = assertIs<StartStrokeResult.Started>(
            startStroke(strokeId, clientId, tool, lineWidth, start),
        )
        assertFalse(started.stroke.finished)
        val finished = assertIs<FinishStrokeResult.Finished>(
            finishStroke(strokeId, clientId, end),
        )
        assertTrue(finished.stroke.finished)
        return finished.stroke
    }

    @Test
    fun penLifecycleAppendsMovesAndFinishes() = runTest {
        val store = StrokeStore()

        val started = assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0001", alice, Tool.PEN, 4, Point(0.1f, 0.2f)),
        )
        assertEquals(1L, started.revision)
        assertEquals(listOf(Point(0.1f, 0.2f)), started.stroke.points)
        assertFalse(started.stroke.finished)

        val move1 = assertIs<AppendPointResult.Appended>(
            store.appendPoint("stroke-0001", alice, Point(0.2f, 0.3f)),
        )
        assertEquals(2L, move1.revision)
        assertEquals(2, move1.stroke.points.size)

        // 连续相同点不产生状态变化
        assertEquals(AppendPointResult.NoOp, store.appendPoint("stroke-0001", alice, Point(0.2f, 0.3f)))
        assertEquals(2L, store.currentRevision())

        val move2 = assertIs<AppendPointResult.Appended>(
            store.appendPoint("stroke-0001", alice, Point(0.3f, 0.4f)),
        )
        assertEquals(3L, move2.revision)

        // draw_end 的终点与当前末点相同时不重复追加，但仍完成笔画并递增 revision
        val finished = assertIs<FinishStrokeResult.Finished>(
            store.finishStroke("stroke-0001", alice, Point(0.3f, 0.4f)),
        )
        assertEquals(4L, finished.revision)
        assertTrue(finished.stroke.finished)
        assertEquals(
            listOf(Point(0.1f, 0.2f), Point(0.2f, 0.3f), Point(0.3f, 0.4f)),
            finished.stroke.points,
        )

        // 已完成后的 move / end 幂等忽略
        assertEquals(AppendPointResult.NoOp, store.appendPoint("stroke-0001", alice, Point(0.9f, 0.9f)))
        assertEquals(FinishStrokeResult.NoOp, store.finishStroke("stroke-0001", alice, Point(0.9f, 0.9f)))
        assertEquals(4L, store.currentRevision())

        val snapshot = store.snapshot()
        assertEquals(4L, snapshot.revision)
        assertEquals(1, snapshot.strokes.size)
        assertEquals(Tool.PEN, snapshot.strokes[0].tool)
        assertEquals(4, snapshot.strokes[0].lineWidth)
        assertEquals(
            listOf(Point(0.1f, 0.2f), Point(0.2f, 0.3f), Point(0.3f, 0.4f)),
            snapshot.strokes[0].points,
        )
    }

    @Test
    fun strokeColorIsStoredPerStrokeAndInvalidFallsBackToAccent() = runTest {
        val store = StrokeStore()

        val colored = assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0101", alice, Tool.PEN, 4, Point(0.1f, 0.1f), color = "#007aff"),
        )
        assertEquals("#007AFF", colored.stroke.color)

        val namedInvalid = assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0102", alice, Tool.RECT, 4, Point(0.2f, 0.2f), color = "red"),
        )
        assertEquals(AppConfig.STROKE_COLOR_DEFAULT, namedInvalid.stroke.color)

        val shortHex = assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0103", bob, Tool.ARROW, 8, Point(0.3f, 0.3f), color = "#12345"),
        )
        assertEquals(AppConfig.STROKE_COLOR_DEFAULT, shortHex.stroke.color)

        // 显式传入默认 accent 与缺省参数等价；追加/结束不改变已有颜色
        val defaultColor = assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0104", alice, Tool.PEN, 2, Point(0.4f, 0.4f)),
        )
        assertEquals(AppConfig.STROKE_COLOR_DEFAULT, defaultColor.stroke.color)

        val finished = assertIs<FinishStrokeResult.Finished>(
            store.finishStroke("stroke-0101", alice, Point(0.5f, 0.5f)),
        )
        assertEquals("#007AFF", finished.stroke.color)

        val snapshot = store.snapshot()
        assertEquals(
            listOf("#007AFF", AppConfig.STROKE_COLOR_DEFAULT, AppConfig.STROKE_COLOR_DEFAULT, AppConfig.STROKE_COLOR_DEFAULT),
            snapshot.strokes.map { it.color },
        )

        // 预设 6 色均为合法 #RRGGBB；非法/缺失规范化回退 accent
        assertEquals(6, AppConfig.STROKE_COLOR_PRESETS.size)
        assertTrue(AppConfig.STROKE_COLOR_PRESETS.all { AppConfig.isValidStrokeColor(it) })
        assertEquals(
            listOf("#FF3B30", "#FFCC00", "#34C759", "#007AFF", "#000000", "#FFFFFF"),
            AppConfig.STROKE_COLOR_PRESETS,
            "UI 色板为高饱和 6 色（红/黄/绿/蓝/黑/白）",
        )
        assertEquals("#FF3B30", AppConfig.STROKE_COLOR_UI_DEFAULT)
        assertEquals(AppConfig.STROKE_COLOR_UI_DEFAULT, AppConfig.STROKE_COLOR_PRESETS.first())
        // 协议默认仍为 accent（旧客户端/非法值兜底），独立于 UI 默认红
        assertEquals("#FF6B35", AppConfig.STROKE_COLOR_DEFAULT)
        assertEquals("#FF6B35", AppConfig.normalizeStrokeColor(null))
        assertEquals("#FF6B35", AppConfig.normalizeStrokeColor("#12"))
        assertEquals("#FF6B35", AppConfig.normalizeStrokeColor("#GGGGGG"))
        assertEquals("#34C759", AppConfig.normalizeStrokeColor("#34c759"))
        assertEquals("#007AFF", AppConfig.normalizeStrokeColor("#007aff"))
        assertEquals("#FF3B30", AppConfig.normalizeStrokeColor("#FF3B30"))
        assertEquals("#000000", AppConfig.normalizeStrokeColor("#000000"))
        assertFalse(AppConfig.isValidStrokeColor("FF6B35"))
    }

    @Test
    fun shapeToolsKeepExactlyTwoPoints() = runTest {
        val store = StrokeStore()

        assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0010", alice, Tool.RECT, 2, Point(0.2f, 0.2f)),
        )
        assertIs<AppendPointResult.Appended>(
            store.appendPoint("stroke-0010", alice, Point(0.4f, 0.5f)),
        )
        val moved = assertIs<AppendPointResult.Appended>(
            store.appendPoint("stroke-0010", alice, Point(0.5f, 0.6f)),
        )
        assertEquals(listOf(Point(0.2f, 0.2f), Point(0.5f, 0.6f)), moved.stroke.points)

        val finished = assertIs<FinishStrokeResult.Finished>(
            store.finishStroke("stroke-0010", alice, Point(0.8f, 0.9f)),
        )
        assertEquals(listOf(Point(0.2f, 0.2f), Point(0.8f, 0.9f)), finished.stroke.points)
        assertTrue(finished.stroke.finished)

        // 箭头未移动直接结束：仍补齐为两个点，且退化为起点=终点
        assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0011", bob, Tool.ARROW, 8, Point(0.3f, 0.3f)),
        )
        val arrow = assertIs<FinishStrokeResult.Finished>(
            store.finishStroke("stroke-0011", bob, Point(0.7f, 0.7f)),
        )
        assertEquals(listOf(Point(0.3f, 0.3f), Point(0.7f, 0.7f)), arrow.stroke.points)
    }

    @Test
    fun invalidInputsAreRejectedWithoutChangingState() = runTest {
        val store = StrokeStore()

        val badWidth = assertIs<StartStrokeResult.Rejected>(
            store.startStroke("stroke-0001", alice, Tool.PEN, 3, Point(0.1f, 0.1f)),
        )
        assertEquals(ErrorCode.INVALID_MESSAGE, badWidth.code)

        val badId = assertIs<StartStrokeResult.Rejected>(
            store.startStroke("bad id", alice, Tool.PEN, 4, Point(0.1f, 0.1f)),
        )
        assertEquals(ErrorCode.INVALID_MESSAGE, badId.code)

        val badClient = assertIs<StartStrokeResult.Rejected>(
            store.startStroke("stroke-0001", "short", Tool.PEN, 4, Point(0.1f, 0.1f)),
        )
        assertEquals(ErrorCode.INVALID_MESSAGE, badClient.code)

        val nanStart = assertIs<StartStrokeResult.Rejected>(
            store.startStroke("stroke-0001", alice, Tool.PEN, 4, Point(Float.NaN, 0.1f)),
        )
        assertEquals(ErrorCode.INVALID_MESSAGE, nanStart.code)

        assertEquals(0, store.strokeCount())
        assertEquals(0L, store.currentRevision())

        assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0001", alice, Tool.PEN, 4, Point(0.1f, 0.1f)),
        )
        val rejectedPoint = assertIs<AppendPointResult.Rejected>(
            store.appendPoint("stroke-0001", alice, Point(Float.POSITIVE_INFINITY, 0.2f)),
        )
        assertEquals(ErrorCode.INVALID_MESSAGE, rejectedPoint.code)
        assertEquals(1L, store.currentRevision())

        // 越界但有限的坐标被裁剪
        val clamped = assertIs<FinishStrokeResult.Finished>(
            store.finishStroke("stroke-0001", alice, Point(1.5f, -0.5f)),
        )
        assertEquals(Point(1f, 0f), clamped.stroke.points.last())
        assertEquals(Point(0.1f, 0.1f), clamped.stroke.points.first())
    }

    @Test
    fun duplicateStrokeIdIsIdempotentForOwnerAndConflictForOthers() = runTest {
        val store = StrokeStore()
        val first = assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0001", alice, Tool.PEN, 4, Point(0.1f, 0.1f)),
        )
        val duplicate = assertIs<StartStrokeResult.Duplicate>(
            store.startStroke("stroke-0001", alice, Tool.PEN, 8, Point(0.9f, 0.9f)),
        )
        assertEquals(1L, duplicate.revision)
        assertEquals(first.stroke, duplicate.stroke) // 原有笔画不被覆盖

        val conflict = assertIs<StartStrokeResult.IdConflict>(
            store.startStroke("stroke-0001", bob, Tool.PEN, 4, Point(0.5f, 0.5f)),
        )
        assertEquals(1L, conflict.revision)
        assertEquals(1, store.strokeCount())
        assertEquals(1L, store.currentRevision())
    }

    @Test
    fun ownershipIsEnforcedOnMovesAndFinish() = runTest {
        val store = StrokeStore()
        assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0001", alice, Tool.PEN, 4, Point(0.1f, 0.1f)),
        )
        assertEquals(AppendPointResult.NotOwned, store.appendPoint("stroke-0001", bob, Point(0.2f, 0.2f)))
        assertEquals(FinishStrokeResult.NotOwned, store.finishStroke("stroke-0001", bob, Point(0.2f, 0.2f)))
        assertEquals(1L, store.currentRevision())

        // 未知笔画：幂等忽略，不报错
        assertEquals(AppendPointResult.NoOp, store.appendPoint("stroke-missing", alice, Point(0.2f, 0.2f)))
        assertEquals(FinishStrokeResult.NoOp, store.finishStroke("stroke-missing", alice, Point(0.2f, 0.2f)))
    }

    @Test
    fun eraserIsStoredAsVectorStrokeAndUndoRestoresContent() = runTest {
        val store = StrokeStore()
        store.startAndFinish("stroke-pen-1", alice, Tool.PEN)
        store.startAndFinish(
            strokeId = "stroke-eras-1",
            clientId = alice,
            tool = Tool.ERASER,
            lineWidth = 8,
            start = Point(0.15f, 0.15f),
            end = Point(0.25f, 0.25f),
        )
        val snapshot = store.snapshot()
        assertEquals(listOf("stroke-pen-1", "stroke-eras-1"), snapshot.strokes.map { it.strokeId })
        assertEquals(Tool.ERASER, snapshot.strokes[1].tool)
        assertEquals(8, snapshot.strokes[1].lineWidth)

        val undo = assertIs<UndoResult.Undone>(store.undo(alice))
        assertEquals("stroke-eras-1", undo.removedStrokeId)
        assertEquals(listOf("stroke-pen-1"), store.snapshot().strokes.map { it.strokeId })
    }

    @Test
    fun undoOnlyRemovesOwnCompletedStrokesAndSkipsActive() = runTest {
        val store = StrokeStore()
        store.startAndFinish("stroke-a-0001", alice)
        val revisionAfterA1 = store.currentRevision()
        store.startAndFinish("stroke-b-0001", bob)
        assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-a-0002", alice, Tool.RECT, 4, Point(0.3f, 0.3f)),
        )
        val revisionBeforeUndo = store.currentRevision()

        // alice 的进行中笔画不算“最近完成”，撤销命中的是 stroke-a-0001
        val undoAlice = assertIs<UndoResult.Undone>(store.undo(alice))
        assertEquals("stroke-a-0001", undoAlice.removedStrokeId)
        assertEquals(revisionBeforeUndo + 1, undoAlice.revision)
        assertEquals(2L, revisionAfterA1)

        // 再撤销 alice：只剩进行中笔画，返回 Nothing 且 revision 不变
        assertEquals(UndoResult.Nothing(undoAlice.revision), store.undo(alice))

        // alice 指定撤销别人的笔画 → 无操作
        assertEquals(UndoResult.Nothing(undoAlice.revision), store.undo(alice, targetStrokeId = "stroke-b-0001"))

        // bob 撤销自己的最近完成笔画
        val undoBob = assertIs<UndoResult.Undone>(store.undo(bob))
        assertEquals("stroke-b-0001", undoBob.removedStrokeId)

        // 只剩 alice 的进行中笔画
        val remaining = store.snapshot().strokes
        assertEquals(listOf("stroke-a-0002"), remaining.map { it.strokeId })
        assertFalse(remaining[0].finished)
    }

    @Test
    fun undoWithExplicitTargetWorksOnlyForEligibleStrokes() = runTest {
        val store = StrokeStore()
        store.startAndFinish("stroke-a-0001", alice)
        store.startAndFinish("stroke-a-0002", alice)

        // 显式指定较早但属于自己的已完成笔画
        val undoOlder = assertIs<UndoResult.Undone>(store.undo(alice, targetStrokeId = "stroke-a-0001"))
        assertEquals("stroke-a-0001", undoOlder.removedStrokeId)
        assertEquals(listOf("stroke-a-0002"), store.snapshot().strokes.map { it.strokeId })

        // 已不存在 → 无操作
        assertEquals(UndoResult.Nothing(undoOlder.revision), store.undo(alice, targetStrokeId = "stroke-a-0001"))
        // 非法 ID 格式 → 无操作
        assertEquals(UndoResult.Nothing(undoOlder.revision), store.undo(alice, targetStrokeId = "??"))
    }

    @Test
    fun clearAllRemovesEverythingIncludingActiveAndIsNotUndoable() = runTest {
        val store = StrokeStore()
        assertEquals(ClearResult(clearedCount = 0, revision = 0L), store.clearAll())
        assertEquals(0, store.strokeCount())

        store.startAndFinish("stroke-a-0001", alice)
        assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-b-active", bob, Tool.PEN, 4, Point(0.5f, 0.5f)),
        )
        val beforeClear = store.currentRevision()

        val cleared = store.clearAll()
        assertEquals(2, cleared.clearedCount)
        assertEquals(beforeClear + 1, cleared.revision)
        assertEquals(0, store.strokeCount())
        assertEquals(0, store.activeStrokeCount())
        assertEquals(emptyList(), store.snapshot().strokes)

        // 幂等：空画布再次清空不递增 revision
        assertEquals(ClearResult(clearedCount = 0, revision = cleared.revision), store.clearAll())

        // 清空后不可撤销
        assertEquals(UndoResult.Nothing(cleared.revision), store.undo(alice))

        // 清空后在途 move/end 静默忽略
        assertEquals(AppendPointResult.NoOp, store.appendPoint("stroke-b-active", bob, Point(0.6f, 0.6f)))
        assertEquals(FinishStrokeResult.NoOp, store.finishStroke("stroke-b-active", bob, Point(0.6f, 0.6f)))
        assertEquals(cleared.revision, store.currentRevision())
    }

    @Test
    fun finishActiveStrokesFinalizesAllInOrderForPermissionDisable() = runTest {
        val store = StrokeStore()
        assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-a-active", alice, Tool.PEN, 4, Point(0.1f, 0.1f)),
        )
        store.appendPoint("stroke-a-active", alice, Point(0.2f, 0.2f))
        assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-b-active", bob, Tool.RECT, 8, Point(0.5f, 0.5f)),
        )
        store.startAndFinish("stroke-a-done", alice)
        val before = store.currentRevision()

        val result = store.finishActiveStrokes()
        assertEquals(listOf("stroke-a-active", "stroke-b-active"), result.finishedStrokes.map { it.strokeId })
        assertTrue(result.finishedStrokes.all { it.finished })
        assertEquals(2, result.finishedStrokes[1].points.size) // 未移动过的矩形补齐第二点
        assertEquals(before + 2, result.revision)
        assertEquals(0, store.activeStrokeCount())
        assertEquals(3, store.strokeCount())

        // 没有进行中笔画时不再变化
        val again = store.finishActiveStrokes()
        assertTrue(again.finishedStrokes.isEmpty())
        assertEquals(result.revision, again.revision)
        assertTrue(store.snapshot().strokes.all { it.finished })
    }

    @Test
    fun strokeLimitRejectsNewStrokesWithoutEvictingOldOnes() = runTest {
        val store = StrokeStore(maxStrokes = 2, maxPointsPerStroke = 16)
        store.startAndFinish("stroke-0001", alice)
        store.startAndFinish("stroke-0002", bob)

        val limit = assertIs<StartStrokeResult.LimitReached>(
            store.startStroke("stroke-0003", alice, Tool.PEN, 4, Point(0.1f, 0.1f)),
        )
        assertEquals(4L, limit.revision)
        assertEquals(listOf("stroke-0001", "stroke-0002"), store.snapshot().strokes.map { it.strokeId })

        // 重复 ID 仍先按幂等处理，不会被上限拦截
        assertIs<StartStrokeResult.Duplicate>(
            store.startStroke("stroke-0001", alice, Tool.PEN, 4, Point(0.1f, 0.1f)),
        )

        // 撤销释放额度后可新增
        val undone = assertIs<UndoResult.Undone>(store.undo(bob))
        assertEquals("stroke-0002", undone.removedStrokeId)
        assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0003", alice, Tool.PEN, 4, Point(0.1f, 0.1f)),
        )
        assertEquals(2, store.strokeCount())
    }

    @Test
    fun pointLimitDropsExtraPointsButStillFinishesStroke() = runTest {
        val store = StrokeStore(maxStrokes = 10, maxPointsPerStroke = 3)
        assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0001", alice, Tool.PEN, 4, Point(0f, 0f)),
        )
        assertIs<AppendPointResult.Appended>(store.appendPoint("stroke-0001", alice, Point(0.1f, 0.1f)))
        val third = assertIs<AppendPointResult.Appended>(store.appendPoint("stroke-0001", alice, Point(0.2f, 0.2f)))
        assertEquals(3, third.stroke.points.size)

        val rev = store.currentRevision()
        assertEquals(AppendPointResult.NoOp, store.appendPoint("stroke-0001", alice, Point(0.3f, 0.3f)))
        assertEquals(rev, store.currentRevision())

        val finished = assertIs<FinishStrokeResult.Finished>(
            store.finishStroke("stroke-0001", alice, Point(0.4f, 0.4f)),
        )
        assertEquals(3, finished.stroke.points.size) // 终点超过上限也被丢弃
        assertEquals(Point(0.2f, 0.2f), finished.stroke.points.last())
        assertTrue(finished.stroke.finished)
        assertEquals(rev + 1, finished.revision)
    }

    @Test
    fun snapshotIsAnImmutableCopy() = runTest {
        val store = StrokeStore()
        assertIs<StartStrokeResult.Started>(
            store.startStroke("stroke-0001", alice, Tool.PEN, 4, Point(0.1f, 0.1f)),
        )
        val before = store.snapshot()
        store.appendPoint("stroke-0001", alice, Point(0.2f, 0.2f))
        val after = store.snapshot()

        assertEquals(1, before.strokes[0].points.size)
        assertEquals(2, after.strokes[0].points.size)
        assertEquals(1L, before.revision)
        assertEquals(2L, after.revision)
        assertNull(store.lastCompletedStroke(alice))
        store.finishStroke("stroke-0001", alice, Point(0.3f, 0.3f))
        assertEquals("stroke-0001", store.lastCompletedStroke(alice)?.strokeId)
        assertNull(store.lastCompletedStroke(bob))
    }

    @Test
    fun concurrentStartsAreSerialized() = runTest {
        val store = StrokeStore()
        coroutineScope {
            val results = (1..32).map { index ->
                async {
                    store.startStroke(
                        strokeId = "stroke-${index.toString().padStart(4, '0')}",
                        clientId = "c-worker-${index.toString().padStart(2, '0')}",
                        tool = Tool.PEN,
                        lineWidth = 4,
                        point = Point(0.5f, 0.5f),
                    )
                }
            }.awaitAll()
        }
        val snapshot = store.snapshot()
        assertEquals(32, snapshot.strokes.size)
        assertEquals(32L, snapshot.revision)
        assertEquals(32, snapshot.strokes.map { it.strokeId }.distinct().size)
    }
}
