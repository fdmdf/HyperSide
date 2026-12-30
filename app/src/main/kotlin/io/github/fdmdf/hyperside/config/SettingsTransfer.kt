package io.github.fdmdf.hyperside.config

import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 配置导出 / 导入。
 *
 * 导出为一份可读的 JSON 文本，用于换机迁移或改坏配置后的恢复。文件头部带
 * [FORMAT] 与 [VERSION]：只接受本应用写出的文件，版本高于当前应用的直接拒绝，
 * 避免新版本字段被旧版本静默丢弃。
 *
 * 导入是**整体覆盖**：文件里缺少的字段退回产品默认值而不是当前值，这样旧版本导出的
 * 文件在新版本里也能按同一套默认值补齐；所有数值在 [ConfigSettings.toSnapshot] 里
 * 统一走夹取与校验，手改文件把滑条写成 99999 也不会把窗口算到屏幕外。
 */
internal object SettingsTransfer {
    const val FORMAT = "hyperside-config"
    const val VERSION = 1
    const val MIME_TYPE = "application/json"
    const val FILE_NAME_PREFIX = "HyperSide-config"

    private val json =
        Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

    fun encode(
        snapshot: ModuleSettingsSnapshot,
        exportedAt: OffsetDateTime = OffsetDateTime.now(),
    ): String =
        json.encodeToString(
            ConfigFile.serializer(),
            ConfigFile(
                exportedAt = exportedAt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                settings = ConfigSettings.from(snapshot),
            ),
        )

    /** 解析并校验一份导出文本；格式不符或 JSON 损坏时抛 [IllegalArgumentException]。 */
    fun decode(text: String): ModuleSettingsSnapshot {
        val file =
            try {
                json.decodeFromString(ConfigFile.serializer(), text)
            } catch (exception: RuntimeException) {
                throw IllegalArgumentException("not a HyperSide config file", exception)
            }
        require(file.format == FORMAT) { "unexpected format: ${file.format}" }
        require(file.version in 1..VERSION) { "unsupported version: ${file.version}" }
        return file.settings.toSnapshot()
    }
}

@Serializable
private data class ConfigFile(
    val format: String = SettingsTransfer.FORMAT,
    val version: Int = SettingsTransfer.VERSION,
    val exportedAt: String? = null,
    val settings: ConfigSettings,
)

/**
 * 导出文件里的设置字段，与 [ModuleSettingsSnapshot] 一一对应。
 *
 * 有意不复用快照本身：快照字段改名 / 调类型不应悄悄改变已经发给用户的导出文件格式。
 * 枚举存成名字（`SideBar` / `Right`）而不是内部序号，便于阅读与手工检查。
 */
@Serializable
private data class ConfigSettings(
    val enabled: Boolean = ModulePreferences.DEFAULT_ENABLED,
    val leftCornerEnabled: Boolean = ModulePreferences.DEFAULT_CORNER_ENABLED,
    val rightCornerEnabled: Boolean = ModulePreferences.DEFAULT_CORNER_ENABLED,
    val triggerMode: String = ModulePreferences.DEFAULT_TRIGGER_MODE.name,
    val cornerTriggerRangeDp: Int = ModulePreferences.DEFAULT_CORNER_TRIGGER_RANGE_DP,
    val radialHitRangeDp: Int = ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP,
    val radialIconSizeDp: Int = ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP,
    val pinsSaved: Boolean = false,
    val pinnedTargets: List<String> = emptyList(),
    val sidebarEdgeOffsetDp: Int = ModulePreferences.DEFAULT_SIDEBAR_EDGE_OFFSET_DP,
    val sidebarHandleLengthDp: Int = ModulePreferences.SIDEBAR_HANDLE_HEIGHT_DP,
    val sidebarHandleHoldMs: Int = ModulePreferences.DEFAULT_SIDEBAR_HANDLE_HOLD_MS,
    val sidebarInwardThresholdDp: Int = ModulePreferences.DEFAULT_SIDEBAR_INWARD_THRESHOLD_DP,
    val sidebarRowHeightDp: Int = ModulePreferences.SIDEBAR_ROW_HEIGHT_DP.toInt(),
    val sidebarPanelWidthDp: Int = ModulePreferences.SIDEBAR_PANEL_WIDTH_DP.toInt(),
    val sidebarMaxVisibleRows: Int = ModulePreferences.SIDEBAR_MAX_VISIBLE_ROWS,
    val sidebarPanelAlpha: Int = ModulePreferences.SIDEBAR_PANEL_ALPHA,
    val sidebarContentAlpha: Int = ModulePreferences.SIDEBAR_CONTENT_ALPHA,
    val sidebarSettleMs: Int = ModulePreferences.SIDEBAR_SETTLE_MS,
    val sidebarAnimMs: Int = ModulePreferences.SIDEBAR_ANIM_MS,
    val sidebarSearchEntry: Boolean = ModulePreferences.DEFAULT_SIDEBAR_SEARCH_ENTRY,
    val sidebarUsageSort: Boolean = ModulePreferences.DEFAULT_SIDEBAR_USAGE_SORT,
    val sidebarIconSizeDp: Int = ModulePreferences.SIDEBAR_ICON_SIZE_DP,
    val sidebarSides: String = ModulePreferences.DEFAULT_SIDEBAR_SIDES.name,
    val sidebarTapToLaunch: Boolean = ModulePreferences.DEFAULT_SIDEBAR_TAP_TO_LAUNCH,
    val fanPauseInLandscape: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_LANDSCAPE,
    val fanPauseInGameMode: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_GAME_MODE,
    val sidebarPauseInLandscape: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_LANDSCAPE,
    val sidebarPauseInGameMode: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_GAME_MODE,
    val verboseLogEnabled: Boolean = ModulePreferences.DEFAULT_VERBOSE_LOG,
    val blacklistPackages: List<String> = emptyList(),
    val zoomMaxWindowCount: Int = ModulePreferences.DEFAULT_ZOOM_MAX_WINDOW_COUNT,
    val zoomExcludedPackages: List<String> = emptyList(),
    val shadePercent: Int = ModulePreferences.DEFAULT_SHADE_PERCENT,
    val autoCloseWindow: Boolean = ModulePreferences.DEFAULT_AUTO_CLOSE_WINDOW,
    val showSystemApps: Boolean = ModulePreferences.DEFAULT_SHOW_SYSTEM_APPS,
    val radialKeepOpen: Boolean = ModulePreferences.DEFAULT_RADIAL_KEEP_OPEN,
) {
    fun toSnapshot(): ModuleSettingsSnapshot {
        val pins = PinnedTargetCodec.decodeList(pinnedTargets.joinToString("\n"))
        val bothCornersDisabled = !leftCornerEnabled && !rightCornerEnabled
        return ModuleSettingsSnapshot(
            enabled = enabled,
            leftCornerEnabled = if (bothCornersDisabled) true else leftCornerEnabled,
            rightCornerEnabled = if (bothCornersDisabled) true else rightCornerEnabled,
            triggerMode =
                TriggerMode.entries.firstOrNull { it.name == triggerMode }
                    ?: ModulePreferences.DEFAULT_TRIGGER_MODE,
            cornerTriggerRangeDp =
                ModulePreferences.coerceCornerTriggerRangeDp(cornerTriggerRangeDp),
            radialHitRangeDp =
                ModulePreferences.coerceRadialHitRangeDp(radialHitRangeDp),
            radialIconSizeDp =
                ModulePreferences.coerceRadialIconSizeDp(radialIconSizeDp),
            pinsSaved = pinsSaved || pins.isNotEmpty(),
            pinnedTargets = pins,
            sidebarEdgeOffsetDp =
                ModulePreferences.coerceSidebarEdgeOffsetDp(sidebarEdgeOffsetDp),
            sidebarHandleLengthDp =
                ModulePreferences.coerceSidebarHandleLengthDp(sidebarHandleLengthDp),
            sidebarHandleHoldMs =
                ModulePreferences.coerceSidebarHandleHoldMs(sidebarHandleHoldMs),
            sidebarInwardThresholdDp =
                ModulePreferences.coerceSidebarInwardThresholdDp(sidebarInwardThresholdDp),
            sidebarRowHeightDp =
                ModulePreferences.coerceSidebarRowHeightDp(sidebarRowHeightDp),
            sidebarPanelWidthDp =
                ModulePreferences.coerceSidebarPanelWidthDp(sidebarPanelWidthDp),
            sidebarMaxVisibleRows =
                ModulePreferences.coerceSidebarMaxVisibleRows(sidebarMaxVisibleRows),
            sidebarPanelAlpha =
                ModulePreferences.coerceSidebarPanelAlpha(sidebarPanelAlpha),
            sidebarContentAlpha =
                ModulePreferences.coerceSidebarContentAlpha(sidebarContentAlpha),
            sidebarSettleMs =
                ModulePreferences.coerceSidebarSettleMs(sidebarSettleMs),
            sidebarAnimMs =
                ModulePreferences.coerceSidebarAnimMs(sidebarAnimMs),
            sidebarSearchEntry = sidebarSearchEntry,
            sidebarUsageSort = sidebarUsageSort,
            sidebarIconSizeDp =
                ModulePreferences.coerceSidebarIconSizeDp(sidebarIconSizeDp),
            sidebarSides =
                SideBarSides.entries.firstOrNull { it.name == sidebarSides }
                    ?: ModulePreferences.DEFAULT_SIDEBAR_SIDES,
            sidebarTapToLaunch = sidebarTapToLaunch,
            fanPauseInLandscape = fanPauseInLandscape,
            fanPauseInGameMode = fanPauseInGameMode,
            sidebarPauseInLandscape = sidebarPauseInLandscape,
            sidebarPauseInGameMode = sidebarPauseInGameMode,
            verboseLogEnabled = verboseLogEnabled,
            blacklistPackages =
                ModulePreferences.decodePackages(blacklistPackages.joinToString("\n")),
            zoomMaxWindowCount =
                ModulePreferences.coerceZoomMaxWindowCount(zoomMaxWindowCount),
            zoomExcludedPackages =
                ModulePreferences.decodePackages(zoomExcludedPackages.joinToString("\n")),
            shadePercent = ModulePreferences.coerceShadePercent(shadePercent),
            autoCloseWindow = autoCloseWindow,
            showSystemApps = showSystemApps,
            radialKeepOpen = radialKeepOpen,
        )
    }

    companion object {
        fun from(snapshot: ModuleSettingsSnapshot): ConfigSettings =
            ConfigSettings(
                enabled = snapshot.enabled,
                leftCornerEnabled = snapshot.leftCornerEnabled,
                rightCornerEnabled = snapshot.rightCornerEnabled,
                triggerMode = snapshot.triggerMode.name,
                cornerTriggerRangeDp = snapshot.cornerTriggerRangeDp,
                radialHitRangeDp = snapshot.radialHitRangeDp,
                radialIconSizeDp = snapshot.radialIconSizeDp,
                pinsSaved = snapshot.pinsSaved,
                pinnedTargets =
                    PinnedTargetCodec.normalize(snapshot.pinnedTargets).map(PinnedTargetCodec::encode),
                sidebarEdgeOffsetDp = snapshot.sidebarEdgeOffsetDp,
                sidebarHandleLengthDp = snapshot.sidebarHandleLengthDp,
                sidebarHandleHoldMs = snapshot.sidebarHandleHoldMs,
                sidebarInwardThresholdDp = snapshot.sidebarInwardThresholdDp,
                sidebarRowHeightDp = snapshot.sidebarRowHeightDp,
                sidebarPanelWidthDp = snapshot.sidebarPanelWidthDp,
                sidebarMaxVisibleRows = snapshot.sidebarMaxVisibleRows,
                sidebarPanelAlpha = snapshot.sidebarPanelAlpha,
                sidebarContentAlpha = snapshot.sidebarContentAlpha,
                sidebarSettleMs = snapshot.sidebarSettleMs,
                sidebarAnimMs = snapshot.sidebarAnimMs,
                sidebarSearchEntry = snapshot.sidebarSearchEntry,
                sidebarUsageSort = snapshot.sidebarUsageSort,
                sidebarIconSizeDp = snapshot.sidebarIconSizeDp,
                sidebarSides = snapshot.sidebarSides.name,
                sidebarTapToLaunch = snapshot.sidebarTapToLaunch,
                fanPauseInLandscape = snapshot.fanPauseInLandscape,
                fanPauseInGameMode = snapshot.fanPauseInGameMode,
                sidebarPauseInLandscape = snapshot.sidebarPauseInLandscape,
                sidebarPauseInGameMode = snapshot.sidebarPauseInGameMode,
                verboseLogEnabled = snapshot.verboseLogEnabled,
                blacklistPackages = snapshot.blacklistPackages,
                zoomMaxWindowCount = snapshot.zoomMaxWindowCount,
                zoomExcludedPackages = snapshot.zoomExcludedPackages,
                shadePercent = snapshot.shadePercent,
                autoCloseWindow = snapshot.autoCloseWindow,
                showSystemApps = snapshot.showSystemApps,
                radialKeepOpen = snapshot.radialKeepOpen,
            )
    }
}
