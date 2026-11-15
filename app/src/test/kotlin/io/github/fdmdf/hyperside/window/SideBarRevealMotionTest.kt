package io.github.fdmdf.hyperside.window

import io.github.fdmdf.hyperside.window.SideBarRevealMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 侧边条「开 / 关」判定的算式。
 *
 * 这一版的目标不是"手感调参"，而是**把原生侧边栏的行为一比一钉住**：
 * 一条 33dp 的线、双向生效、可在一个手势里反复翻转、与速度无关。
 * 真机上很难复现边界（要正好拖到 32.9dp 再往回拉），所以用纯函数测试把它们钉住。
 */
class SideBarRevealMotionTest {
    private val density = 2.75f

    @Test
    fun thresholdIsThirtyThreeDp() {
        // 原生 `sidebar_line_anim_threshold` = 66dp，判定取它的 0.5 倍 → 33dp。
        assertEquals(33f, SideBarRevealMotion.NATIVE_THRESHOLD_DP, 0.0001f)
        assertFalse(SideBarRevealMotion.panelOpenReached(32f * density, density))
        assertTrue(SideBarRevealMotion.panelOpenReached(33f * density, density))
        assertTrue(SideBarRevealMotion.panelOpenReached(80f * density, density))
    }

    @Test
    fun thresholdIgnoresDirectionBecauseNativeUsesAbs() {
        // 原生写的是 `Math.abs(dx / 66dp) > 0.5f`，符号不进判定。
        // 左侧面板往外拉是负值，一样算"越过" —— 照抄，不自行加方向约束。
        assertTrue(SideBarRevealMotion.panelOpenReached(-40f * density, density))
        assertFalse(SideBarRevealMotion.panelOpenReached(-10f * density, density))
        // 两侧对称：同样的距离必须得到同样的结论。
        assertEquals(
            SideBarRevealMotion.panelOpenReached(40f * density, density),
            SideBarRevealMotion.panelOpenReached(-40f * density, density),
        )
    }

    @Test
    fun brokenInputNeverOpensThePanel() {
        assertFalse(SideBarRevealMotion.panelOpenReached(Float.NaN, 3f))
        assertFalse(SideBarRevealMotion.panelOpenReached(Float.POSITIVE_INFINITY, 3f))
        // 密度拿不到时按 1 处理：线不会退化成 0，否则"按一下"就会弹开。
        assertFalse(SideBarRevealMotion.panelOpenReached(10f, 0f))
        assertFalse(SideBarRevealMotion.panelOpenReached(10f, Float.NaN))
        assertTrue(SideBarRevealMotion.panelOpenReached(40f, 0f))
    }

    /**
     * 同一个手势里来回拉：目标态必须跟着累计位移翻，而不是"开过就锁死"。
     *
     * 这是用户明确要求的原生行为 —— **不松手，往回拉到一定区域里，侧边栏会关掉**。
     */
    @Test
    fun targetFlipsBothWaysInsideOneGesture() {
        val path = listOf(0f, 10f, 20f, 34f, 90f, 60f, 34f, 20f, 5f, 0f, 40f, 100f)
        val expected =
            listOf(false, false, false, true, true, true, true, false, false, false, true, true)
        path.forEachIndexed { i, dp ->
            assertEquals(
                "第 $i 帧（内拖 ${dp}dp）的目标态",
                expected[i],
                SideBarRevealMotion.panelOpenReached(dp * density, density),
            )
        }
    }

    @Test
    fun repeatedCrossingsKeepFlipping() {
        // 阈值附近来回拉十次，结论必须每次都翻，不能因为"之前已经开过"就黏住。
        repeat(10) {
            assertTrue(SideBarRevealMotion.panelOpenReached(40f * density, density))
            assertFalse(SideBarRevealMotion.panelOpenReached(10f * density, density))
        }
    }

    @Test
    fun animationDurationMatchesNative() {
        // 视频逐帧量得原生弹出 0.17–0.21s；这里固定 190ms，不能漂到"半秒才到位"。
        assertTrue(SideBarRevealMotion.NATIVE_ANIM_MS in 150L..250L)
    }

    @Test
    fun slideHidesTheWholePanelAtZeroProgress() {
        // 左侧：进度 0 时整条（含边距）都在屏幕外。
        assertEquals(-(600f + 22f), SideBarRevealMotion.slidePx(0f, 600f, 22f, atLeft = true), 0.001f)
        // 右侧方向相反。
        assertEquals(622f, SideBarRevealMotion.slidePx(0f, 600f, 22f, atLeft = false), 0.001f)
        // 动画中途就挪一半。
        assertEquals(-311f, SideBarRevealMotion.slidePx(0.5f, 600f, 22f, true), 0.001f)
        // 到位不残留偏移。
        assertEquals(0f, SideBarRevealMotion.slidePx(1f, 600f, 22f, true), 0.001f)
        // 越界夹回。
        assertEquals(0f, SideBarRevealMotion.slidePx(3f, 600f, 22f, true), 0.001f)
        assertEquals(-622f, SideBarRevealMotion.slidePx(-2f, 600f, 22f, true), 0.001f)
    }

    @Test
    fun slideSurvivesBrokenGeometry() {
        // 宽高/边距拿到 NaN 时按 0 处理：进度 1 就等于停在原位，不会把面板画到屏幕外。
        assertEquals(0f, SideBarRevealMotion.slidePx(1f, Float.NaN, Float.NaN, true), 0.001f)
        // 进度本身坏了就当作"没展开"——宁可整条藏起来，也不要半条挂在屏幕中间。
        assertEquals(-622f, SideBarRevealMotion.slidePx(Float.NaN, 600f, 22f, true), 0.001f)
    }

    @Test
    fun fullyOpenNeedsReachingTheEnd() {
        assertFalse(SideBarRevealMotion.isFullyOpen(0.99f))
        assertTrue(SideBarRevealMotion.isFullyOpen(1f))
        assertFalse(SideBarRevealMotion.isFullyOpen(Float.NaN))
    }

    /**
     * 判定线可调：越过配置值才展开，落回就收回。
     *
     * 默认 33dp 之外，用户把「拉出判定线」调到 46dp 时，同一条 40dp 的位移
     * 必须判成"不开"——这正是这一项存在的意义。
     */
    @Test
    fun customThresholdMovesTheLineBothWays() {
        val density = 3f
        assertEquals(33f, SideBarRevealMotion.NATIVE_THRESHOLD_DP)
        assertTrue(SideBarRevealMotion.panelOpenReached(40f * density, density))
        assertFalse(SideBarRevealMotion.panelOpenReached(40f * density, density, 46f))
        assertTrue(SideBarRevealMotion.panelOpenReached(47f * density, density, 46f))
        // 落回阈值以内一律收回，与"越过"共用同一条线。
        assertFalse(SideBarRevealMotion.panelOpenReached(45f * density, density, 46f))
        // 非法阈值退回原生值，不能把判定线算到 0 上（那等于一碰就开）。
        assertTrue(SideBarRevealMotion.panelOpenReached(34f * density, density, Float.NaN))
        assertTrue(SideBarRevealMotion.panelOpenReached(34f * density, density, -5f))
    }
}
