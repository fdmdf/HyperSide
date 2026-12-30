package io.github.fdmdf.hyperside.config

import android.content.SharedPreferences

internal data class ModuleSettingsSnapshot(
    val enabled: Boolean = ModulePreferences.DEFAULT_ENABLED,
    val leftCornerEnabled: Boolean = ModulePreferences.DEFAULT_CORNER_ENABLED,
    val rightCornerEnabled: Boolean = ModulePreferences.DEFAULT_CORNER_ENABLED,
    /** 呼出方式：扇形 / 侧边条 / 两者。 */
    val triggerMode: TriggerMode = ModulePreferences.DEFAULT_TRIGGER_MODE,
    val cornerTriggerRangeDp: Int = ModulePreferences.DEFAULT_CORNER_TRIGGER_RANGE_DP,
    val radialHitRangeDp: Int = ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP,
    /** 扇形图标基准直径（dp）：应用图标、「更多」圆盘与面板图标都按它缩放。 */
    val radialIconSizeDp: Int = ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP,
    val pinsSaved: Boolean = false,
    val pinnedTargets: List<PinnedTarget> = emptyList(),
    /**
     * 侧边条的可调参数：贴边距离、把手长度、长按时长、内拖阈值、行高、列表宽度、一屏行数。
     *
     * 全部随配置同步到 system_server：把手与列表都画在那边，只有这里能改。
     * 取值一律读时夹取，避免旧配置或手工改文件把窗口算到屏幕外。
     */
    val sidebarEdgeOffsetDp: Int = ModulePreferences.DEFAULT_SIDEBAR_EDGE_OFFSET_DP,
    val sidebarHandleLengthDp: Int = ModulePreferences.SIDEBAR_HANDLE_HEIGHT_DP,
    val sidebarHandleHoldMs: Int = ModulePreferences.DEFAULT_SIDEBAR_HANDLE_HOLD_MS,
    val sidebarInwardThresholdDp: Int = ModulePreferences.DEFAULT_SIDEBAR_INWARD_THRESHOLD_DP,
    val sidebarRowHeightDp: Int = ModulePreferences.SIDEBAR_ROW_HEIGHT_DP.toInt(),
    val sidebarPanelWidthDp: Int = ModulePreferences.SIDEBAR_PANEL_WIDTH_DP.toInt(),
    val sidebarMaxVisibleRows: Int = ModulePreferences.SIDEBAR_MAX_VISIBLE_ROWS,
    /**
     * 列表背景不透明度（0–100）。
     *
     * 0 = 面板底与描边完全透明，只剩图标和文字悬在内容上；100 = 完全不透明。
     * 调低时文字会自动加一层反色阴影，避免贴在浅色/深色壁纸上读不清。
     */
    val sidebarPanelAlpha: Int = ModulePreferences.SIDEBAR_PANEL_ALPHA,
    /**
     * 整条侧边栏的不透明度（10–100），管图标、文字、滚动条与面板合起来的那一层。
     *
     * 与 [sidebarPanelAlpha] 相乘：前者决定"板子有多实"，后者决定"这一整块有多实"。
     */
    val sidebarContentAlpha: Int = ModulePreferences.SIDEBAR_CONTENT_ALPHA,
    /**
     * 抬手保护（毫秒）：拉出后短于该时长就抬手，只把列表留在屏上，不启动任何应用。
     *
     * 0 = 关闭。列表没有进入动画，画出即到位，所以这条时间窗是"蹭一下"和
     * "看清了再松手"之间唯一的区分依据。
     */
    val sidebarSettleMs: Int = ModulePreferences.SIDEBAR_SETTLE_MS,
    /** 面板弹出 / 收起的时长（毫秒）；开关共用同一个值。 */
    val sidebarAnimMs: Int = ModulePreferences.SIDEBAR_ANIM_MS,
    /** 列表首行是否显示搜索入口。 */
    val sidebarSearchEntry: Boolean = ModulePreferences.DEFAULT_SIDEBAR_SEARCH_ENTRY,
    /** 置顶项之后的排序方式：true = 按使用频率，false = 按名称。 */
    val sidebarUsageSort: Boolean = ModulePreferences.DEFAULT_SIDEBAR_USAGE_SORT,
    /** 列表图标直径（dp），与扇形的「图标大小」独立。 */
    val sidebarIconSizeDp: Int = ModulePreferences.SIDEBAR_ICON_SIZE_DP,
    /** 侧边条出现在哪一侧；独立于扇形的「触发位置」。 */
    val sidebarSides: SideBarSides = ModulePreferences.DEFAULT_SIDEBAR_SIDES,
    /**
     * 侧边条「松手后点选」：拉出列表后不因为滑到某一项就启动，必须松手再点。
     *
     * 默认开启（[ModulePreferences.DEFAULT_SIDEBAR_TAP_TO_LAUNCH]）：拉出后先看清列表再点，
     * 减少滑过时误启动。
     */
    val sidebarTapToLaunch: Boolean = ModulePreferences.DEFAULT_SIDEBAR_TAP_TO_LAUNCH,
    /** 扇形：横屏时屏蔽（不再响应底角斜滑）。 */
    val fanPauseInLandscape: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_LANDSCAPE,
    /** 扇形：游戏模式下屏蔽。 */
    val fanPauseInGameMode: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_GAME_MODE,
    /**
     * 侧边条：横屏时屏蔽。
     *
     * 与扇形分开：横屏下扇形通常仍然可用（横屏游戏/视频里斜滑很顺手），
     * 而侧边条把手在横屏时会横挂在屏幕侧边、挡住内容，多数人希望它消失。
     * 屏蔽的含义是**连把手一起撤掉**，不只是不响应触摸。
     */
    val sidebarPauseInLandscape: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_LANDSCAPE,
    /** 侧边条：游戏模式下屏蔽。 */
    val sidebarPauseInGameMode: Boolean = ModulePreferences.DEFAULT_PAUSE_IN_GAME_MODE,
    val verboseLogEnabled: Boolean = ModulePreferences.DEFAULT_VERBOSE_LOG,
    /** 这些应用在前台时不触发扇形菜单。 */
    val blacklistPackages: List<String> = emptyList(),
    /** 小窗扩展·数量上限：系统允许的最大小窗数至少要达到该值。 */
    val zoomMaxWindowCount: Int = ModulePreferences.DEFAULT_ZOOM_MAX_WINDOW_COUNT,
    /**
     * 禁用浮窗：这些应用不会被以任何形式的自由浮窗打开，作为目标、发起方或前台都算。
     *
     * 与 [blacklistPackages] 分开存：那份是「暂停模块增强」，这份只关启动改写。
     */
    val zoomExcludedPackages: List<String> = emptyList(),
    /** 黑色遮罩浓度（百分比），0 为完全透明。 */
    val shadePercent: Int = ModulePreferences.DEFAULT_SHADE_PERCENT,
    val autoCloseWindow: Boolean = ModulePreferences.DEFAULT_AUTO_CLOSE_WINDOW,
    /** 应用选择列表是否列出系统应用（本机生效，不影响 Hook 判定）。 */
    val showSystemApps: Boolean = ModulePreferences.DEFAULT_SHOW_SYSTEM_APPS,
    /** 扇形呼出后未选择任何条目时保持显示，不自动收起。 */
    val radialKeepOpen: Boolean = ModulePreferences.DEFAULT_RADIAL_KEEP_OPEN,
) {

    /** 扇形呼出是否生效（总开关 + 呼出方式 + 至少一侧开启）。 */
    val fanActive: Boolean
        get() =
            enabled &&
                triggerMode.fanActive &&
                (leftCornerEnabled || rightCornerEnabled)

    /**
     * 侧边条是否生效：总开关 + 呼出方式包含侧边条 + 至少一侧要显示。
     *
     * 左右不再借用扇形的「触发位置」：那会让"仅左侧扇形 + 仅右侧把手"无法表达，
     * 也会让用户改扇形的位置时莫名把把手挪走。见 [sidebarSides]。
     */
    val sideBarActive: Boolean
        get() =
            enabled &&
                triggerMode.sideBarActive &&
                (sidebarSides.left || sidebarSides.right)

    /** 左侧是否要出把手：呼出方式与侧边条左右设置同时成立。 */
    val sideBarLeft: Boolean get() = sideBarActive && sidebarSides.left

    /** 右侧是否要出把手。 */
    val sideBarRight: Boolean get() = sideBarActive && sidebarSides.right

    val zoomMaxWindowCountEffective: Int
        get() = ModulePreferences.coerceZoomMaxWindowCount(zoomMaxWindowCount)

    fun isBlacklisted(packageName: String?): Boolean =
        packageName != null && blacklistPackages.any { it == packageName }

    /** 该应用在前台时是否等同关闭小窗跳转。 */
    fun isZoomLaunchExcluded(packageName: String?): Boolean =
        packageName != null && zoomExcludedPackages.any { it == packageName }

    /**
     * 扇形是否被环境屏蔽（横屏 / 游戏模式）。
     *
     * 只影响扇形：侧边条有自己的一对开关，见 [sidebarPausedByEnvironment]。
     */
    fun fanPausedByEnvironment(landscape: Boolean, gameMode: Boolean): Boolean =
        (fanPauseInLandscape && landscape) || (fanPauseInGameMode && gameMode)

    /**
     * 侧边条是否被环境屏蔽。
     *
     * 命中时宿主要把把手窗口整个移除，而不是留着不响应——横屏下一条 64dp 的把手
     * 横挂在屏幕边上是很显眼的干扰。
     */
    fun sidebarPausedByEnvironment(landscape: Boolean, gameMode: Boolean): Boolean =
        (sidebarPauseInLandscape && landscape) || (sidebarPauseInGameMode && gameMode)

    fun writeTo(editor: SharedPreferences.Editor): SharedPreferences.Editor {
        editor
            .putBoolean(ModulePreferences.KEY_MODULE_ENABLED, enabled)
            .putInt(ModulePreferences.KEY_TRIGGER_MODE, triggerMode.storedValue)
            .putBoolean(ModulePreferences.KEY_LEFT_CORNER_ENABLED, leftCornerEnabled)
            .putBoolean(ModulePreferences.KEY_RIGHT_CORNER_ENABLED, rightCornerEnabled)
            .putBoolean(ModulePreferences.KEY_SIDEBAR_TAP_TO_LAUNCH, sidebarTapToLaunch)
            .putBoolean(ModulePreferences.KEY_FAN_PAUSE_IN_LANDSCAPE, fanPauseInLandscape)
            .putBoolean(ModulePreferences.KEY_FAN_PAUSE_IN_GAME_MODE, fanPauseInGameMode)
            .putBoolean(
                ModulePreferences.KEY_SIDEBAR_PAUSE_IN_LANDSCAPE,
                sidebarPauseInLandscape,
            )
            .putBoolean(ModulePreferences.KEY_SIDEBAR_PAUSE_IN_GAME_MODE, sidebarPauseInGameMode)
            // 旧的全局开关只用于迁移：新键已经写全，留着它会让下次读取又按旧值覆盖。
            .remove(ModulePreferences.LEGACY_KEY_PAUSE_IN_LANDSCAPE)
            .remove(ModulePreferences.LEGACY_KEY_PAUSE_IN_GAME_MODE)
            .putBoolean(ModulePreferences.KEY_VERBOSE_LOG, verboseLogEnabled)
            .putInt(
                ModulePreferences.KEY_ZOOM_MAX_WINDOW_COUNT,
                ModulePreferences.coerceZoomMaxWindowCount(zoomMaxWindowCount),
            )
            .putBoolean(ModulePreferences.KEY_AUTO_CLOSE_WINDOW, autoCloseWindow)
            .putBoolean(ModulePreferences.KEY_SHOW_SYSTEM_APPS, showSystemApps)
            .putBoolean(ModulePreferences.KEY_RADIAL_KEEP_OPEN, radialKeepOpen)
            .putString(
                ModulePreferences.KEY_BLACKLIST_PACKAGES,
                blacklistPackages.joinToString("\n"),
            )
            .putString(
                ModulePreferences.KEY_ZOOM_EXCLUDED_PACKAGES,
                zoomExcludedPackages.joinToString("\n"),
            )
            .putInt(
                ModulePreferences.KEY_CORNER_TRIGGER_RANGE_DP,
                ModulePreferences.coerceCornerTriggerRangeDp(cornerTriggerRangeDp),
            )
            .putInt(
                ModulePreferences.KEY_RADIAL_HIT_RANGE_DP,
                ModulePreferences.coerceRadialHitRangeDp(radialHitRangeDp),
            )
            .putInt(
                ModulePreferences.KEY_SHADE_PERCENT,
                ModulePreferences.coerceShadePercent(shadePercent),
            )
            .putInt(
                ModulePreferences.KEY_RADIAL_ICON_SIZE_DP,
                ModulePreferences.coerceRadialIconSizeDp(radialIconSizeDp),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_EDGE_OFFSET_DP,
                ModulePreferences.coerceSidebarEdgeOffsetDp(sidebarEdgeOffsetDp),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_HANDLE_LENGTH_DP,
                ModulePreferences.coerceSidebarHandleLengthDp(sidebarHandleLengthDp),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_HANDLE_HOLD_MS,
                ModulePreferences.coerceSidebarHandleHoldMs(sidebarHandleHoldMs),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_INWARD_THRESHOLD_DP,
                ModulePreferences.coerceSidebarInwardThresholdDp(sidebarInwardThresholdDp),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_ROW_HEIGHT_DP,
                ModulePreferences.coerceSidebarRowHeightDp(sidebarRowHeightDp),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_PANEL_WIDTH_DP,
                ModulePreferences.coerceSidebarPanelWidthDp(sidebarPanelWidthDp),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_MAX_VISIBLE_ROWS,
                ModulePreferences.coerceSidebarMaxVisibleRows(sidebarMaxVisibleRows),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_PANEL_ALPHA,
                ModulePreferences.coerceSidebarPanelAlpha(sidebarPanelAlpha),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_CONTENT_ALPHA,
                ModulePreferences.coerceSidebarContentAlpha(sidebarContentAlpha),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_SETTLE_MS,
                ModulePreferences.coerceSidebarSettleMs(sidebarSettleMs),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_ANIM_MS,
                ModulePreferences.coerceSidebarAnimMs(sidebarAnimMs),
            )
            .putBoolean(ModulePreferences.KEY_SIDEBAR_SEARCH_ENTRY, sidebarSearchEntry)
            .putBoolean(ModulePreferences.KEY_SIDEBAR_USAGE_SORT, sidebarUsageSort)
            .putInt(
                ModulePreferences.KEY_SIDEBAR_ICON_SIZE_DP,
                ModulePreferences.coerceSidebarIconSizeDp(sidebarIconSizeDp),
            )
            .putInt(
                ModulePreferences.KEY_SIDEBAR_SIDES,
                sidebarSides.storedValue,
            )
        if (pinsSaved) {
            editor.putString(
                ModulePreferences.KEY_PINNED_TARGETS,
                PinnedTargetCodec.encodeList(pinnedTargets),
            )
        } else {
            editor.remove(ModulePreferences.KEY_PINNED_TARGETS)
        }
        editor.remove(ModulePreferences.KEY_CORNER_PINS)
        return editor
    }

    companion object {
        fun readFrom(preferences: SharedPreferences): ModuleSettingsSnapshot {
            val enabled =
                preferences.getBoolean(
                    ModulePreferences.KEY_MODULE_ENABLED,
                    ModulePreferences.DEFAULT_ENABLED,
                )
            val leftEnabled =
                preferences.getBoolean(
                    ModulePreferences.KEY_LEFT_CORNER_ENABLED,
                    ModulePreferences.DEFAULT_CORNER_ENABLED,
                )
            val rightEnabled =
                preferences.getBoolean(
                    ModulePreferences.KEY_RIGHT_CORNER_ENABLED,
                    ModulePreferences.DEFAULT_CORNER_ENABLED,
                )
            val cornerTriggerRangeDp =
                ModulePreferences.coerceCornerTriggerRangeDp(
                    preferences.getInt(
                        ModulePreferences.KEY_CORNER_TRIGGER_RANGE_DP,
                        ModulePreferences.DEFAULT_CORNER_TRIGGER_RANGE_DP,
                    ),
                )
            val radialHitRangeDp =
                ModulePreferences.coerceRadialHitRangeDp(
                    preferences.getInt(
                        ModulePreferences.KEY_RADIAL_HIT_RANGE_DP,
                        ModulePreferences.DEFAULT_RADIAL_HIT_RANGE_DP,
                    ),
                )
            val hasTargets = preferences.contains(ModulePreferences.KEY_PINNED_TARGETS)
            val pinsSaved = hasTargets || preferences.contains(ModulePreferences.KEY_CORNER_PINS)
            val pins = if (hasTargets) {
                PinnedTargetCodec.decodeList(preferences.getString(ModulePreferences.KEY_PINNED_TARGETS, "").orEmpty())
            } else {
                PinnedTargetCodec.decodeLegacy(preferences.getString(ModulePreferences.KEY_CORNER_PINS, "").orEmpty())
            }
            val triggerMode =
                TriggerMode.fromStoredValue(
                    preferences.getInt(
                        ModulePreferences.KEY_TRIGGER_MODE,
                        ModulePreferences.DEFAULT_TRIGGER_MODE.storedValue,
                    ),
                )
            val bothCornersDisabled = !leftEnabled && !rightEnabled
            // 3.5.0 把一对全局屏蔽拆成扇形 / 侧边条各一对。旧值只作首次读取的默认值：
            // 之前关掉过"横屏屏蔽"的人，升级后两种呼出都保持关闭，不会被悄悄打开。
            val legacyPauseLandscape =
                preferences.getBoolean(
                    ModulePreferences.LEGACY_KEY_PAUSE_IN_LANDSCAPE,
                    ModulePreferences.DEFAULT_PAUSE_IN_LANDSCAPE,
                )
            val legacyPauseGame =
                preferences.getBoolean(
                    ModulePreferences.LEGACY_KEY_PAUSE_IN_GAME_MODE,
                    ModulePreferences.DEFAULT_PAUSE_IN_GAME_MODE,
                )
            return ModuleSettingsSnapshot(
                enabled = enabled,
                triggerMode = triggerMode,
                leftCornerEnabled = if (bothCornersDisabled) true else leftEnabled,
                rightCornerEnabled = if (bothCornersDisabled) true else rightEnabled,
                cornerTriggerRangeDp = cornerTriggerRangeDp,
                radialHitRangeDp = radialHitRangeDp,
                shadePercent = ModulePreferences.coerceShadePercent(
                    preferences.getInt(
                        ModulePreferences.KEY_SHADE_PERCENT,
                        ModulePreferences.DEFAULT_SHADE_PERCENT,
                    ),
                ),
                radialIconSizeDp =
                    ModulePreferences.coerceRadialIconSizeDp(
                        preferences.getInt(
                            ModulePreferences.KEY_RADIAL_ICON_SIZE_DP,
                            ModulePreferences.DEFAULT_RADIAL_ICON_SIZE_DP,
                        ),
                    ),
                pinsSaved = pinsSaved,
                pinnedTargets = pins,
                sidebarEdgeOffsetDp =
                    ModulePreferences.coerceSidebarEdgeOffsetDp(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_EDGE_OFFSET_DP,
                            ModulePreferences.DEFAULT_SIDEBAR_EDGE_OFFSET_DP,
                        ),
                    ),
                sidebarHandleLengthDp =
                    ModulePreferences.coerceSidebarHandleLengthDp(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_HANDLE_LENGTH_DP,
                            ModulePreferences.SIDEBAR_HANDLE_HEIGHT_DP,
                        ),
                    ),
                sidebarHandleHoldMs =
                    ModulePreferences.coerceSidebarHandleHoldMs(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_HANDLE_HOLD_MS,
                            ModulePreferences.DEFAULT_SIDEBAR_HANDLE_HOLD_MS,
                        ),
                    ),
                sidebarInwardThresholdDp =
                    ModulePreferences.coerceSidebarInwardThresholdDp(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_INWARD_THRESHOLD_DP,
                            ModulePreferences.DEFAULT_SIDEBAR_INWARD_THRESHOLD_DP,
                        ),
                    ),
                sidebarRowHeightDp =
                    ModulePreferences.coerceSidebarRowHeightDp(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_ROW_HEIGHT_DP,
                            ModulePreferences.SIDEBAR_ROW_HEIGHT_DP.toInt(),
                        ),
                    ),
                sidebarPanelWidthDp =
                    ModulePreferences.coerceSidebarPanelWidthDp(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_PANEL_WIDTH_DP,
                            ModulePreferences.SIDEBAR_PANEL_WIDTH_DP.toInt(),
                        ),
                    ),
                sidebarMaxVisibleRows =
                    ModulePreferences.coerceSidebarMaxVisibleRows(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_MAX_VISIBLE_ROWS,
                            ModulePreferences.SIDEBAR_MAX_VISIBLE_ROWS,
                        ),
                    ),
                sidebarPanelAlpha =
                    ModulePreferences.coerceSidebarPanelAlpha(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_PANEL_ALPHA,
                            ModulePreferences.SIDEBAR_PANEL_ALPHA,
                        ),
                    ),
                sidebarContentAlpha =
                    ModulePreferences.coerceSidebarContentAlpha(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_CONTENT_ALPHA,
                            ModulePreferences.SIDEBAR_CONTENT_ALPHA,
                        ),
                    ),
                sidebarSettleMs =
                    ModulePreferences.coerceSidebarSettleMs(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_SETTLE_MS,
                            ModulePreferences.SIDEBAR_SETTLE_MS,
                        ),
                    ),
                sidebarAnimMs =
                    ModulePreferences.coerceSidebarAnimMs(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_ANIM_MS,
                            ModulePreferences.SIDEBAR_ANIM_MS,
                        ),
                    ),
                sidebarSearchEntry =
                    preferences.getBoolean(
                        ModulePreferences.KEY_SIDEBAR_SEARCH_ENTRY,
                        ModulePreferences.DEFAULT_SIDEBAR_SEARCH_ENTRY,
                    ),
                sidebarUsageSort =
                    preferences.getBoolean(
                        ModulePreferences.KEY_SIDEBAR_USAGE_SORT,
                        ModulePreferences.DEFAULT_SIDEBAR_USAGE_SORT,
                    ),
                sidebarIconSizeDp =
                    ModulePreferences.coerceSidebarIconSizeDp(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_ICON_SIZE_DP,
                            ModulePreferences.SIDEBAR_ICON_SIZE_DP,
                        ),
                    ),
                sidebarSides =
                    SideBarSides.fromStoredValue(
                        preferences.getInt(
                            ModulePreferences.KEY_SIDEBAR_SIDES,
                            ModulePreferences.DEFAULT_SIDEBAR_SIDES.storedValue,
                        ),
                    ),
                sidebarTapToLaunch =
                    preferences.getBoolean(
                        ModulePreferences.KEY_SIDEBAR_TAP_TO_LAUNCH,
                        ModulePreferences.DEFAULT_SIDEBAR_TAP_TO_LAUNCH,
                    ),
                fanPauseInLandscape =
                    preferences.getBoolean(
                        ModulePreferences.KEY_FAN_PAUSE_IN_LANDSCAPE,
                        legacyPauseLandscape,
                    ),
                fanPauseInGameMode =
                    preferences.getBoolean(
                        ModulePreferences.KEY_FAN_PAUSE_IN_GAME_MODE,
                        legacyPauseGame,
                    ),
                sidebarPauseInLandscape =
                    preferences.getBoolean(
                        ModulePreferences.KEY_SIDEBAR_PAUSE_IN_LANDSCAPE,
                        legacyPauseLandscape,
                    ),
                sidebarPauseInGameMode =
                    preferences.getBoolean(
                        ModulePreferences.KEY_SIDEBAR_PAUSE_IN_GAME_MODE,
                        legacyPauseGame,
                    ),
                verboseLogEnabled = preferences.getBoolean(
                    ModulePreferences.KEY_VERBOSE_LOG,
                    ModulePreferences.DEFAULT_VERBOSE_LOG,
                ),
                blacklistPackages = ModulePreferences.decodePackages(
                    preferences.getString(ModulePreferences.KEY_BLACKLIST_PACKAGES, null),
                ),
                zoomExcludedPackages =
                    ModulePreferences.decodePackages(
                        preferences.getString(ModulePreferences.KEY_ZOOM_EXCLUDED_PACKAGES, null),
                    ),
                zoomMaxWindowCount =
                    ModulePreferences.coerceZoomMaxWindowCount(
                        preferences.getInt(
                            ModulePreferences.KEY_ZOOM_MAX_WINDOW_COUNT,
                            ModulePreferences.DEFAULT_ZOOM_MAX_WINDOW_COUNT,
                        ),
                    ),
                autoCloseWindow = preferences.getBoolean(
                    ModulePreferences.KEY_AUTO_CLOSE_WINDOW,
                    ModulePreferences.DEFAULT_AUTO_CLOSE_WINDOW,
                ),
                showSystemApps = preferences.getBoolean(
                    ModulePreferences.KEY_SHOW_SYSTEM_APPS,
                    ModulePreferences.DEFAULT_SHOW_SYSTEM_APPS,
                ),
                radialKeepOpen = preferences.getBoolean(
                    ModulePreferences.KEY_RADIAL_KEEP_OPEN,
                    ModulePreferences.DEFAULT_RADIAL_KEEP_OPEN,
                ),
            )
        }

    }
}
