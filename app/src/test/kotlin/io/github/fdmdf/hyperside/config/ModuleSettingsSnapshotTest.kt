package io.github.fdmdf.hyperside.config

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleSettingsSnapshotTest {
    @Test
    fun legacyPinsMigrateOnWriteAndKeepOrder() {
        val preferences = InMemoryPreferences(ModulePreferences.KEY_CORNER_PINS to "com.first/.A\ncom.second/.B")
        val migrated = ModuleSettingsSnapshot.readFrom(preferences)
        assertTrue(migrated.pinsSaved)
        assertEquals(listOf(PinnedTarget.App("com.first", "com.first.A"), PinnedTarget.App("com.second", "com.second.B")), migrated.pinnedTargets)
        migrated.writeTo(preferences.edit()).commit()
        assertFalse(preferences.contains(ModulePreferences.KEY_CORNER_PINS))
        assertTrue(preferences.contains(ModulePreferences.KEY_PINNED_TARGETS))
        assertEquals(migrated, ModuleSettingsSnapshot.readFrom(preferences))
    }

    @Test
    fun explicitEmptyNewPinsOverrideLegacyAndRemainEmptyAfterSaving() {
        val preferences = InMemoryPreferences(
            ModulePreferences.KEY_PINNED_TARGETS to "",
            ModulePreferences.KEY_CORNER_PINS to "com.old/.Main",
        )
        val empty = ModuleSettingsSnapshot.readFrom(preferences)
        assertTrue(empty.pinsSaved)
        assertTrue(empty.pinnedTargets.isEmpty())
        empty.writeTo(preferences.edit()).commit()
        assertEquals(empty, ModuleSettingsSnapshot.readFrom(preferences))
    }

    @Test
    fun mixedUnavailableTargetsArePreservedByUnrelatedSettingsWrites() {
        val targets = listOf(
            PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "capture", 0),
            PinnedTarget.App("com.example", "com.example.Main"),
            PinnedTarget.Sidebar(PinnedTarget.Kind.Shortcut, "com.example_note", 0),
        )
        val preferences = InMemoryPreferences()
        ModuleSettingsSnapshot(pinsSaved = true, pinnedTargets = targets).writeTo(preferences.edit()).commit()
        ModuleSettingsSnapshot.readFrom(preferences).copy(fanPauseInLandscape = false).writeTo(preferences.edit()).commit()
        assertEquals(targets, ModuleSettingsSnapshot.readFrom(preferences).pinnedTargets)
    }

    @Test
    fun missingKeysUseProductDefaults() {
        val snapshot = ModuleSettingsSnapshot.readFrom(InMemoryPreferences())

        assertEquals(84, snapshot.cornerTriggerRangeDp)
        assertEquals(ModulePreferences.DEFAULT_SIDEBAR_INWARD_THRESHOLD_DP, snapshot.sidebarInwardThresholdDp)
        assertEquals(ModulePreferences.SIDEBAR_ANIM_MS, snapshot.sidebarAnimMs)
        assertTrue(snapshot.sidebarSearchEntry)
        assertTrue(snapshot.sidebarUsageSort)
        assertFalse(snapshot.fanPauseInLandscape)
        assertFalse(snapshot.fanPauseInGameMode)
        assertFalse(snapshot.sidebarPauseInLandscape)
        assertFalse(snapshot.sidebarPauseInGameMode)
        assertTrue(snapshot.sidebarTapToLaunch)
        // 出厂默认：仅侧边条、仅右侧、把手 100dp、行高 44dp、图标 32dp、宽度 120dp、一屏 6 行。
        assertEquals(TriggerMode.SideBar, snapshot.triggerMode)
        assertEquals(SideBarSides.Right, snapshot.sidebarSides)
        assertEquals(100, snapshot.sidebarHandleLengthDp)
        assertEquals(44, snapshot.sidebarRowHeightDp)
        assertEquals(32, snapshot.sidebarIconSizeDp)
        assertEquals(120, snapshot.sidebarPanelWidthDp)
        assertEquals(6, snapshot.sidebarMaxVisibleRows)
    }

    @Test
    fun retiredAppearanceSettingsDoNotAffectCurrentSettings() {
        val preferences = InMemoryPreferences(
            "radial_icon_mask_scale_percent" to "retired",
            "radial_icon_content_scale_percent" to "retired",
            "radial_circular_icons_enabled" to "retired",
            "radial_icon_size_percent_v1" to "retired",
            "radial_icon_roundness_percent_v1" to "retired",
        )
        val expected = ModuleSettingsSnapshot.readFrom(InMemoryPreferences())
        val actual = ModuleSettingsSnapshot.readFrom(preferences)
        assertEquals(expected, actual)
        actual.writeTo(preferences.edit()).commit()
        assertEquals(expected, ModuleSettingsSnapshot.readFrom(preferences))
        assertEquals("retired", preferences.getString("radial_icon_size_percent_v1", null))
        assertEquals("retired", preferences.getString("radial_icon_roundness_percent_v1", null))
    }

    @Test
    fun sidebarInteractionSettingsRoundTrip() {
        val preferences = InMemoryPreferences()
        ModuleSettingsSnapshot(
            sidebarInwardThresholdDp = 46,
            sidebarAnimMs = 260,
            sidebarSearchEntry = false,
            sidebarUsageSort = false,
            sidebarIconSizeDp = 51,
        ).writeTo(preferences.edit()).commit()

        val restored = ModuleSettingsSnapshot.readFrom(preferences)

        assertEquals(46, restored.sidebarInwardThresholdDp)
        assertEquals(260, restored.sidebarAnimMs)
        assertFalse(restored.sidebarSearchEntry)
        assertFalse(restored.sidebarUsageSort)
        assertEquals(51, restored.sidebarIconSizeDp)
    }

    @Test
    fun sidebarNumericSettingsAreClamped() {
        val preferences =
            InMemoryPreferences(
                ModulePreferences.KEY_SIDEBAR_INWARD_THRESHOLD_DP to 200,
                ModulePreferences.KEY_SIDEBAR_ANIM_MS to 5,
                ModulePreferences.KEY_SIDEBAR_ICON_SIZE_DP to 400,
                ModulePreferences.KEY_SIDEBAR_SETTLE_MS to 9000,
            )

        val restored = ModuleSettingsSnapshot.readFrom(preferences)

        assertEquals(ModulePreferences.MAX_SIDEBAR_INWARD_THRESHOLD_DP, restored.sidebarInwardThresholdDp)
        assertEquals(ModulePreferences.MIN_SIDEBAR_ANIM_MS, restored.sidebarAnimMs)
        assertEquals(ModulePreferences.MAX_SIDEBAR_ICON_SIZE_DP, restored.sidebarIconSizeDp)
        assertEquals(ModulePreferences.MAX_SIDEBAR_SETTLE_MS, restored.sidebarSettleMs)
    }

    @Test
    fun pauseSwitchesRoundTripIndependently() {
        for (landscape in listOf(false, true)) {
            for (game in listOf(false, true)) {
                for (sideLandscape in listOf(false, true)) {
                    for (sideGame in listOf(false, true)) {
                        val preferences = InMemoryPreferences()
                        val expected =
                            ModuleSettingsSnapshot(
                                enabled = true,
                                fanPauseInLandscape = landscape,
                                fanPauseInGameMode = game,
                                sidebarPauseInLandscape = sideLandscape,
                                sidebarPauseInGameMode = sideGame,
                            )
                        expected.writeTo(preferences.edit()).commit()
                        assertEquals(expected, ModuleSettingsSnapshot.readFrom(preferences))
                    }
                }
            }
        }
    }

    /** 背景不透明度：写盘读回一致，越界值夹回 0–100（paint alpha 不接受负数）。 */
    @Test
    fun panelAlphaRoundTripsAndClamps() {
        for (alpha in listOf(0, 35, 94, 100)) {
            val preferences = InMemoryPreferences()
            ModuleSettingsSnapshot(sidebarPanelAlpha = alpha).writeTo(preferences.edit()).commit()
            assertEquals(alpha, ModuleSettingsSnapshot.readFrom(preferences).sidebarPanelAlpha)
        }
        val outOfRange =
            InMemoryPreferences(ModulePreferences.KEY_SIDEBAR_PANEL_ALPHA to 480)
        assertEquals(100, ModuleSettingsSnapshot.readFrom(outOfRange).sidebarPanelAlpha)
    }

    /** 整体不透明度：写读一致；低于 10 夹到 10（整块全透明会让窗口"消失但仍吃触摸"）。 */
    @Test
    fun contentAlphaRoundTripsAndClampsToTen() {
        for (alpha in listOf(10, 55, 100)) {
            val preferences = InMemoryPreferences()
            ModuleSettingsSnapshot(sidebarContentAlpha = alpha)
                .writeTo(preferences.edit())
                .commit()
            assertEquals(alpha, ModuleSettingsSnapshot.readFrom(preferences).sidebarContentAlpha)
        }
        val tooLow = InMemoryPreferences(ModulePreferences.KEY_SIDEBAR_CONTENT_ALPHA to 0)
        assertEquals(10, ModuleSettingsSnapshot.readFrom(tooLow).sidebarContentAlpha)
    }

    /**
     * 启动延时：写读一致；默认 0（松手即启动，与原生一致），越界夹回 0–300。
     *
     * 0 是"不延时"这个语义本身——正是原生行为，必须保持可取。
     */
    @Test
    fun settleMsRoundTripsAndKeepsZeroMeaningOff() {
        assertEquals(0, ModuleSettingsSnapshot().sidebarSettleMs)
        for (ms in listOf(0, 40, 90, 300)) {
            val preferences = InMemoryPreferences()
            ModuleSettingsSnapshot(sidebarSettleMs = ms).writeTo(preferences.edit()).commit()
            assertEquals(ms, ModuleSettingsSnapshot.readFrom(preferences).sidebarSettleMs)
        }
        val tooLarge = InMemoryPreferences(ModulePreferences.KEY_SIDEBAR_SETTLE_MS to 5000)
        assertEquals(300, ModuleSettingsSnapshot.readFrom(tooLarge).sidebarSettleMs)
        val negative = InMemoryPreferences(ModulePreferences.KEY_SIDEBAR_SETTLE_MS to -30)
        assertEquals(0, ModuleSettingsSnapshot.readFrom(negative).sidebarSettleMs)
    }

    @Test
    fun tapToLaunchSwitchRoundTrips() {
        val preferences = InMemoryPreferences()
        ModuleSettingsSnapshot(sidebarTapToLaunch = true).writeTo(preferences.edit()).commit()
        assertTrue(ModuleSettingsSnapshot.readFrom(preferences).sidebarTapToLaunch)
    }

    /**
     * 3.5.0 把一对全局屏蔽拆成扇形 / 侧边条各一对。
     *
     * 升级前关掉过"横屏屏蔽"的人，升级后两种呼出都必须保持关闭——旧值只作默认值，
     * 不能被写死的 true 悄悄打开。
     */
    @Test
    fun legacyGlobalPauseSeedsBothNewSwitches() {
        val legacyOff =
            InMemoryPreferences(
                ModulePreferences.LEGACY_KEY_PAUSE_IN_LANDSCAPE to false,
                ModulePreferences.LEGACY_KEY_PAUSE_IN_GAME_MODE to false,
            )
        val migrated = ModuleSettingsSnapshot.readFrom(legacyOff)
        assertFalse(migrated.fanPauseInLandscape)
        assertFalse(migrated.fanPauseInGameMode)
        assertFalse(migrated.sidebarPauseInLandscape)
        assertFalse(migrated.sidebarPauseInGameMode)
    }

    /** 迁移后的第一次写盘要把旧键清掉，否则下次读取又会被旧值盖回去。 */
    @Test
    fun writingRemovesLegacyPauseKeys() {
        val preferences =
            InMemoryPreferences(
                ModulePreferences.LEGACY_KEY_PAUSE_IN_LANDSCAPE to true,
                ModulePreferences.LEGACY_KEY_PAUSE_IN_GAME_MODE to true,
            )
        ModuleSettingsSnapshot
            .readFrom(preferences)
            .copy(sidebarPauseInLandscape = false)
            .writeTo(preferences.edit())
            .commit()
        assertNull(preferences.getString(ModulePreferences.LEGACY_KEY_PAUSE_IN_LANDSCAPE, null))
        assertNull(preferences.getString(ModulePreferences.LEGACY_KEY_PAUSE_IN_GAME_MODE, null))
        assertFalse(ModuleSettingsSnapshot.readFrom(preferences).sidebarPauseInLandscape)
        assertTrue(ModuleSettingsSnapshot.readFrom(preferences).fanPauseInLandscape)
    }

    @Test
    fun fanAndSidebarPauseRulesAreIndependent() {
        val settings =
            ModuleSettingsSnapshot(
                fanPauseInLandscape = false,
                fanPauseInGameMode = true,
                sidebarPauseInLandscape = true,
                sidebarPauseInGameMode = false,
            )
        // 横屏：扇形照用，侧边条撤掉。
        assertFalse(settings.fanPausedByEnvironment(landscape = true, gameMode = false))
        assertTrue(settings.sidebarPausedByEnvironment(landscape = true, gameMode = false))
        // 游戏模式：反过来。
        assertTrue(settings.fanPausedByEnvironment(landscape = false, gameMode = true))
        assertFalse(settings.sidebarPausedByEnvironment(landscape = false, gameMode = true))
        // 竖屏且不在游戏：两边都放行。
        assertFalse(settings.fanPausedByEnvironment(landscape = false, gameMode = false))
        assertFalse(settings.sidebarPausedByEnvironment(landscape = false, gameMode = false))
    }


    @Test
    fun cornerRangeIsClampedWhenRead() {
        val preferences =
            InMemoryPreferences(
                ModulePreferences.KEY_CORNER_TRIGGER_RANGE_DP to 8,
            )

        val snapshot = ModuleSettingsSnapshot.readFrom(preferences)

        assertEquals(24, snapshot.cornerTriggerRangeDp)
    }

    @Test
    fun bothCornersDisabledInStoredPreferencesNormalizeToBothEnabled() {
        val preferences =
            InMemoryPreferences(
                ModulePreferences.KEY_LEFT_CORNER_ENABLED to false,
                ModulePreferences.KEY_RIGHT_CORNER_ENABLED to false,
            )

        val snapshot = ModuleSettingsSnapshot.readFrom(preferences)

        assertTrue(snapshot.leftCornerEnabled)
        assertTrue(snapshot.rightCornerEnabled)
    }

    @Test
    fun cornerRangeIsClampedAndRoundTripsWhenWritten() {
        val preferences = InMemoryPreferences()
        ModuleSettingsSnapshot(
            cornerTriggerRangeDp = 200,
        ).writeTo(preferences.edit()).commit()

        assertEquals(
            160,
            preferences.getInt(ModulePreferences.KEY_CORNER_TRIGGER_RANGE_DP, 0),
        )
        val restored = ModuleSettingsSnapshot.readFrom(preferences)
        assertEquals(160, restored.cornerTriggerRangeDp)
    }

    @Test
    fun fanOnlyModeTurnsSideBarOffEvenIfSideBarSidesWantsBoth() {
        // 这条是"仅扇形但把手还留在屏幕上"的回归用例：侧边条是否出现，
        // 必须由呼出方式决定，不能只看左右开关。
        val snapshot =
            ModuleSettingsSnapshot(
                enabled = true,
                triggerMode = TriggerMode.Fan,
                sidebarSides = SideBarSides.Both,
            )

        assertFalse(snapshot.sideBarActive)
        assertFalse(snapshot.sideBarLeft)
        assertFalse(snapshot.sideBarRight)
        assertTrue(snapshot.fanActive)
    }

    @Test
    fun sideBarSidesAreIndependentFromCornerTriggerSides() {
        val snapshot =
            ModuleSettingsSnapshot(
                enabled = true,
                triggerMode = TriggerMode.Both,
                leftCornerEnabled = true,
                rightCornerEnabled = false,
                sidebarSides = SideBarSides.Right,
            )

        // 扇形只在左下角；侧边条只在右侧，两者互不影响。
        assertTrue(snapshot.fanActive)
        assertTrue(snapshot.sideBarActive)
        assertFalse(snapshot.sideBarLeft)
        assertTrue(snapshot.sideBarRight)
    }

    @Test
    fun sideBarSidesRoundTripAndDefaultToRight() {
        assertEquals(
            SideBarSides.Right,
            ModuleSettingsSnapshot.readFrom(InMemoryPreferences()).sidebarSides,
        )

        val preferences = InMemoryPreferences()
        ModuleSettingsSnapshot(sidebarSides = SideBarSides.Left)
            .writeTo(preferences.edit())
            .commit()

        assertEquals(
            SideBarSides.Left.storedValue,
            preferences.getInt(ModulePreferences.KEY_SIDEBAR_SIDES, -1),
        )
        assertEquals(
            SideBarSides.Left,
            ModuleSettingsSnapshot.readFrom(preferences).sidebarSides,
        )
    }
}

private class InMemoryPreferences(vararg initialValues: Pair<String, Any>) : SharedPreferences {
    private val values = linkedMapOf(*initialValues)

    override fun getAll(): Map<String, *> = values.toMap()

    override fun getString(key: String, defValue: String?): String? =
        values[key]?.let { it as String } ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? =
        values[key]?.let { it as Set<String> } ?: defValues

    override fun getInt(key: String, defValue: Int): Int = values[key]?.let { it as Int } ?: defValue

    override fun getLong(key: String, defValue: Long): Long = values[key]?.let { it as Long } ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = values[key]?.let { it as Float } ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        values[key]?.let { it as Boolean } ?: defValue

    override fun contains(key: String): Boolean = values.containsKey(key)

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    private inner class Editor : SharedPreferences.Editor {
        private val updates = linkedMapOf<String, Any>()
        private val removals = linkedSetOf<String>()
        private var clear = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor =
            updateNullable(key, value)

        override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor =
            updateNullable(key, values?.toSet())

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = update(key, value)

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = update(key, value)

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = update(key, value)

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = update(key, value)

        override fun remove(key: String): SharedPreferences.Editor = apply {
            updates.remove(key)
            removals += key
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clear = true
            updates.clear()
            removals.clear()
        }

        override fun commit(): Boolean {
            applyChanges()
            return true
        }

        override fun apply() = applyChanges()

        private fun update(key: String, value: Any): SharedPreferences.Editor = apply {
            removals -= key
            updates[key] = value
        }

        private fun updateNullable(key: String, value: Any?): SharedPreferences.Editor =
            if (value == null) remove(key) else update(key, value)

        private fun applyChanges() {
            if (clear) values.clear()
            removals.forEach(values::remove)
            values.putAll(updates)
        }
    }
}
