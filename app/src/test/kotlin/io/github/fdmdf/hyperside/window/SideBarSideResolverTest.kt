package io.github.fdmdf.hyperside.window

import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.config.SideBarSides
import io.github.fdmdf.hyperside.gesture.CornerSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 侧边"落在哪一侧"的解析规则。
 *
 * 这里钉的是 3.5.27 修掉的两件事：
 *
 * 1. 左右把手的纵向位置曾经共用一份，锁屏重建后互相传染——[migrateFraction] 固定住
 *    "先读自己的，读不到才退回旧值"的迁移口径；
 * 2. 拖动换边的本地覆盖必须能被"用户在设置页改配置"和"用户选回原来那一侧"两条路径清掉，
 *    否则用户会觉得设置失效。
 */
class SideBarSideResolverTest {
    @Test
    fun withoutOverrideConfigurationWins() {
        val result = SideBarSideResolver.resolve(SideBarSides.Left, override = null, base = null)
        assertEquals(SideBarSides.Left, result.sides)
        assertFalse(result.keepOverride)
    }

    @Test
    fun overrideWinsWhileConfigurationDidNotMove() {
        val result =
            SideBarSideResolver.resolve(
                configured = SideBarSides.Left,
                override = SideBarSides.Right,
                base = SideBarSides.Left,
            )
        assertEquals(SideBarSides.Right, result.sides)
        assertTrue(result.keepOverride)
    }

    @Test
    fun configurationChangeClearsOverride() {
        // 用户在设置里从"仅左侧"改成了"左右两侧"：覆盖必须立刻作废，两侧都出来。
        val result =
            SideBarSideResolver.resolve(
                configured = SideBarSides.Both,
                override = SideBarSides.Right,
                base = SideBarSides.Left,
            )
        assertEquals(SideBarSides.Both, result.sides)
        assertFalse(result.keepOverride)
    }

    @Test
    fun configurationEqualToOverrideClearsRedundantOverride() {
        // 设置应用已经跟上（收到换边广播后写成了仅右侧）：覆盖不再需要。
        val result =
            SideBarSideResolver.resolve(
                configured = SideBarSides.Right,
                override = SideBarSides.Right,
                base = SideBarSides.Left,
            )
        assertEquals(SideBarSides.Right, result.sides)
        assertFalse(result.keepOverride)
    }

    @Test
    fun bothIsNeverStoredAsOverride() {
        val result =
            SideBarSideResolver.resolve(
                configured = SideBarSides.Left,
                override = SideBarSides.Both,
                base = SideBarSides.Left,
            )
        assertEquals(SideBarSides.Left, result.sides)
        assertFalse(result.keepOverride)
    }

    @Test
    fun singleSideReportsOnlyWhenExactlyOneSideIsEnabled() {
        assertEquals(CornerSide.Left, SideBarSideResolver.singleSide(SideBarSides.Left))
        assertEquals(CornerSide.Right, SideBarSideResolver.singleSide(SideBarSides.Right))
        // 两侧都留时禁止横向换边：那边本来就有一只把手。
        assertNull(SideBarSideResolver.singleSide(SideBarSides.Both))
    }

    @Test
    fun snapSideUsesHandleCenter() {
        val screen = 1080
        val width = 60
        assertEquals(
            CornerSide.Left,
            SideBarSideResolver.snapSide(handleLeftPx = 0, handleWidthPx = width, screenWidthPx = screen),
        )
        assertEquals(
            CornerSide.Right,
            SideBarSideResolver.snapSide(handleLeftPx = 1020, handleWidthPx = width, screenWidthPx = screen),
        )
        // 中心恰好压在中线：归左侧，保证"没过中线就不换边"。
        assertEquals(
            CornerSide.Left,
            SideBarSideResolver.snapSide(
                handleLeftPx = screen / 2 - width / 2,
                handleWidthPx = width,
                screenWidthPx = screen,
            ),
        )
        assertEquals(
            CornerSide.Right,
            SideBarSideResolver.snapSide(
                handleLeftPx = screen / 2 - width / 2 + 1,
                handleWidthPx = width,
                screenWidthPx = screen,
            ),
        )
    }

    @Test
    fun clampHandleLeftKeepsWindowOnScreen() {
        assertEquals(
            0,
            SideBarSideResolver.clampHandleLeft(-200, screenWidthPx = 1080, handleWidthPx = 60),
        )
        assertEquals(
            1020,
            SideBarSideResolver.clampHandleLeft(5000, screenWidthPx = 1080, handleWidthPx = 60),
        )
        assertEquals(
            500,
            SideBarSideResolver.clampHandleLeft(500, screenWidthPx = 1080, handleWidthPx = 60),
        )
    }

    @Test
    fun fractionPrefersOwnSlot() {
        // 左右各存一份之后，自己这一侧的值永远优先，不会再被另一侧覆盖。
        assertEquals(0.62f, SideBarSideResolver.migrateFraction(legacy = 0.28f, own = 0.62f), 0.0001f)
        assertEquals(0.28f, SideBarSideResolver.migrateFraction(legacy = 0.62f, own = 0.28f), 0.0001f)
    }

    @Test
    fun fractionFallsBackToLegacyThenDefault() {
        // 升级那一版两侧都还没有新键：继承旧值，用户感知不到位置被重置。
        assertEquals(0.75f, SideBarSideResolver.migrateFraction(legacy = 0.75f, own = null), 0.0001f)
        assertEquals(
            ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION,
            SideBarSideResolver.migrateFraction(legacy = null, own = null),
            0.0001f,
        )
    }

    @Test
    fun fractionRejectsGarbage() {
        assertEquals(
            ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION,
            SideBarSideResolver.migrateFraction(legacy = Float.NaN, own = null),
            0.0001f,
        )
        assertEquals(1f, SideBarSideResolver.migrateFraction(legacy = null, own = 3.4f), 0.0001f)
        assertEquals(0f, SideBarSideResolver.migrateFraction(legacy = null, own = -0.2f), 0.0001f)
    }
}
