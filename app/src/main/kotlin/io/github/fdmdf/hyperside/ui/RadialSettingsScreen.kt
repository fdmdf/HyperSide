package io.github.fdmdf.hyperside.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.FilterNone
import androidx.compose.material.icons.rounded.FormatLineSpacing
import androidx.compose.material.icons.rounded.Height
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwipeRight
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.ViewSidebar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import io.github.fdmdf.hyperside.R
import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.config.SideBarSides
import io.github.fdmdf.hyperside.config.SidebarStyleField
import io.github.fdmdf.hyperside.config.TriggerMode
import io.github.fdmdf.hyperside.framework.FrameworkConnectionState
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

/**
 * 呼出设置。
 *
 * 页面按"两套独立能力"组织，而不是按"通用项 + 例外项"：
 *
 * ```
 * 应用与呼出（共用）   呼出应用 / 呼出样式
 * 扇形                 触发位置 / 触发范围 / 命中半径 / 背景遮罩 / 保持挂起 / 横屏与游戏屏蔽
 * 侧边条               触发位置 / 把手位置 / 松手后点选 / 七项手感 / 横屏与游戏屏蔽
 * 通用外观             图标大小（扇形与侧边条共用同一份）
 * ```
 *
 * 只有图标大小这类**真的画在同一处**的参数才放在通用段。左右位置、屏蔽条件、
 * 保持挂起这些都各管一种呼出，混在一段里会让人以为改一处两种都会变。
 *
 * 某一种呼出没开（例如「呼出样式」选了仅扇形）时，对应整段隐藏：
 * 留着只会让用户以为调了会生效。拖动触发范围与命中半径的滑条时，
 * 通过 [CornerRangePreview] / [HitRangePreview] 叠加显示当前取值。
 */
@Composable
internal fun RadialSettingsScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onTriggerModeChange: (TriggerMode) -> Unit,
    onCornerSidesChange: (Boolean, Boolean) -> Unit,
    onCornerTriggerRangeChange: (Int) -> Unit,
    onRadialHitRangeChange: (Int) -> Unit,
    onRadialIconSizeChange: (Int) -> Unit,
    onShadePercentChange: (Int) -> Unit,
    onRadialKeepOpenChange: (Boolean) -> Unit,
    onFanPauseInLandscapeChange: (Boolean) -> Unit,
    onFanPauseInGameModeChange: (Boolean) -> Unit,
    onSidebarPauseInLandscapeChange: (Boolean) -> Unit,
    onSidebarPauseInGameModeChange: (Boolean) -> Unit,
    onSidebarTapToLaunchChange: (Boolean) -> Unit,
    onResetSideBarHandle: () -> Unit,
    onSidebarSidesChange: (SideBarSides) -> Unit,
    onSidebarStyleChange: (SidebarStyleField, Int) -> Unit,
    onSidebarSearchEntryChange: (Boolean) -> Unit,
    onSidebarUsageSortChange: (Boolean) -> Unit,
    onClearSidebarUsage: () -> Unit,
    onNavigateToPinnedApps: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled
    var cornerRangePreviewDp by remember { mutableStateOf<Int?>(null) }
    var hitRangePreviewDp by remember { mutableStateOf<Int?>(null) }
    var iconSizePreviewDp by remember { mutableStateOf<Int?>(null) }
    val left = state.settings.leftCornerEnabled
    val right = state.settings.rightCornerEnabled
    val fanMode = state.settings.triggerMode.fanActive
    val sideBarMode = state.settings.triggerMode.sideBarActive
    // 扇形最多 6 格应用 + 1 格「更多」：预览不能按收藏上限（30）画，否则一圈挤满。
    val fanSlotCount =
        (if (state.settings.pinsSaved) state.settings.pinnedTargets.size else ModulePreferences.FAN_APPS)
            .coerceAtMost(ModulePreferences.FAN_APPS) + 1
    val fanSideIndex =
        when {
            left && !right -> 1
            !left && right -> 2
            else -> 0
        }
    val appsSummary =
        when {
            !state.settings.pinsSaved -> stringResource(R.string.radial_apps_recent_summary)
            state.settings.pinnedTargets.isEmpty() -> stringResource(R.string.radial_apps_empty_summary)
            else -> stringResource(R.string.radial_apps_count_summary, state.settings.pinnedTargets.size)
        }
    val modeItems =
        listOf(
            DropdownItem(text = stringResource(R.string.trigger_mode_both)),
            DropdownItem(text = stringResource(R.string.trigger_mode_fan)),
            DropdownItem(text = stringResource(R.string.trigger_mode_sidebar)),
        )
    val fanSideItems =
        listOf(
            DropdownItem(text = stringResource(R.string.corner_trigger_side_both)),
            DropdownItem(text = stringResource(R.string.corner_trigger_side_left)),
            DropdownItem(text = stringResource(R.string.corner_trigger_side_right)),
        )
    val sidebarItems =
        listOf(
            DropdownItem(text = stringResource(R.string.sidebar_sides_both)),
            DropdownItem(text = stringResource(R.string.sidebar_sides_left)),
            DropdownItem(text = stringResource(R.string.sidebar_sides_right)),
        )
    // 顺序是「两侧 / 仅左 / 仅右」：默认值（两侧）放在第一项，列表打开时光标就在它上面。
    val sidebarSidesIndex =
        when (state.settings.sidebarSides) {
            SideBarSides.Both -> 0
            SideBarSides.Left -> 1
            SideBarSides.Right -> 2
        }
    val modeIndex =
        when (state.settings.triggerMode) {
            TriggerMode.Both -> 0
            TriggerMode.Fan -> 1
            TriggerMode.SideBar -> 2
        }
    SettingsPage(
        title = stringResource(R.string.radial_settings_title),
        onBack = onBack,
    ) {
        // ---- 共用：应用与呼出方式 ----
        item(key = "groupCommon_title") {
            SectionTitle(text = stringResource(R.string.radial_group_common_title))
        }
        item(key = "groupCommon") {
            Card(modifier = Modifier.fillMaxWidth()) {
                ArrowPreference(
                    title = stringResource(R.string.radial_apps_title),
                    summary = appsSummary,
                    onClick = onNavigateToPinnedApps,
                    enabled = enabled,
                    startAction = { PreferenceIcon(Icons.Rounded.Apps, enabled) },
                )
                OverlaySpinnerPreference(
                    items = modeItems,
                    selectedIndex = modeIndex,
                    title = stringResource(R.string.trigger_mode_title),
                    summary = stringResource(R.string.trigger_mode_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(Icons.Rounded.ViewSidebar, enabled) },
                    onSelectedIndexChange = { index ->
                        onTriggerModeChange(
                            when (index) {
                                1 -> TriggerMode.Fan
                                2 -> TriggerMode.SideBar
                                else -> TriggerMode.Both
                            },
                        )
                    },
                )
            }
        }
        // ---- 扇形：全部只属于底角斜滑 ----
        if (fanMode) {
            item(key = "groupFan_title") {
                SectionTitle(text = stringResource(R.string.fan_group_title))
            }
            item(key = "groupFan") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    OverlaySpinnerPreference(
                        items = fanSideItems,
                        selectedIndex = fanSideIndex,
                        title = stringResource(R.string.corner_trigger_side_title),
                        summary = stringResource(R.string.corner_trigger_side_summary),
                        enabled = enabled,
                        startAction = { PreferenceIcon(Icons.Rounded.SwipeRight, enabled) },
                        onSelectedIndexChange = { index ->
                            when (index) {
                                0 -> onCornerSidesChange(true, true)
                                1 -> onCornerSidesChange(true, false)
                                2 -> onCornerSidesChange(false, true)
                            }
                        },
                    )
                    RemoteDpSliderPreference(
                        icon = Icons.Rounded.Straighten,
                        confirmedValue = state.settings.cornerTriggerRangeDp,
                        isUpdating = state.isUpdating,
                        enabled = enabled,
                        title = stringResource(R.string.corner_trigger_range_title),
                        summary = stringResource(R.string.corner_trigger_range_summary),
                        minDp = ModulePreferences.MIN_CORNER_TRIGGER_RANGE_DP,
                        maxDp = ModulePreferences.MAX_CORNER_TRIGGER_RANGE_DP,
                        coerceDp = ModulePreferences::coerceCornerTriggerRangeDp,
                        onPreviewChange = { cornerRangePreviewDp = it },
                        onCommit = onCornerTriggerRangeChange,
                    )
                    RemoteDpSliderPreference(
                        icon = Icons.Rounded.CenterFocusStrong,
                        confirmedValue = state.settings.radialHitRangeDp,
                        isUpdating = state.isUpdating,
                        enabled = enabled,
                        title = stringResource(R.string.radial_hit_range_title),
                        summary = stringResource(R.string.radial_hit_range_summary),
                        minDp = ModulePreferences.MIN_RADIAL_HIT_RANGE_DP,
                        maxDp = ModulePreferences.MAX_RADIAL_HIT_RANGE_DP,
                        coerceDp = ModulePreferences::coerceRadialHitRangeDp,
                        onPreviewChange = { hitRangePreviewDp = it },
                        onCommit = onRadialHitRangeChange,
                    )
                    RemoteDpSliderPreference(
                        icon = Icons.Rounded.Apps,
                        confirmedValue = state.settings.radialIconSizeDp,
                        isUpdating = state.isUpdating,
                        enabled = enabled,
                        title = stringResource(R.string.radial_icon_size_title),
                        summary = stringResource(R.string.radial_icon_size_summary),
                        minDp = ModulePreferences.MIN_RADIAL_ICON_SIZE_DP,
                        maxDp = ModulePreferences.MAX_RADIAL_ICON_SIZE_DP,
                        coerceDp = ModulePreferences::coerceRadialIconSizeDp,
                        onPreviewChange = { iconSizePreviewDp = it },
                        onCommit = onRadialIconSizeChange,
                    )
                    RemoteDpSliderPreference(
                        icon = Icons.Rounded.BlurOn,
                        confirmedValue = state.settings.shadePercent,
                        isUpdating = state.isUpdating,
                        enabled = enabled,
                        title = stringResource(R.string.radial_shade_title),
                        summary = stringResource(R.string.radial_shade_summary),
                        minDp = ModulePreferences.MIN_SHADE_PERCENT,
                        maxDp = ModulePreferences.MAX_SHADE_PERCENT,
                        coerceDp = ModulePreferences::coerceShadePercent,
                        onPreviewChange = {},
                        onCommit = onShadePercentChange,
                        showDpUnit = false,
                    )
                    SwitchPreference(
                        checked = state.settings.radialKeepOpen,
                        onCheckedChange = onRadialKeepOpenChange,
                        title = stringResource(R.string.radial_keep_open_title),
                        summary = stringResource(R.string.radial_keep_open_summary),
                        enabled = enabled,
                        startAction = { PreferenceIcon(Icons.Rounded.PushPin, enabled) },
                    )
                    SwitchPreference(
                        checked = state.settings.fanPauseInLandscape,
                        onCheckedChange = onFanPauseInLandscapeChange,
                        title = stringResource(R.string.fan_pause_landscape_title),
                        summary = stringResource(R.string.fan_pause_landscape_summary),
                        enabled = enabled,
                        startAction = { PreferenceIcon(Icons.Rounded.ScreenRotation, enabled) },
                    )
                    SwitchPreference(
                        checked = state.settings.fanPauseInGameMode,
                        onCheckedChange = onFanPauseInGameModeChange,
                        title = stringResource(R.string.fan_pause_game_title),
                        summary = stringResource(R.string.fan_pause_game_summary),
                        enabled = enabled,
                        startAction = { PreferenceIcon(Icons.Rounded.SportsEsports, enabled) },
                    )
                }
            }
        }
        // ---- 侧边条：把手与竖排列表 ----
        if (sideBarMode) {
            item(key = "groupSideBar_title") {
                SectionTitle(text = stringResource(R.string.sidebar_group_title))
            }
            item(key = "groupSideBarTrigger") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    OverlaySpinnerPreference(
                        items = sidebarItems,
                        selectedIndex = sidebarSidesIndex,
                        title = stringResource(R.string.sidebar_sides_title),
                        summary = stringResource(R.string.sidebar_sides_summary),
                        enabled = enabled,
                        startAction = { PreferenceIcon(Icons.Rounded.ViewSidebar, enabled) },
                        onSelectedIndexChange = { index ->
                            when (index) {
                                0 -> onSidebarSidesChange(SideBarSides.Both)
                                1 -> onSidebarSidesChange(SideBarSides.Left)
                                2 -> onSidebarSidesChange(SideBarSides.Right)
                            }
                        },
                    )
                    BasicComponent(
                        title = stringResource(R.string.sidebar_handle_position_title),
                        summary = stringResource(R.string.sidebar_handle_position_summary),
                        startAction = { PreferenceIcon(Icons.Rounded.DragHandle, enabled) },
                    )
                    BasicComponent(
                        title = stringResource(R.string.sidebar_handle_reset_title),
                        summary = stringResource(R.string.sidebar_handle_reset_summary),
                        onClick = onResetSideBarHandle,
                        onClickLabel = stringResource(R.string.sidebar_handle_reset_title),
                        role = Role.Button,
                        enabled = enabled,
                        startAction = { PreferenceIcon(Icons.Rounded.RestartAlt, enabled) },
                    )
                    SwitchPreference(
                        checked = state.settings.sidebarTapToLaunch,
                        onCheckedChange = onSidebarTapToLaunchChange,
                        title = stringResource(R.string.sidebar_tap_to_launch_title),
                        summary = stringResource(R.string.sidebar_tap_to_launch_summary),
                        enabled = enabled,
                        startAction = { PreferenceIcon(Icons.Rounded.TouchApp, enabled) },
                    )
                    SwitchPreference(
                        checked = state.settings.sidebarSearchEntry,
                        onCheckedChange = onSidebarSearchEntryChange,
                        title = stringResource(R.string.sidebar_search_entry_title),
                        summary = stringResource(R.string.sidebar_search_entry_summary),
                        enabled = enabled,
                        startAction = { PreferenceIcon(Icons.Rounded.Search, enabled) },
                    )
                    SwitchPreference(
                        checked = state.settings.sidebarUsageSort,
                        onCheckedChange = onSidebarUsageSortChange,
                        title = stringResource(R.string.sidebar_usage_sort_title),
                        summary = stringResource(R.string.sidebar_usage_sort_summary),
                        enabled = enabled,
                        startAction = { PreferenceIcon(Icons.Rounded.Sort, enabled) },
                    )
                    BasicComponent(
                        title = stringResource(R.string.sidebar_clear_usage_title),
                        summary = stringResource(R.string.sidebar_clear_usage_summary),
                        onClick = onClearSidebarUsage,
                        onClickLabel = stringResource(R.string.sidebar_clear_usage_title),
                        role = Role.Button,
                        enabled = enabled && state.settings.sidebarUsageSort,
                        startAction = { PreferenceIcon(Icons.Rounded.DeleteSweep, enabled) },
                    )
                }
            }
            item(key = "groupSideBarStyle") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    SidebarStyleSlider(
                        icon = Icons.Rounded.SwapHoriz,
                        title = stringResource(R.string.sidebar_edge_offset_title),
                        summary = stringResource(R.string.sidebar_edge_offset_summary),
                        value = state.settings.sidebarEdgeOffsetDp,
                        minValue = ModulePreferences.MIN_SIDEBAR_EDGE_OFFSET_DP,
                        maxValue = ModulePreferences.MAX_SIDEBAR_EDGE_OFFSET_DP,
                        coerce = ModulePreferences::coerceSidebarEdgeOffsetDp,
                        field = SidebarStyleField.EdgeOffset,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        onChange = onSidebarStyleChange,
                    )
                    SidebarStyleSlider(
                        icon = Icons.Rounded.Height,
                        title = stringResource(R.string.sidebar_handle_length_title),
                        summary = stringResource(R.string.sidebar_handle_length_summary),
                        value = state.settings.sidebarHandleLengthDp,
                        minValue = ModulePreferences.MIN_SIDEBAR_HANDLE_LENGTH_DP,
                        maxValue = ModulePreferences.MAX_SIDEBAR_HANDLE_LENGTH_DP,
                        coerce = ModulePreferences::coerceSidebarHandleLengthDp,
                        field = SidebarStyleField.HandleLength,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        onChange = onSidebarStyleChange,
                    )
                    SidebarStyleSlider(
                        icon = Icons.Rounded.Timer,
                        title = stringResource(R.string.sidebar_handle_hold_title),
                        summary = stringResource(R.string.sidebar_handle_hold_summary),
                        value = state.settings.sidebarHandleHoldMs,
                        minValue = ModulePreferences.MIN_SIDEBAR_HANDLE_HOLD_MS,
                        maxValue = ModulePreferences.MAX_SIDEBAR_HANDLE_HOLD_MS,
                        coerce = ModulePreferences::coerceSidebarHandleHoldMs,
                        field = SidebarStyleField.HandleHold,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        showDpUnit = false,
                        valueSuffix = stringResource(R.string.ms_suffix),
                        onChange = onSidebarStyleChange,
                    )
                    SidebarStyleSlider(
                        icon = Icons.Rounded.SwipeRight,
                        title = stringResource(R.string.sidebar_inward_threshold_title),
                        summary = stringResource(R.string.sidebar_inward_threshold_summary),
                        value = state.settings.sidebarInwardThresholdDp,
                        minValue = ModulePreferences.MIN_SIDEBAR_INWARD_THRESHOLD_DP,
                        maxValue = ModulePreferences.MAX_SIDEBAR_INWARD_THRESHOLD_DP,
                        coerce = ModulePreferences::coerceSidebarInwardThresholdDp,
                        field = SidebarStyleField.InwardThreshold,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        onChange = onSidebarStyleChange,
                    )
                    SidebarStyleSlider(
                        icon = Icons.Rounded.FormatLineSpacing,
                        title = stringResource(R.string.sidebar_row_height_title),
                        summary = stringResource(R.string.sidebar_row_height_summary),
                        value = state.settings.sidebarRowHeightDp,
                        minValue = ModulePreferences.MIN_SIDEBAR_ROW_HEIGHT_DP,
                        maxValue = ModulePreferences.MAX_SIDEBAR_ROW_HEIGHT_DP,
                        coerce = ModulePreferences::coerceSidebarRowHeightDp,
                        field = SidebarStyleField.RowHeight,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        onChange = onSidebarStyleChange,
                    )
                    SidebarStyleSlider(
                        icon = Icons.Rounded.Apps,
                        title = stringResource(R.string.sidebar_icon_size_title),
                        summary = stringResource(R.string.sidebar_icon_size_summary),
                        value = state.settings.sidebarIconSizeDp,
                        minValue = ModulePreferences.MIN_SIDEBAR_ICON_SIZE_DP,
                        maxValue = ModulePreferences.MAX_SIDEBAR_ICON_SIZE_DP,
                        coerce = ModulePreferences::coerceSidebarIconSizeDp,
                        field = SidebarStyleField.IconSize,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        onChange = onSidebarStyleChange,
                    )
                    SidebarStyleSlider(
                        icon = Icons.Rounded.AspectRatio,
                        title = stringResource(R.string.sidebar_panel_width_title),
                        summary = stringResource(R.string.sidebar_panel_width_summary),
                        value = state.settings.sidebarPanelWidthDp,
                        minValue = ModulePreferences.MIN_SIDEBAR_PANEL_WIDTH_DP,
                        maxValue = ModulePreferences.MAX_SIDEBAR_PANEL_WIDTH_DP,
                        coerce = ModulePreferences::coerceSidebarPanelWidthDp,
                        field = SidebarStyleField.PanelWidth,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        onChange = onSidebarStyleChange,
                    )
                    SidebarStyleSlider(
                        icon = Icons.Rounded.ViewAgenda,
                        title = stringResource(R.string.sidebar_max_rows_title),
                        summary = stringResource(R.string.sidebar_max_rows_summary),
                        value = state.settings.sidebarMaxVisibleRows,
                        minValue = ModulePreferences.MIN_SIDEBAR_MAX_VISIBLE_ROWS,
                        maxValue = ModulePreferences.MAX_SIDEBAR_MAX_VISIBLE_ROWS,
                        coerce = ModulePreferences::coerceSidebarMaxVisibleRows,
                        field = SidebarStyleField.MaxVisibleRows,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        showDpUnit = false,
                        onChange = onSidebarStyleChange,
                    )
                    SidebarStyleSlider(
                        icon = Icons.Rounded.Opacity,
                        title = stringResource(R.string.sidebar_panel_alpha_title),
                        summary = stringResource(R.string.sidebar_panel_alpha_summary),
                        value = state.settings.sidebarPanelAlpha,
                        minValue = ModulePreferences.MIN_SIDEBAR_PANEL_ALPHA,
                        maxValue = ModulePreferences.MAX_SIDEBAR_PANEL_ALPHA,
                        coerce = ModulePreferences::coerceSidebarPanelAlpha,
                        field = SidebarStyleField.PanelAlpha,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        showDpUnit = false,
                        valueSuffix = stringResource(R.string.percent_suffix),
                        onChange = onSidebarStyleChange,
                    )
                    SidebarStyleSlider(
                        icon = Icons.Rounded.FilterNone,
                        title = stringResource(R.string.sidebar_content_alpha_title),
                        summary = stringResource(R.string.sidebar_content_alpha_summary),
                        value = state.settings.sidebarContentAlpha,
                        minValue = ModulePreferences.MIN_SIDEBAR_CONTENT_ALPHA,
                        maxValue = ModulePreferences.MAX_SIDEBAR_CONTENT_ALPHA,
                        coerce = ModulePreferences::coerceSidebarContentAlpha,
                        field = SidebarStyleField.ContentAlpha,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        showDpUnit = false,
                        valueSuffix = stringResource(R.string.percent_suffix),
                        onChange = onSidebarStyleChange,
                    )
                    SidebarStyleSlider(
                        icon = Icons.Rounded.Speed,
                        title = stringResource(R.string.sidebar_anim_ms_title),
                        summary = stringResource(R.string.sidebar_anim_ms_summary),
                        value = state.settings.sidebarAnimMs,
                        minValue = ModulePreferences.MIN_SIDEBAR_ANIM_MS,
                        maxValue = ModulePreferences.MAX_SIDEBAR_ANIM_MS,
                        coerce = ModulePreferences::coerceSidebarAnimMs,
                        field = SidebarStyleField.AnimMs,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        showDpUnit = false,
                        valueSuffix = stringResource(R.string.ms_suffix),
                        onChange = onSidebarStyleChange,
                    )
                    SidebarStyleSlider(
                        icon = Icons.Rounded.TouchApp,
                        title = stringResource(R.string.sidebar_settle_ms_title),
                        summary = stringResource(R.string.sidebar_settle_ms_summary),
                        value = state.settings.sidebarSettleMs,
                        minValue = ModulePreferences.MIN_SIDEBAR_SETTLE_MS,
                        maxValue = ModulePreferences.MAX_SIDEBAR_SETTLE_MS,
                        coerce = ModulePreferences::coerceSidebarSettleMs,
                        field = SidebarStyleField.SettleMs,
                        enabled = enabled,
                        isUpdating = state.isUpdating,
                        showDpUnit = false,
                        valueSuffix = stringResource(R.string.ms_suffix),
                        onChange = onSidebarStyleChange,
                    )
                }
            }
            item(key = "groupSideBarPause") {
                Card(modifier = Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        checked = state.settings.sidebarPauseInLandscape,
                        onCheckedChange = onSidebarPauseInLandscapeChange,
                        title = stringResource(R.string.sidebar_pause_landscape_title),
                        summary = stringResource(R.string.sidebar_pause_landscape_summary),
                        enabled = enabled,
                        startAction = { PreferenceIcon(Icons.Rounded.ScreenRotation, enabled) },
                    )
                    SwitchPreference(
                        checked = state.settings.sidebarPauseInGameMode,
                        onCheckedChange = onSidebarPauseInGameModeChange,
                        title = stringResource(R.string.sidebar_pause_game_title),
                        summary = stringResource(R.string.sidebar_pause_game_summary),
                        enabled = enabled,
                        startAction = { PreferenceIcon(Icons.Rounded.SportsEsports, enabled) },
                    )
                }
            }
        }
    }
    if (fanMode) {
        cornerRangePreviewDp?.let { rangeDp ->
            CornerRangePreview(
                rangeDp = rangeDp,
                leftEnabled = left,
                rightEnabled = right,
            )
        }
        hitRangePreviewDp?.let { rangeDp ->
            HitRangePreview(
                hitRangeDp = rangeDp,
                itemCount = fanSlotCount,
                leftEnabled = left,
                rightEnabled = right,
            )
        }
        iconSizePreviewDp?.let { sizeDp ->
            IconSizePreview(
                iconSizeDp = sizeDp,
                itemCount = fanSlotCount,
                leftEnabled = left,
                rightEnabled = right,
            )
        }
    }
}

/**
 * 侧边条参数滑条。
 *
 * 七项都是"一个数值 + 一段说明"，差别只在区间、单位和落盘字段；包一层是为了
 * 页面主体只描述"有哪几项"，不用把同一段滑条代码抄七遍。
 */
@Composable
private fun SidebarStyleSlider(
    icon: ImageVector,
    title: String,
    summary: String,
    value: Int,
    minValue: Int,
    maxValue: Int,
    coerce: (Int) -> Int,
    field: SidebarStyleField,
    enabled: Boolean,
    isUpdating: Boolean,
    onChange: (SidebarStyleField, Int) -> Unit,
    showDpUnit: Boolean = true,
    valueSuffix: String = "",
) {
    RemoteDpSliderPreference(
        icon = icon,
        confirmedValue = value,
        isUpdating = isUpdating,
        enabled = enabled,
        title = title,
        summary = summary,
        minDp = minValue,
        maxDp = maxValue,
        coerceDp = coerce,
        onPreviewChange = {},
        onCommit = { onChange(field, it) },
        showDpUnit = showDpUnit,
        valueSuffix = valueSuffix,
    )
}
