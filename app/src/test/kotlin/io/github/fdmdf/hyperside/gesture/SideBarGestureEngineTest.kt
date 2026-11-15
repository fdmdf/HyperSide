package io.github.fdmdf.hyperside.gesture

import io.github.fdmdf.hyperside.gesture.CornerSide
import io.github.fdmdf.hyperside.gesture.GestureAction
import io.github.fdmdf.hyperside.gesture.SideBarGestureConfig
import io.github.fdmdf.hyperside.gesture.SideBarGestureEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 侧边条手势状态机的回归用例。
 *
 * 重点钉住一条：**手指数变化不能作废整段手势**。
 *
 * 原生 `com.miui.dock.sidebar.h#onTouch` 全程只读 `getRawX()/getRawY()`，
 * 既不读 pointerId 也不看指针个数，所以第二根手指（快甩时拇指根部、另一只手的
 * 手指）碰到屏幕时，它的判定完全不受影响。我们早先按 pointerId 校验，
 * 一换主指就 `cancel()`，上层收到 `GestureAction.Cancel` 立刻收起面板，
 * 表现就是"快甩偶尔缩回"。这一条就是那个 bug 的守门测试。
 */
class SideBarGestureEngineTest {
    private val config =
        SideBarGestureConfig(
            side = CornerSide.Left,
            originX = 0f,
            originY = 800f,
            displayWidth = 1080f,
            displayHeight = 2400f,
            itemCount = 20,
            density = 3f,
            inwardThreshold = 60f,
        )

    private fun engine() = SideBarGestureEngine().apply { down(0, 0f, 800f, config) }

    @Test
    fun activatesOnlyAfterInwardThreshold() {
        val e = engine()
        assertTrue(e.move(0, 40f, 800f) is GestureAction.PassThrough)
        assertFalse(e.isClaimed)
        val activated = e.move(0, 70f, 800f)
        assertTrue(activated is GestureAction.Activate)
        assertTrue(e.isClaimed)
    }

    @Test
    fun secondFingerDoesNotCancelTheGesture() {
        val e = engine()
        assertTrue(e.move(0, 70f, 800f) is GestureAction.Activate)
        // 第二根手指按下后，索引 0 换成了它：pointerId 从 0 变成 1。
        val action = e.move(1, 300f, 780f)
        assertTrue("换主指之后必须继续跟手，不能 Cancel：$action", action is GestureAction.Update)
        assertTrue(e.isClaimed)
    }

    @Test
    fun liftingSecondaryPointerStillFinishesTheGesture() {
        val e = engine()
        assertTrue(e.move(0, 70f, 800f) is GestureAction.Activate)
        e.setSelection(3)
        val commit = e.up(1)
        assertTrue(commit is GestureAction.Commit)
        assertEquals(3, (commit as GestureAction.Commit).selectedIndex)
    }

    @Test
    fun upBeforeActivationPassesThrough() {
        val e = engine()
        e.move(0, 10f, 800f)
        assertTrue(e.up(0) is GestureAction.PassThrough)
        assertFalse(e.isClaimed)
    }

    @Test
    fun rightSideUsesOutwardDeltaAsInward() {
        val e =
            SideBarGestureEngine().apply {
                down(0, 1080f, 800f, config.copy(side = CornerSide.Right, originX = 1080f))
            }
        assertTrue(e.move(0, 1050f, 800f) is GestureAction.PassThrough)
        assertTrue(e.move(0, 1000f, 800f) is GestureAction.Activate)
    }
}
