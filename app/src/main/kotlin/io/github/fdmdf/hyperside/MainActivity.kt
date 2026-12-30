package io.github.fdmdf.hyperside

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.fdmdf.hyperside.ui.HyperSideNavHost
import io.github.fdmdf.hyperside.ui.theme.HyperSideTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        window.isNavigationBarContrastEnforced = false

        val repository =
            (application as HyperSideApplication).frameworkConnectionRepository
        val appRepository =
            (application as HyperSideApplication).launcherAppRepository
        val sidebarRepository = (application as HyperSideApplication).sidebarEntryRepository
        setContent {
            val state = repository.state.collectAsStateWithLifecycle().value
            val sidebarCatalog = sidebarRepository.state.collectAsStateWithLifecycle().value
            val apps = appRepository.apps.collectAsStateWithLifecycle().value
            // 选择列表是否列系统应用由设置决定；切换后按新口径重载一次。
            androidx.compose.runtime.LaunchedEffect(state.settings.showSystemApps) {
                appRepository.refresh(state.settings.showSystemApps)
            }
            HyperSideTheme {
                HyperSideNavHost(
                    state = state,
                    apps = apps,
                    sidebarCatalog = sidebarCatalog,
                    onRefreshCatalog = sidebarRepository::refresh,
                    onCancelCatalog = sidebarRepository::cancel,
                    onModuleEnabledChange = repository::setModuleEnabled,
                    onTriggerModeChange = repository::setTriggerMode,
                    onCornerSidesChange = repository::setCornerSides,
                    onCornerTriggerRangeChange = repository::setCornerTriggerRangeDp,
                    onRadialHitRangeChange = repository::setRadialHitRangeDp,
                    onRadialIconSizeChange = repository::setRadialIconSizeDp,
                    onShadePercentChange = repository::setShadePercent,
                    onFanPauseInLandscapeChange = repository::setFanPauseInLandscape,
                    onFanPauseInGameModeChange = repository::setFanPauseInGameMode,
                    onSidebarPauseInLandscapeChange = repository::setSidebarPauseInLandscape,
                    onSidebarPauseInGameModeChange = repository::setSidebarPauseInGameMode,
                    onSidebarTapToLaunchChange = repository::setSidebarTapToLaunch,
                    onVerboseLogChange = repository::setVerboseLogEnabled,
                    onZoomMaxWindowCountChange = repository::setZoomMaxWindowCount,
                    onAutoCloseWindowChange = repository::setAutoCloseWindow,
                    onRadialKeepOpenChange = repository::setRadialKeepOpen,
                    onResetSideBarHandle = repository::resetSideBarHandlePosition,
                    onSidebarSidesChange = repository::setSidebarSides,
                    onSidebarStyleChange = repository::setSidebarStyle,
                    onSidebarSearchEntryChange = repository::setSidebarSearchEntry,
                    onSidebarUsageSortChange = repository::setSidebarUsageSort,
                    onClearSidebarUsage = repository::clearSidebarUsageHistory,
                    onRequestScopes = repository::requestMissingScopes,
                    onRestartScope = repository::restartScope,
                    onImportSettings = repository::importSettings,
                    onPinnedTargetsChange = repository::setPinnedTargets,
                    onBlacklistChange = repository::setBlacklistPackages,
                    onShowSystemAppsChange = repository::setShowSystemApps,
                    onZoomExcludedChange = repository::setZoomExcludedPackages,
                )
            }
        }
    }
}
