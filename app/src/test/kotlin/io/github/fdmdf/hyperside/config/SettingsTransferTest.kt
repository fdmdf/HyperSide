package io.github.fdmdf.hyperside.config

import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTransferTest {
    /** 导出再导入后每个字段都要原样回来；这里故意填一份全字段都偏离默认值的快照。 */
    @Test
    fun roundTripPreservesEveryField() {
        val snapshot =
            ModuleSettingsSnapshot(
                enabled = true,
                leftCornerEnabled = false,
                rightCornerEnabled = true,
                triggerMode = TriggerMode.Fan,
                cornerTriggerRangeDp = 120,
                radialHitRangeDp = 88,
                radialIconSizeDp = 40,
                pinsSaved = true,
                pinnedTargets =
                    listOf(
                        PinnedTarget.App("com.example.app", "com.example.app.Main"),
                        PinnedTarget.Sidebar(PinnedTarget.Kind.Tool, "capture", 0),
                    ),
                sidebarEdgeOffsetDp = 12,
                sidebarHandleLengthDp = 72,
                sidebarHandleHoldMs = 520,
                sidebarInwardThresholdDp = 28,
                sidebarRowHeightDp = 60,
                sidebarPanelWidthDp = 180,
                sidebarMaxVisibleRows = 9,
                sidebarPanelAlpha = 64,
                sidebarContentAlpha = 80,
                sidebarSettleMs = 120,
                sidebarAnimMs = 240,
                sidebarSearchEntry = false,
                sidebarUsageSort = false,
                sidebarIconSizeDp = 48,
                sidebarSides = SideBarSides.Left,
                sidebarTapToLaunch = false,
                fanPauseInLandscape = true,
                fanPauseInGameMode = false,
                sidebarPauseInLandscape = true,
                sidebarPauseInGameMode = true,
                verboseLogEnabled = true,
                blacklistPackages = listOf("com.example.black", "com.example.dark"),
                zoomMaxWindowCount = 4,
                zoomExcludedPackages = listOf("com.example.game"),
                shadePercent = 35,
                autoCloseWindow = true,
                showSystemApps = true,
                radialKeepOpen = true,
            )

        val encoded = SettingsTransfer.encode(snapshot, OffsetDateTime.parse("2026-12-29T19:30:00+08:00"))
        val decoded = SettingsTransfer.decode(encoded)

        assertEquals(snapshot, decoded)
        assertTrue(encoded.contains("\"format\": \"hyperside-config\""))
        assertTrue(encoded.contains("\"version\": 1"))
        assertTrue(encoded.contains("\"triggerMode\": \"Fan\""))
        assertTrue(encoded.contains("\"sidebarSides\": \"Left\""))
    }

    @Test
    fun freshSnapshotRoundTripsToProductDefaults() {
        val snapshot = ModuleSettingsSnapshot()
        assertEquals(snapshot, SettingsTransfer.decode(SettingsTransfer.encode(snapshot)))
        // 出厂默认即截图里那套：仅侧边条、仅右侧、松手后点选。
        assertEquals(TriggerMode.SideBar, snapshot.triggerMode)
        assertEquals(SideBarSides.Right, snapshot.sidebarSides)
        assertTrue(snapshot.sidebarTapToLaunch)
        assertFalse(snapshot.sidebarPauseInLandscape)
        assertFalse(snapshot.sidebarPauseInGameMode)
    }

    @Test
    fun decodeRejectsBrokenOrForeignFiles() {
        assertThrows(IllegalArgumentException::class.java) { SettingsTransfer.decode("") }
        assertThrows(IllegalArgumentException::class.java) { SettingsTransfer.decode("not json") }
        assertThrows(IllegalArgumentException::class.java) { SettingsTransfer.decode("{}") }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsTransfer.decode("""{"format":"other-app","version":1,"settings":{}}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsTransfer.decode("""{"format":"hyperside-config","version":2,"settings":{}}""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            SettingsTransfer.decode("""{"format":"hyperside-config","version":0,"settings":{}}""")
        }
    }

    @Test
    fun decodeClampsOutOfRangeValuesAndDropsInvalidEntries() {
        val decoded =
            SettingsTransfer.decode(
                """
                {
                  "format": "hyperside-config",
                  "version": 1,
                  "settings": {
                    "triggerMode": "NoSuchMode",
                    "sidebarSides": "Middle",
                    "sidebarRowHeightDp": 999,
                    "sidebarMaxVisibleRows": 1,
                    "sidebarPanelWidthDp": 10,
                    "sidebarHandleLengthDp": 5000,
                    "sidebarPanelAlpha": -5,
                    "sidebarContentAlpha": 1,
                    "shadePercent": 400,
                    "zoomMaxWindowCount": 99,
                    "blacklistPackages": ["not a package", "com.example.ok"],
                    "zoomExcludedPackages": ["com.example.fine"],
                    "pinnedTargets": ["A|com.example.app/com.example.app.Main", "garbage"]
                  }
                }
                """.trimIndent(),
            )

        assertEquals(ModulePreferences.DEFAULT_TRIGGER_MODE, decoded.triggerMode)
        assertEquals(ModulePreferences.DEFAULT_SIDEBAR_SIDES, decoded.sidebarSides)
        assertEquals(ModulePreferences.MAX_SIDEBAR_ROW_HEIGHT_DP, decoded.sidebarRowHeightDp)
        assertEquals(ModulePreferences.MIN_SIDEBAR_MAX_VISIBLE_ROWS, decoded.sidebarMaxVisibleRows)
        assertEquals(ModulePreferences.MIN_SIDEBAR_PANEL_WIDTH_DP, decoded.sidebarPanelWidthDp)
        assertEquals(ModulePreferences.MAX_SIDEBAR_HANDLE_LENGTH_DP, decoded.sidebarHandleLengthDp)
        assertEquals(ModulePreferences.MIN_SIDEBAR_PANEL_ALPHA, decoded.sidebarPanelAlpha)
        assertEquals(ModulePreferences.MIN_SIDEBAR_CONTENT_ALPHA, decoded.sidebarContentAlpha)
        assertEquals(ModulePreferences.MAX_SHADE_PERCENT, decoded.shadePercent)
        assertEquals(ModulePreferences.MAX_ZOOM_MAX_WINDOW_COUNT, decoded.zoomMaxWindowCount)
        assertEquals(listOf("com.example.ok"), decoded.blacklistPackages)
        assertEquals(listOf("com.example.fine"), decoded.zoomExcludedPackages)
        assertEquals(listOf(PinnedTarget.App("com.example.app", "com.example.app.Main")), decoded.pinnedTargets)
        // 手改文件只补了 pinnedTargets、没写 pinsSaved：有条目就应当视为已保存。
        assertTrue(decoded.pinsSaved)
    }

    @Test
    fun decodeIgnoresUnknownFieldsAndFillsMissingOnesWithProductDefaults() {
        val decoded =
            SettingsTransfer.decode(
                """
                {
                  "format": "hyperside-config",
                  "version": 1,
                  "futureRoot": true,
                  "settings": {
                    "futureSetting": "ignored",
                    "sidebarPanelAlpha": 72
                  }
                }
                """.trimIndent(),
            )

        assertEquals(72, decoded.sidebarPanelAlpha)
        val defaults = ModuleSettingsSnapshot()
        assertEquals(defaults.copy(sidebarPanelAlpha = 72), decoded)
    }
}
