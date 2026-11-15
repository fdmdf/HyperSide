package io.github.fdmdf.hyperside.gesture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 抢流判定：什么时候允许系统手势监视器把整条事件流抢过来。
 *
 * 抢错一次的代价是"应用里点了没反应"——比漏抢一次（侧边栏没出来，用户再拉一次）
 * 严重得多，所以两条否决条件都要钉死。
 */
class CornerPilferPolicyTest {
    /** 常见的 3x 屏：scaledTouchSlop 约 24px（8dp）。 */
    private val slop = 24f

    @Test
    fun handTremorInsideTheCornerDoesNotPilfer() {
        // 3.5.16 的阈值是 6px（≈2dp）：按下后手指抖 8px 就满足，点击被吞。
        // 现在用 touchSlop，同样 8px 的抖动不再抢流。
        assertFalse(CornerPilferPolicy.shouldPilfer(moved = 8f, minMove = slop, inward = 8f, upward = 0f))
        assertFalse(CornerPilferPolicy.shouldPilfer(moved = 23.9f, minMove = slop, inward = 23.9f, upward = 0f))
    }

    @Test
    fun inwardDragPastSlopPilfers() {
        assertTrue(CornerPilferPolicy.shouldPilfer(moved = 24f, minMove = slop, inward = 24f, upward = 0f))
        assertTrue(CornerPilferPolicy.shouldPilfer(moved = 120f, minMove = slop, inward = 120f, upward = 6f))
    }

    @Test
    fun straightUpwardSwipeIsLeftToTheSystem() {
        // 纯垂直上滑 = 回桌面 / 进多任务，模块不能抢。
        assertFalse(CornerPilferPolicy.shouldPilfer(moved = 200f, minMove = slop, inward = 0f, upward = 200f))
        // 斜着往上、但内向位移足够大：仍然算侧边栏手势。
        assertTrue(CornerPilferPolicy.shouldPilfer(moved = 200f, minMove = slop, inward = 100f, upward = 200f))
        // 正好 3 倍：不否决（边界取"超过才否决"）。
        assertTrue(CornerPilferPolicy.shouldPilfer(moved = 200f, minMove = slop, inward = 100f, upward = 300f))
        assertFalse(CornerPilferPolicy.shouldPilfer(moved = 320f, minMove = slop, inward = 100f, upward = 301f))
    }

    @Test
    fun downwardDragIsNeverVetoedAsUpward() {
        // upward 为负表示往下拉，比较恒不成立。
        assertTrue(CornerPilferPolicy.shouldPilfer(moved = 60f, minMove = slop, inward = 50f, upward = -30f))
    }

    @Test
    fun nonFiniteDistanceNeverPilfers() {
        assertFalse(CornerPilferPolicy.shouldPilfer(Float.NaN, slop, 10f, 10f))
        assertFalse(CornerPilferPolicy.shouldPilfer(Float.POSITIVE_INFINITY, slop, 10f, 10f))
    }

    @Test
    fun zeroSlopStillRequiresSomeMovement() {
        // 阈值配成 0 时不能"按下即抢"：moved 至少得大于 0。
        assertFalse(CornerPilferPolicy.shouldPilfer(moved = 0f, minMove = 0f, inward = 0f, upward = 0f))
        assertTrue(CornerPilferPolicy.shouldPilfer(moved = 1f, minMove = 0f, inward = 1f, upward = 0f))
    }
}
