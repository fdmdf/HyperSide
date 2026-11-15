package io.github.fdmdf.hyperside.gesture

import io.github.fdmdf.hyperside.config.ModulePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 把手纵向位置：出厂位置不触边、用户拖到哪就停在哪。
 *
 * 3.5.12 曾无条件把位置夹在返回手势区之上，副作用是整屏只有上三分之一能放把手，
 * 往下拖一律弹回——真机反馈就是"改任何设置都像回到了默认位置"。现在这段夹取只在
 * 窗口层被系统降级时启用，这里把两条边界都钉住。
 */
class SideBarHandleTrackingTest {
    private val density = 3f
    private val screenHeight = 2670
    private val handleHeight = (ModulePreferences.SIDEBAR_HANDLE_HEIGHT_DP * density).toInt()

    @Test
    fun gestureZoneStartsAtFortyPercentMinusNavigationInset() {
        // 0.4 × 2670 − 25 × 3 = 1068 − 75 = 993
        assertEquals(993f, SideBarGeometry.gestureZoneTopPx(screenHeight, density), 0.001f)
    }

    @Test
    fun ceilingKeepsWholeWindowAboveGestureZone() {
        val max = SideBarGeometry.maxFractionAboveGestureZone(screenHeight, density, handleHeight)
        val travel = (screenHeight - handleHeight).toFloat()
        val top = max * travel
        assertTrue("窗口底 $top+$handleHeight 必须不越过手势区", top + handleHeight <= 993.5f)
        assertTrue("上限必须落在屏幕内", max in 0f..1f)
    }

    @Test
    fun defaultPositionNeedsNoClamping() {
        val max = SideBarGeometry.maxFractionAboveGestureZone(screenHeight, density, handleHeight)
        // 出厂位置本身就在手势区之上，装完第一次看到它时不会和返回手势重叠。
        assertTrue(ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION <= max)
    }

    @Test
    fun oldCenterDefaultWouldHaveBeenClamped() {
        val max = SideBarGeometry.maxFractionAboveGestureZone(screenHeight, density, handleHeight)
        // 旧版默认 0.5 落在手势区里：这条只用来解释为什么那版必须夹取。
        assertTrue(0.5f > max)
    }

    @Test
    fun ceilingShrinksWhenHandleGetsLonger() {
        val short = SideBarGeometry.maxFractionAboveGestureZone(screenHeight, density, 120)
        val long = SideBarGeometry.maxFractionAboveGestureZone(screenHeight, density, 360)
        assertTrue("把手越长，能待的位置越靠上", long < short)
    }

    @Test
    fun shortScreenDoesNotProduceNegativeCeiling() {
        val max = SideBarGeometry.maxFractionAboveGestureZone(200, density, 600)
        assertEquals(0f, max, 0.0001f)
    }
}
