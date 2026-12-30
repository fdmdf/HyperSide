package io.github.fdmdf.hyperside.gesture

import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.config.ModuleSettingsSnapshot
import io.github.fdmdf.hyperside.gesture.SideBarInsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 侧边条几何：一屏行数、滚动边界与"触点必须压在某一项上"的严格判定。
 *
 * 这些算式同时被绘制层与手势状态机使用，错一处就是"高亮在这行、启动的是另一行"。
 * 设备上很难复现，所以用纯函数测试把边界钉住。
 */
class SideBarGeometryTest {
    private val density = 2.75f
    private val displayHeight = 2400f

    @Test
    fun visibleRowsNeverExceedConfiguredCap() {
        val rows = SideBarGeometry.visibleRows(12, displayHeight, density)
        assertEquals(ModulePreferences.SIDEBAR_MAX_VISIBLE_ROWS, rows)
    }

    @Test
    fun visibleRowsShrinkToItemCountWhenShortList() {
        assertEquals(3, SideBarGeometry.visibleRows(3, displayHeight, density))
        assertEquals(0, SideBarGeometry.visibleRows(0, displayHeight, density))
    }

    @Test
    fun panelHeightGrowsWithVisibleRowsOnly() {
        val seven = SideBarGeometry.panelHeightPx(7, density)
        val three = SideBarGeometry.panelHeightPx(3, density)
        assertTrue(seven > three)
        assertEquals(
            7 * SideBarGeometry.rowHeightPx(density) + 2 * SideBarGeometry.contentPaddingPx(density),
            seven,
            0.001f,
        )
    }

    @Test
    fun panelTopIsClampedInsideDisplay() {
        val height = SideBarGeometry.panelHeightPx(7, density)
        val margin = SideBarGeometry.panelMarginPx(density)
        // 手势起点在屏幕最上方：列表顶边停在边距上，不会顶出屏幕。
        assertEquals(margin, SideBarGeometry.panelTop(0f, height, displayHeight, density), 0.001f)
        val bottom = SideBarGeometry.panelTop(displayHeight, height, displayHeight, density)
        assertTrue(bottom + height <= displayHeight)
    }

    @Test
    fun maxScrollIsZeroWhenEverythingFits() {
        assertEquals(0f, SideBarGeometry.maxScrollPx(6, 7, density), 0.001f)
        assertEquals(
            5 * SideBarGeometry.rowHeightPx(density),
            SideBarGeometry.maxScrollPx(12, 7, density),
            0.001f,
        )
    }

    @Test
    fun initialScrollKeepsTheTouchedRowVisibleWithoutOverScrolling() {
        // 按当前默认几何取一屏行数，并把起点放在贴近屏幕底部的位置：
        // 这时列表顶边会被屏幕下沿夹住，起点落在列表靠下的行，必然触发初始滚动。
        val rows = SideBarGeometry.visibleRows(12, displayHeight, density)
        val height = SideBarGeometry.panelHeightPx(rows, density)
        val anchorY = displayHeight - 50f
        val top = SideBarGeometry.panelTop(anchorY, height, displayHeight, density)
        val scroll = SideBarGeometry.initialScrollPx(anchorY, top, 12, rows, density)
        val index = SideBarGeometry.rowIndexAt(anchorY, top, 12, rows, scroll, density)
        assertTrue("贴着屏幕下部拉出时应该已经向下滚过一段", scroll > 0f)
        assertNotNull(index)
        val rowHeight = SideBarGeometry.rowHeightPx(density)
        val first = (scroll / rowHeight).toInt()
        assertTrue(index!! in first..(first + rows - 1))
    }

    @Test
    fun strictHitRejectsPointsOutsideTheRows() {
        val rows = 7
        val height = SideBarGeometry.panelHeightPx(rows, density)
        val top = SideBarGeometry.panelTop(1200f, height, displayHeight, density)
        val contentTop = top + SideBarGeometry.contentPaddingPx(density)
        // 内边距里：按行算会吸到第 0 行，但严格判定必须认为"没选中"。
        assertNull(SideBarGeometry.rowIndexAt(contentTop - 2f, top, 12, rows, 0f, density, strict = true))
        // 内容区之内：正常返回。
        assertEquals(0, SideBarGeometry.rowIndexAt(contentTop + 2f, top, 12, rows, 0f, density, strict = true))
        // 列表外（上方很远）。
        assertNull(SideBarGeometry.rowIndexAt(top - 200f, top, 12, rows, 0f, density, strict = true))
    }

    @Test
    fun strictHitNeverReturnsAnInvisibleRow() {
        val rows = 7
        val height = SideBarGeometry.panelHeightPx(rows, density)
        val top = SideBarGeometry.panelTop(1200f, height, displayHeight, density)
        val maxScroll = SideBarGeometry.maxScrollPx(12, rows, density)
        val contentTop = top + SideBarGeometry.contentPaddingPx(density)
        // 滚到底部时，最后一行必须能被选中，且不会越界到第 12 行（不存在）。
        val index =
            SideBarGeometry.rowIndexAt(
                contentTop + rows * SideBarGeometry.rowHeightPx(density) - 2f,
                top,
                12,
                rows,
                maxScroll,
                density,
                strict = true,
            )
        assertEquals(11, index)
    }

    @Test
    fun firstVisibleIndexTracksScrollOffset() {
        val rowHeight = SideBarGeometry.rowHeightPx(density)
        assertEquals(0, SideBarGeometry.firstVisibleIndex(0f, 12, 7, density))
        assertEquals(2, SideBarGeometry.firstVisibleIndex(rowHeight * 2f, 12, 7, density))
        assertEquals(
            5,
            SideBarGeometry.firstVisibleIndex(rowHeight * 99f, 12, 7, density),
        )
    }

    /**
     * 设置页把行高与一屏行数做成可调项后，绘制与手势都必须跟着新值走：
     * 行高改了但行数仍按 56dp 算，就会"点这行开那行"。
     */
    /** 背景不透明度：默认与老底色一致，取值越界要夹回 0–100。 */
    @Test
    fun panelAlphaFollowsSettingsAndClamps() {
        assertEquals(0.94f, SideBarStyle().panelAlpha, 0.001f)
        assertEquals(
            0f,
            SideBarStyle.of(ModuleSettingsSnapshot(sidebarPanelAlpha = 0)).panelAlpha,
            0.001f,
        )
        assertEquals(
            1f,
            SideBarStyle.of(ModuleSettingsSnapshot(sidebarPanelAlpha = 480)).panelAlpha,
            0.001f,
        )
        assertEquals(
            0.35f,
            SideBarStyle.of(ModuleSettingsSnapshot(sidebarPanelAlpha = 35)).panelAlpha,
            0.001f,
        )
        // 默认整块不透明：与老版本观感一致。
        assertEquals(1f, SideBarStyle().contentAlpha, 0.001f)
        assertEquals(
            0.6f,
            SideBarStyle.of(ModuleSettingsSnapshot(sidebarContentAlpha = 60)).contentAlpha,
            0.001f,
        )
    }

    /**
     * 整条的不透明度只认设置：呼出中与松手后必须是同一个值。
     *
     * 回归 3.5.3 的问题——alpha 曾乘着呼出动画进度，"手指还按着"停在某个固定偏淡的
     * 值上，松手后窗口重新布局才补回设置值，看着就是松手瞬间整条跳一下。
     */
    @Test
    fun contentTintComesFromSettingsOnly() {
        assertEquals(1f, SideBarGeometry.contentTint(1f), 0.001f)
        assertEquals(0.6f, SideBarGeometry.contentTint(0.6f), 0.001f)
        // 呼出阶段 fade 恒为 1：与"已展开"完全一致，跟动画进度无关。
        assertEquals(0.6f, SideBarGeometry.contentTint(0.6f, 1f), 0.001f)
        // 只有收起动画才让 fade 参与。
        assertEquals(0.3f, SideBarGeometry.contentTint(0.6f, 0.5f), 0.001f)
        assertEquals(0f, SideBarGeometry.contentTint(1f, 0f), 0f)
        // 越界一律夹回 0–1。
        assertEquals(1f, SideBarGeometry.contentTint(4f, 2f), 0.001f)
        assertEquals(0f, SideBarGeometry.contentTint(-1f), 0.001f)
    }

    /**
     * 系统占位：列表不压状态栏、不压导航条。
     *
     * 3.5.13 以前只把顶边夹在屏幕边缘（8dp），从屏幕上方拉出时前一两行正好落在
     * 状态栏底下——看得见、点不到。这里把"可用区"的上下界钉死。
     */
    @Test
    fun panelTopAvoidsStatusAndNavigationBars() {
        val rows = 7
        val height = SideBarGeometry.panelHeightPx(rows, density)
        val margin = SideBarGeometry.panelMarginPx(density)
        val insets = SideBarInsets(top = 96f, bottom = 66f)
        // 起点在屏幕最上方：顶边落在"边距 + 状态栏"之下，而不是 8dp。
        val top = SideBarGeometry.panelTop(0f, height, displayHeight, density, insets = insets)
        assertEquals(margin + 96f, top, 0.001f)
        // 起点在屏幕最下方：底边不越过导航条。
        val bottom = SideBarGeometry.panelTop(displayHeight, height, displayHeight, density, insets = insets)
        assertTrue(bottom + height <= displayHeight - 66f + 0.001f)
        // 没有占位时退回旧行为。
        assertEquals(
            margin,
            SideBarGeometry.panelTop(0f, height, displayHeight, density),
            0.001f,
        )
    }

    /** 占位太大（小屏 + 大字体）时不能出现 min > max 导致夹取抛异常。 */
    @Test
    fun oversizedInsetsDoNotBreakClamping() {
        val height = SideBarGeometry.panelHeightPx(7, density)
        val insets = SideBarInsets(top = 2_000f, bottom = 2_000f)
        val top = SideBarGeometry.panelTop(1_200f, height, displayHeight, density, insets = insets)
        assertTrue(top.isFinite())
        assertTrue(top >= 2_000f)
        // 行数同样退到至少一行，不会算出 0 行导致"整块画不出来"。
        assertTrue(SideBarGeometry.visibleRows(30, displayHeight, density, insets = insets) >= 1)
    }

    /** 左右两侧的贴边计算：左侧按左占位内缩，右侧按右占位内缩，且都不越界。 */
    @Test
    fun panelLeftRespectsSideOccupancy() {
        val width = SideBarGeometry.panelWidthPx(density)
        val insets = SideBarInsets(left = 30f, right = 0f)
        val left = SideBarGeometry.panelLeft(true, 1_200f, width, density, insets = insets)
        assertEquals(SideBarGeometry.panelMarginPx(density) + 30f, left, 0.001f)
        val right = SideBarGeometry.panelLeft(false, 1_200f, width, density)
        assertEquals(1_200f - SideBarGeometry.panelMarginPx(density) - width, right, 0.001f)
        assertTrue(right + width <= 1_200f)
    }

    /**
     * 启动延时：短于设置时长就松手 → 留屏（不启动）；时长 0 → 立即算到位（默认）。
     *
     * 滑入动画只是视觉效果，"松手是否启动"由这条时间窗决定，所以边界要钉住。
     */
    @Test
    fun settleWindowDecidesCommitOrKeepOpen() {
        assertTrue(SideBarGeometry.isSettled(90, 90))
        assertFalse(SideBarGeometry.isSettled(89, 90))
        assertFalse(SideBarGeometry.isSettled(0, 90))
        // 0 = 关闭保护：一画出就允许启动。
        assertTrue(SideBarGeometry.isSettled(0, 0))
        // 设置值越界按 0 处理，不能出现负数时长。
        assertTrue(SideBarGeometry.isSettled(0, -50))
        // 默认样式不延时：与原生侧边栏一致，抬手即启动。
        assertEquals(0, SideBarStyle().settleMs)
    }

    @Test
    fun customStyleDrivesRowHeightAndVisibleRowCap() {
        val compact = SideBarStyle(rowHeightDp = 44f, maxVisibleRows = 10)
        assertEquals(density * 44f, SideBarGeometry.rowHeightPx(density, compact), 0.001f)
        assertEquals(10, SideBarGeometry.visibleRows(30, displayHeight, density, compact))

        val tall = SideBarStyle(rowHeightDp = 72f, maxVisibleRows = 12)
        assertEquals(density * 72f, SideBarGeometry.rowHeightPx(density, tall), 0.001f)
        val rows = SideBarGeometry.visibleRows(30, displayHeight, density, tall)
        assertTrue(rows < 12)

        val top = SideBarGeometry.panelTop(1200f, SideBarGeometry.panelHeightPx(rows, density, tall), displayHeight, density, tall)
        val contentTop = top + SideBarGeometry.contentPaddingPx(density, tall)
        assertEquals(
            0,
            SideBarGeometry.rowIndexAt(contentTop + 2f, top, 30, rows, 0f, density, strict = true, style = tall),
        )
    }

    @Test
    fun searchPanelWidensWithThePanelSettingButNeverPastScreenShare() {
        // 窄面板：按 1.5 倍放大，148dp × 1.5 = 222dp。
        val narrow = SideBarStyle(panelWidthDp = 148f)
        assertEquals(
            density * 148f * 1.5f,
            SideBarGeometry.searchPanelWidthPx(density, narrow, displayWidth = 1440f),
            0.001f,
        )
        // 宽面板：被"屏宽 62%"卡住，不能从屏幕一侧顶到另一侧。
        val wide = SideBarStyle(panelWidthDp = 220f)
        assertEquals(
            1440f * 0.62f,
            SideBarGeometry.searchPanelWidthPx(density, wide, displayWidth = 1440f),
            0.001f,
        )
        // 极窄屏：至少不小于列表本身，否则输入框会比列表还窄。
        val tiny = SideBarGeometry.searchPanelWidthPx(density, wide, displayWidth = 300f)
        assertEquals(SideBarGeometry.panelWidthPx(density, wide), tiny, 0.001f)
        // 屏宽读不到时不放大也不崩。
        assertEquals(
            SideBarGeometry.panelWidthPx(density, narrow),
            SideBarGeometry.searchPanelWidthPx(density, narrow, displayWidth = 0f),
            0.001f,
        )
    }
}
