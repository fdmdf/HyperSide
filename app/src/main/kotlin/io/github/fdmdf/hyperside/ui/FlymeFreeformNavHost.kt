package io.github.fdmdf.hyperside.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import io.github.fdmdf.hyperside.apps.SelectableEntry
import io.github.fdmdf.hyperside.config.ModuleSettingsSnapshot
import io.github.fdmdf.hyperside.config.PinnedTarget
import io.github.fdmdf.hyperside.config.SideBarSides
import io.github.fdmdf.hyperside.config.SidebarStyleField
import io.github.fdmdf.hyperside.config.TriggerMode
import io.github.fdmdf.hyperside.framework.FrameworkConnectionState
import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack

@Serializable
internal sealed interface AppRoute : NavKey {
    @Serializable
    data object Settings : AppRoute

    @Serializable
    data object PinnedApps : AppRoute

    @Serializable
    data object Blacklist : AppRoute

    @Serializable
    data object BlacklistPicker : AppRoute

    @Serializable
    data object ZoomOptions : AppRoute

    @Serializable
    data object ZoomExcluded : AppRoute

    @Serializable
    data object ZoomExcludedPicker : AppRoute

    @Serializable
    data object RadialSettings : AppRoute
}

@Composable
internal fun HyperSideNavHost(
    state: FrameworkConnectionState,
    apps: List<SelectableEntry>,
    sidebarCatalog: io.github.fdmdf.hyperside.apps.SidebarCatalogState,
    onRefreshCatalog: () -> Unit,
    onCancelCatalog: () -> Unit,
    onModuleEnabledChange: (Boolean) -> Unit,
    onTriggerModeChange: (TriggerMode) -> Unit,
    onCornerSidesChange: (Boolean, Boolean) -> Unit,
    onCornerTriggerRangeChange: (Int) -> Unit,
    onRadialHitRangeChange: (Int) -> Unit,
    onRadialIconSizeChange: (Int) -> Unit,
    onShadePercentChange: (Int) -> Unit,
    onFanPauseInLandscapeChange: (Boolean) -> Unit,
    onFanPauseInGameModeChange: (Boolean) -> Unit,
    onSidebarPauseInLandscapeChange: (Boolean) -> Unit,
    onSidebarPauseInGameModeChange: (Boolean) -> Unit,
    onSidebarTapToLaunchChange: (Boolean) -> Unit,
    onVerboseLogChange: (Boolean) -> Unit,
    onZoomMaxWindowCountChange: (Int) -> Unit,
    onAutoCloseWindowChange: (Boolean) -> Unit,
    onZoomExcludedChange: (List<String>) -> Unit,
    onShowSystemAppsChange: (Boolean) -> Unit,
    onRadialKeepOpenChange: (Boolean) -> Unit,
    onResetSideBarHandle: () -> Unit,
    onSidebarSidesChange: (SideBarSides) -> Unit,
    onSidebarStyleChange: (SidebarStyleField, Int) -> Unit,
    onSidebarSearchEntryChange: (Boolean) -> Unit,
    onSidebarUsageSortChange: (Boolean) -> Unit,
    onClearSidebarUsage: () -> Unit,
    onRequestScopes: () -> Unit,
    onRestartScope: () -> Unit,
    onImportSettings: (ModuleSettingsSnapshot) -> Unit,
    onPinnedTargetsChange: (List<PinnedTarget>) -> Unit,
    onBlacklistChange: (List<String>) -> Unit,
) {
    val backStack = rememberNavBackStack<AppRoute>(AppRoute.Settings)
    val popBackStack = remember(backStack) {
        {
            if (backStack.size > 1) {
                backStack.removeLastOrNull()
            }
            Unit
        }
    }
    val navigateToPinnedApps = remember(backStack) {
        {
            if (backStack.lastOrNull() != AppRoute.PinnedApps) {
                backStack.add(AppRoute.PinnedApps)
            }
        }
    }
    val navigateToBlacklist = remember(backStack) {
        {
            if (backStack.lastOrNull() != AppRoute.Blacklist) {
                backStack.add(AppRoute.Blacklist)
            }
        }
    }
    val navigateToBlacklistPicker = remember(backStack) {
        {
            if (backStack.lastOrNull() != AppRoute.BlacklistPicker) {
                backStack.add(AppRoute.BlacklistPicker)
            }
        }
    }
    val navigateToRadialSettings = remember(backStack) {
        {
            if (backStack.lastOrNull() != AppRoute.RadialSettings) {
                backStack.add(AppRoute.RadialSettings)
            }
        }
    }
    val navigateToZoomOptions = remember(backStack) {
        {
            if (backStack.lastOrNull() != AppRoute.ZoomOptions) {
                backStack.add(AppRoute.ZoomOptions)
            }
        }
    }
    val navigateToZoomExcluded = remember(backStack) {
        {
            if (backStack.lastOrNull() != AppRoute.ZoomExcluded) {
                backStack.add(AppRoute.ZoomExcluded)
            }
        }
    }
    val navigateToZoomExcludedPicker = remember(backStack) {
        {
            if (backStack.lastOrNull() != AppRoute.ZoomExcludedPicker) {
                backStack.add(AppRoute.ZoomExcludedPicker)
            }
        }
    }

    NavDisplay(
        backStack = backStack,
        modifier = Modifier.fillMaxSize(),
        onBack = popBackStack,
    ) {
        entry<AppRoute.Settings> {
            ControlScreen(
                state = state,
                onModuleEnabledChange = onModuleEnabledChange,
                onVerboseLogChange = onVerboseLogChange,
                onRequestScopes = onRequestScopes,
                onRestartScope = onRestartScope,
                onImportSettings = onImportSettings,
                onNavigateToRadialSettings = navigateToRadialSettings,
                onNavigateToBlacklist = navigateToBlacklist,
                onNavigateToZoomOptions = navigateToZoomOptions,
            )
        }
        entry<AppRoute.RadialSettings> {
            RadialSettingsScreen(
                state = state,
                onBack = popBackStack,
                onTriggerModeChange = onTriggerModeChange,
                onCornerSidesChange = onCornerSidesChange,
                onCornerTriggerRangeChange = onCornerTriggerRangeChange,
                onRadialHitRangeChange = onRadialHitRangeChange,
                onRadialIconSizeChange = onRadialIconSizeChange,
                onShadePercentChange = onShadePercentChange,
                onRadialKeepOpenChange = onRadialKeepOpenChange,
                onFanPauseInLandscapeChange = onFanPauseInLandscapeChange,
                onFanPauseInGameModeChange = onFanPauseInGameModeChange,
                onSidebarPauseInLandscapeChange = onSidebarPauseInLandscapeChange,
                onSidebarPauseInGameModeChange = onSidebarPauseInGameModeChange,
                onSidebarTapToLaunchChange = onSidebarTapToLaunchChange,
                onResetSideBarHandle = onResetSideBarHandle,
                onSidebarSidesChange = onSidebarSidesChange,
                onSidebarStyleChange = onSidebarStyleChange,
                onSidebarSearchEntryChange = onSidebarSearchEntryChange,
                onSidebarUsageSortChange = onSidebarUsageSortChange,
                onClearSidebarUsage = onClearSidebarUsage,
                onNavigateToPinnedApps = navigateToPinnedApps,
            )
        }
        entry<AppRoute.ZoomOptions> {
            ZoomOptionsScreen(
                state = state,
                onBack = popBackStack,
                onZoomMaxWindowCountChange = onZoomMaxWindowCountChange,
                onAutoCloseWindowChange = onAutoCloseWindowChange,
                onNavigateToZoomExcluded = navigateToZoomExcluded,
            )
        }
        entry<AppRoute.ZoomExcluded> {
            ZoomExcludedScreen(
                state = state,
                apps = apps,
                onBack = popBackStack,
                onAddApps = navigateToZoomExcludedPicker,
                onZoomExcludedChange = onZoomExcludedChange,
            )
        }
        entry<AppRoute.ZoomExcludedPicker> {
            ZoomExcludedPickerScreen(
                state = state,
                apps = apps,
                onBack = popBackStack,
                onZoomExcludedChange = onZoomExcludedChange,
                onShowSystemAppsChange = onShowSystemAppsChange,
            )
        }
        entry<AppRoute.Blacklist> {
            BlacklistScreen(
                state = state,
                apps = apps,
                onBack = popBackStack,
                onAddApps = navigateToBlacklistPicker,
                onBlacklistChange = onBlacklistChange,
            )
        }
        entry<AppRoute.BlacklistPicker> {
            BlacklistPickerScreen(
                state = state,
                apps = apps,
                onBack = popBackStack,
                onBlacklistChange = onBlacklistChange,
                onShowSystemAppsChange = onShowSystemAppsChange,
            )
        }
        entry<AppRoute.PinnedApps> {
            PinnedAppsScreen(
                state = state,
                apps = apps,
                sidebarCatalog = sidebarCatalog,
                onRefreshCatalog = onRefreshCatalog,
                onCancelCatalog = onCancelCatalog,
                onBack = popBackStack,
                onPinnedTargetsChange = onPinnedTargetsChange,
            )
        }
    }
}
