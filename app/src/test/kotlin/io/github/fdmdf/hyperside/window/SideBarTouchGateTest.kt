package io.github.fdmdf.hyperside.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 触摸门禁的边界。
 *
 * 要守住两件事：**孤立的 UP/CANCEL 一律不信**，**真实点击绝不能被吞**。
 * 后者是 3.5.19 踩过的坑：当时用"变可点后 400ms 内一律忽略"，连真实点击
 * 一起吃掉，用户看到的是"点一下没关，得再点一下"。
 */
class SideBarTouchGateTest {
    @Test
    fun orphanUpIsDropped() {
        // 窗口刚变可点、还没收到 DOWN，先来一个 UP：这是滞留事件。
        val gate = SideBarTouchGate()
        gate.arm(1_000L)
        assertEquals(SideBarTouchDrop.ORPHAN, gate.onUpOrCancel(1_010L))
        // CANCEL 同理。
        assertEquals(SideBarTouchDrop.ORPHAN, gate.onUpOrCancel(1_020L))
    }

    @Test
    fun touchStartedBeforeArmingIsStale() {
        // 手指在窗口还不可触摸时就按下了，抬指时才被转交过来：不能当成"点了面板外"。
        val gate = SideBarTouchGate()
        gate.arm(1_000L)
        assertTrue(gate.onDown(insidePanel = false))
        assertEquals(SideBarTouchDrop.STALE, gate.onUpOrCancel(980L))
    }

    @Test
    fun realOutsideTapRightAfterArmingIsHonoured() {
        // 关键回归用例：面板刚展开就点外部，必须第一次就关。
        val gate = SideBarTouchGate()
        gate.arm(1_000L)
        assertTrue(gate.onDown(insidePanel = false))
        assertNull(gate.onUpOrCancel(1_040L))
    }

    @Test
    fun tapInsideThePanelIsHonoured() {
        val gate = SideBarTouchGate()
        gate.arm(1_000L)
        assertFalse(gate.onDown(insidePanel = true))
        assertNull(gate.onUpOrCancel(1_020L))
    }

    @Test
    fun sessionsDoNotLeakIntoTheNextOne() {
        val gate = SideBarTouchGate()
        gate.arm(1_000L)
        gate.onDown(insidePanel = true)
        assertNull(gate.onUpOrCancel(1_100L))
        // 上一轮已经收尾，下一轮没按下就抬指：仍然是孤立事件。
        assertEquals(SideBarTouchDrop.ORPHAN, gate.onUpOrCancel(1_200L))
    }

    @Test
    fun armingResetsLeftoverSession() {
        // 上一轮按下后没收尾（被系统掐断），重新变可点时不能把旧状态带过来。
        val gate = SideBarTouchGate()
        gate.arm(1_000L)
        gate.onDown(insidePanel = false)
        gate.arm(2_000L)
        assertFalse(gate.isOutsideDown())
        assertEquals(SideBarTouchDrop.ORPHAN, gate.onUpOrCancel(2_010L))
    }
}
