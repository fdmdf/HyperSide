package io.github.fdmdf.hyperside.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fdmdf.hyperside.R
import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.framework.FrameworkConnectionState
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 小窗设置。
 *
 * 这一页只保留 HyperOS 上真正成立的项：数量上限、自动收窗、禁用浮窗。
 *
 * 上游 ColorOS 版这里还有「轻量打开」总闸与通知/横幅/控制中心/应用互跳/桌面快捷项/卡片
 * 六项跳转开关，它们全部依赖 ColorOS 的系统入口 hook（通知队列、磁贴、桌面 Intent 改写），
 * HyperOS 上要另写一整套，本版没有实现，所以开关也一并去掉——留着会点得动但没反应。
 */
@Composable
internal fun ZoomOptionsScreen(
    state: FrameworkConnectionState,
    onBack: () -> Unit,
    onZoomMaxWindowCountChange: (Int) -> Unit,
    onAutoCloseWindowChange: (Boolean) -> Unit,
    onNavigateToZoomExcluded: () -> Unit,
) {
    val enabled = state.settingsEditable && state.settings.enabled
    SettingsPage(
        title = stringResource(R.string.window_settings_title),
        onBack = onBack,
    ) {
        item(key = "window_title") {
            SectionTitle(text = stringResource(R.string.zoom_group_window_title))
        }
        item(key = "window") {
            Card(modifier = Modifier.fillMaxWidth()) {
                RemoteDpSliderPreference(
                    icon = Icons.Rounded.Layers,
                    confirmedValue = state.settings.zoomMaxWindowCount,
                    isUpdating = state.isUpdating,
                    enabled = enabled,
                    title = stringResource(R.string.zoom_max_windows_title),
                    summary = stringResource(R.string.zoom_max_windows_summary),
                    minDp = ModulePreferences.MIN_ZOOM_MAX_WINDOW_COUNT,
                    maxDp = ModulePreferences.MAX_ZOOM_MAX_WINDOW_COUNT,
                    coerceDp = ModulePreferences::coerceZoomMaxWindowCount,
                    onPreviewChange = {},
                    onCommit = onZoomMaxWindowCountChange,
                    showDpUnit = false,
                )
                SwitchPreference(
                    checked = state.settings.autoCloseWindow,
                    onCheckedChange = onAutoCloseWindowChange,
                    title = stringResource(R.string.auto_close_window_title),
                    summary = stringResource(R.string.auto_close_window_summary),
                    enabled = enabled,
                    startAction = { PreferenceIcon(Icons.Rounded.DeleteSweep, enabled) },
                )
                ArrowPreference(
                    title = stringResource(R.string.zoom_excluded_title),
                    summary = stringResource(R.string.zoom_excluded_summary),
                    onClick = onNavigateToZoomExcluded,
                    enabled = enabled,
                    startAction = { PreferenceIcon(Icons.Rounded.Block, enabled) },
                )
            }
        }
    }
}

/**
 * 分组标题：位于卡片外侧，副标题说明这一组当前是否可用。
 *
 * 字号取 body2、颜色取次级色，与系统设置页的 section header 一致；
 * 右侧的 note 用更弱的颜色，避免和标题抢注意力。
 */
@Composable
internal fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
    )
}
