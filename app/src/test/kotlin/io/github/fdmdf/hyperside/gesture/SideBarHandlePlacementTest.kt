package io.github.fdmdf.hyperside.gesture

import io.github.fdmdf.hyperside.config.ModulePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 把手横向落位：左右两侧都必须留在屏幕内。
 *
 * 这里钉的是一条真机踩过的坑：右侧把手曾经按 `Gravity.END` + `x = -offset` 摆放。
 * `Gravity.apply` 对 RIGHT 引力是 `right = container.right - xAdj`，负 x 是往屏幕**外**推，
 * 于是贴边距离一调大，右侧那条 22dp 的窗口就整个跑到屏幕右边去了：用户看到的是
 * "右边侧边条没有显示"，左侧因为 x 恰好为正、往内推，反而一切正常。
 *
 * 现在两侧都用绝对坐标（离屏幕左边缘的像素）算，并用纯函数把边界固定下来。
 */
class SideBarHandlePlacementTest {
    private val density = 2.75f
    private val screenWidth = 1080
    private val handleWidth =
        SideBarGeometry.handleWidthPx(density).toInt() // 22dp * 2.75 = 60px

    @Test
    fun handleWidthMatchesTouchWidthSetting() {
        assertEquals(
            ModulePreferences.SIDEBAR_HANDLE_TOUCH_WIDTH_DP * density,
            SideBarGeometry.handleWidthPx(density),
            0.001f,
        )
    }

    @Test
    fun zeroOffsetHugsBothEdges() {
        assertEquals(0, SideBarGeometry.handleLeftPx(screenWidth, handleWidth, 0, atLeft = true))
        assertEquals(
            screenWidth - handleWidth,
            SideBarGeometry.handleLeftPx(screenWidth, handleWidth, 0, atLeft = false),
        )
    }

    @Test
    fun edgeOffsetMovesBothSidesInward() {
        val offset = (ModulePreferences.MAX_SIDEBAR_EDGE_OFFSET_DP * density).toInt()
        val left = SideBarGeometry.handleLeftPx(screenWidth, handleWidth, offset, atLeft = true)
        val right = SideBarGeometry.handleLeftPx(screenWidth, handleWidth, offset, atLeft = false)
        assertEquals(offset, left)
        // 关键断言：右侧是往左挪，而不是往右挪出屏幕。
        assertEquals(screenWidth - handleWidth - offset, right)
        assertTrue("右侧把手必须落在屏幕内", right >= 0)
    }

    @Test
    fun bothSidesStayOnScreenForEveryAllowedOffset() {
        val maxOffset =
            (ModulePreferences.MAX_SIDEBAR_EDGE_OFFSET_DP * density).toInt()
        for (offset in 0..maxOffset) {
            val left = SideBarGeometry.handleLeftPx(screenWidth, handleWidth, offset, atLeft = true)
            val right = SideBarGeometry.handleLeftPx(screenWidth, handleWidth, offset, atLeft = false)
            assertTrue("左侧越界 offset=$offset x=$left", left >= 0)
            assertTrue("左侧越界 offset=$offset", left + handleWidth <= screenWidth)
            assertTrue("右侧越界 offset=$offset x=$right", right >= 0)
            assertTrue("右侧越界 offset=$offset", right + handleWidth <= screenWidth)
        }
    }

    @Test
    fun layoutIsMirrorSymmetric() {
        for (offset in listOf(0, 8, 21, 40, 77)) {
            val left = SideBarGeometry.handleLeftPx(screenWidth, handleWidth, offset, atLeft = true)
            val right = SideBarGeometry.handleLeftPx(screenWidth, handleWidth, offset, atLeft = false)
            // 左右互为镜像：屏幕左边缘到左把手的距离 == 屏幕右边缘到右把手的距离。
            assertEquals(left, screenWidth - (right + handleWidth))
        }
    }

    @Test
    fun oversizedOffsetClampsInsteadOfLeavingScreen() {
        val left = SideBarGeometry.handleLeftPx(screenWidth, handleWidth, 5000, atLeft = true)
        val right = SideBarGeometry.handleLeftPx(screenWidth, handleWidth, 5000, atLeft = false)
        assertEquals(screenWidth - handleWidth, left)
        assertEquals(0, right)
    }

    @Test
    fun narrowerThanHandleScreenStillReturnsZero() {
        assertEquals(0, SideBarGeometry.handleLeftPx(40, 60, 20, atLeft = true))
        assertEquals(0, SideBarGeometry.handleLeftPx(40, 60, 20, atLeft = false))
    }
}
