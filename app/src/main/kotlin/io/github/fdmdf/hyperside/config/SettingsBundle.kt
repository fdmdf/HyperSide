package io.github.fdmdf.hyperside.config

import android.os.Bundle

/**
 * 把整份设置快照塞进广播。
 *
 * 为什么需要它：设置进程写的是 Xposed 的 remote preferences，而 system_server 侧
 * 拿到的是一个带内存缓存的 SharedPreferences 实现——不 `reload()` 就读不到新值。
 * 早先的同步只推了「固定项 / 总开关」三个字段，其余（呼出方式、侧边条参数……）
 * 全指望 hook 侧自己 reload；一旦那个 reload 反射失败，设置就永远停在旧快照，
 * 表现为"改了呼出样式侧边条还在""贴边距离调了没反应"。
 *
 * 现在广播直接带全量，接收方 `override()` 即可，不再依赖任何 reload 行为；
 * [ProcessConfiguration.forceReload] 只作为兜底保留。
 */
internal object SettingsBundle {
    private const val KEY_PREFIX = "s."

    fun write(settings: ModuleSettingsSnapshot): Bundle =
        Bundle().apply {
            putBoolean(KEY_PREFIX + "enabled", settings.enabled)
            putBoolean(KEY_PREFIX + "left", settings.leftCornerEnabled)
            putBoolean(KEY_PREFIX + "right", settings.rightCornerEnabled)
            putInt(KEY_PREFIX + "triggerMode", settings.triggerMode.storedValue)
            putInt(KEY_PREFIX + "cornerRange", settings.cornerTriggerRangeDp)
            putInt(KEY_PREFIX + "hitRange", settings.radialHitRangeDp)
            putInt(KEY_PREFIX + "iconSize", settings.radialIconSizeDp)
            putBoolean(KEY_PREFIX + "pinsSaved", settings.pinsSaved)
            putString(
                KEY_PREFIX + "pins",
                PinnedTargetCodec.encodeList(settings.pinnedTargets),
            )
            putInt(KEY_PREFIX + "edgeOffset", settings.sidebarEdgeOffsetDp)
            putInt(KEY_PREFIX + "handleLength", settings.sidebarHandleLengthDp)
            putInt(KEY_PREFIX + "handleHold", settings.sidebarHandleHoldMs)
            putInt(KEY_PREFIX + "inward", settings.sidebarInwardThresholdDp)
            putInt(KEY_PREFIX + "rowHeight", settings.sidebarRowHeightDp)
            putInt(KEY_PREFIX + "panelWidth", settings.sidebarPanelWidthDp)
            putInt(KEY_PREFIX + "maxRows", settings.sidebarMaxVisibleRows)
            putInt(KEY_PREFIX + "panelAlpha", settings.sidebarPanelAlpha)
            putInt(KEY_PREFIX + "contentAlpha", settings.sidebarContentAlpha)
            putInt(KEY_PREFIX + "settleMs", settings.sidebarSettleMs)
            putInt(KEY_PREFIX + "animMs", settings.sidebarAnimMs)
            putBoolean(KEY_PREFIX + "searchEntry", settings.sidebarSearchEntry)
            putBoolean(KEY_PREFIX + "usageSort", settings.sidebarUsageSort)
            putInt(KEY_PREFIX + "sidebarIconSize", settings.sidebarIconSizeDp)
            putInt(KEY_PREFIX + "sides", settings.sidebarSides.storedValue)
            putBoolean(KEY_PREFIX + "tapToLaunch", settings.sidebarTapToLaunch)
            putBoolean(KEY_PREFIX + "fanPauseLandscape", settings.fanPauseInLandscape)
            putBoolean(KEY_PREFIX + "fanPauseGame", settings.fanPauseInGameMode)
            putBoolean(KEY_PREFIX + "sidebarPauseLandscape", settings.sidebarPauseInLandscape)
            putBoolean(KEY_PREFIX + "sidebarPauseGame", settings.sidebarPauseInGameMode)
            putBoolean(KEY_PREFIX + "verbose", settings.verboseLogEnabled)
            putString(
                KEY_PREFIX + "blacklist",
                settings.blacklistPackages.joinToString("\n"),
            )
            putInt(KEY_PREFIX + "zoomMaxCount", settings.zoomMaxWindowCount)
            putString(
                KEY_PREFIX + "zoomExcluded",
                settings.zoomExcludedPackages.joinToString("\n"),
            )
            putInt(KEY_PREFIX + "shade", settings.shadePercent)
            putBoolean(KEY_PREFIX + "autoClose", settings.autoCloseWindow)
            putBoolean(KEY_PREFIX + "showSystemApps", settings.showSystemApps)
            putBoolean(KEY_PREFIX + "radialKeepOpen", settings.radialKeepOpen)
        }

    /**
     * 读回快照。缺 key 时一律退回 [fallback] 的同名字段，而不是构造函数的默认值：
     * 这样即使广播来自一个字段较少的旧版本，也不会把用户已设好的项悄悄改回默认。
     */
    fun read(bundle: Bundle, fallback: ModuleSettingsSnapshot): ModuleSettingsSnapshot =
        ModuleSettingsSnapshot(
            enabled = bundle.getBoolean(KEY_PREFIX + "enabled", fallback.enabled),
            leftCornerEnabled =
                bundle.getBoolean(KEY_PREFIX + "left", fallback.leftCornerEnabled),
            rightCornerEnabled =
                bundle.getBoolean(KEY_PREFIX + "right", fallback.rightCornerEnabled),
            triggerMode =
                TriggerMode.fromStoredValue(
                    bundle.getInt(
                        KEY_PREFIX + "triggerMode",
                        fallback.triggerMode.storedValue,
                    ),
                ),
            cornerTriggerRangeDp =
                ModulePreferences.coerceCornerTriggerRangeDp(
                    bundle.getInt(KEY_PREFIX + "cornerRange", fallback.cornerTriggerRangeDp),
                ),
            radialHitRangeDp =
                ModulePreferences.coerceRadialHitRangeDp(
                    bundle.getInt(KEY_PREFIX + "hitRange", fallback.radialHitRangeDp),
                ),
            radialIconSizeDp =
                ModulePreferences.coerceRadialIconSizeDp(
                    bundle.getInt(KEY_PREFIX + "iconSize", fallback.radialIconSizeDp),
                ),
            pinsSaved = bundle.getBoolean(KEY_PREFIX + "pinsSaved", fallback.pinsSaved),
            pinnedTargets =
                bundle
                    .getString(KEY_PREFIX + "pins")
                    ?.let(PinnedTargetCodec::decodeList)
                    ?: fallback.pinnedTargets,
            sidebarEdgeOffsetDp =
                ModulePreferences.coerceSidebarEdgeOffsetDp(
                    bundle.getInt(KEY_PREFIX + "edgeOffset", fallback.sidebarEdgeOffsetDp),
                ),
            sidebarHandleLengthDp =
                ModulePreferences.coerceSidebarHandleLengthDp(
                    bundle.getInt(
                        KEY_PREFIX + "handleLength",
                        fallback.sidebarHandleLengthDp,
                    ),
                ),
            sidebarHandleHoldMs =
                ModulePreferences.coerceSidebarHandleHoldMs(
                    bundle.getInt(KEY_PREFIX + "handleHold", fallback.sidebarHandleHoldMs),
                ),
            sidebarInwardThresholdDp =
                ModulePreferences.coerceSidebarInwardThresholdDp(
                    bundle.getInt(KEY_PREFIX + "inward", fallback.sidebarInwardThresholdDp),
                ),
            sidebarRowHeightDp =
                ModulePreferences.coerceSidebarRowHeightDp(
                    bundle.getInt(KEY_PREFIX + "rowHeight", fallback.sidebarRowHeightDp),
                ),
            sidebarPanelWidthDp =
                ModulePreferences.coerceSidebarPanelWidthDp(
                    bundle.getInt(KEY_PREFIX + "panelWidth", fallback.sidebarPanelWidthDp),
                ),
            sidebarMaxVisibleRows =
                ModulePreferences.coerceSidebarMaxVisibleRows(
                    bundle.getInt(KEY_PREFIX + "maxRows", fallback.sidebarMaxVisibleRows),
                ),
            sidebarPanelAlpha =
                ModulePreferences.coerceSidebarPanelAlpha(
                    bundle.getInt(KEY_PREFIX + "panelAlpha", fallback.sidebarPanelAlpha),
                ),
            sidebarContentAlpha =
                ModulePreferences.coerceSidebarContentAlpha(
                    bundle.getInt(KEY_PREFIX + "contentAlpha", fallback.sidebarContentAlpha),
                ),
            sidebarSettleMs =
                ModulePreferences.coerceSidebarSettleMs(
                    bundle.getInt(KEY_PREFIX + "settleMs", fallback.sidebarSettleMs),
                ),
            sidebarAnimMs =
                ModulePreferences.coerceSidebarAnimMs(
                    bundle.getInt(KEY_PREFIX + "animMs", fallback.sidebarAnimMs),
                ),
            sidebarSearchEntry =
                bundle.getBoolean(KEY_PREFIX + "searchEntry", fallback.sidebarSearchEntry),
            sidebarUsageSort =
                bundle.getBoolean(KEY_PREFIX + "usageSort", fallback.sidebarUsageSort),
            sidebarIconSizeDp =
                ModulePreferences.coerceSidebarIconSizeDp(
                    bundle.getInt(
                        KEY_PREFIX + "sidebarIconSize",
                        fallback.sidebarIconSizeDp,
                    ),
                ),
            sidebarSides =
                SideBarSides.fromStoredValue(
                    bundle.getInt(KEY_PREFIX + "sides", fallback.sidebarSides.storedValue),
                ),
            sidebarTapToLaunch =
                bundle.getBoolean(KEY_PREFIX + "tapToLaunch", fallback.sidebarTapToLaunch),
            fanPauseInLandscape =
                bundle.getBoolean(
                    KEY_PREFIX + "fanPauseLandscape",
                    fallback.fanPauseInLandscape,
                ),
            fanPauseInGameMode =
                bundle.getBoolean(KEY_PREFIX + "fanPauseGame", fallback.fanPauseInGameMode),
            sidebarPauseInLandscape =
                bundle.getBoolean(
                    KEY_PREFIX + "sidebarPauseLandscape",
                    fallback.sidebarPauseInLandscape,
                ),
            sidebarPauseInGameMode =
                bundle.getBoolean(
                    KEY_PREFIX + "sidebarPauseGame",
                    fallback.sidebarPauseInGameMode,
                ),
            verboseLogEnabled =
                bundle.getBoolean(KEY_PREFIX + "verbose", fallback.verboseLogEnabled),
            blacklistPackages =
                bundle.getString(KEY_PREFIX + "blacklist")?.let { ModulePreferences.decodePackages(it) }
                    ?: fallback.blacklistPackages,
            zoomMaxWindowCount =
                ModulePreferences.coerceZoomMaxWindowCount(
                    bundle.getInt(KEY_PREFIX + "zoomMaxCount", fallback.zoomMaxWindowCount),
                ),
            zoomExcludedPackages =
                bundle.getString(KEY_PREFIX + "zoomExcluded")
                    ?.let { ModulePreferences.decodePackages(it) }
                    ?: fallback.zoomExcludedPackages,
            shadePercent =
                ModulePreferences.coerceShadePercent(
                    bundle.getInt(KEY_PREFIX + "shade", fallback.shadePercent),
                ),
            autoCloseWindow =
                bundle.getBoolean(KEY_PREFIX + "autoClose", fallback.autoCloseWindow),
            showSystemApps =
                bundle.getBoolean(KEY_PREFIX + "showSystemApps", fallback.showSystemApps),
            radialKeepOpen =
                bundle.getBoolean(KEY_PREFIX + "radialKeepOpen", fallback.radialKeepOpen),
        )
}
