package io.github.fdmdf.hyperside.framework

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.config.TriggerMode
import io.github.fdmdf.hyperside.config.ModuleSettingsSnapshot
import io.github.fdmdf.hyperside.config.PinnedTarget
import io.github.fdmdf.hyperside.config.PinnedTargetCodec
import io.github.fdmdf.hyperside.config.SettingsBundle
import io.github.fdmdf.hyperside.config.SideBarSides
import io.github.fdmdf.hyperside.config.SidebarStyleField
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Service 102 的进程级所有者；所有同步 Binder 调用都串行限制在单一后台线程。 */
internal class FrameworkConnectionRepository(private val context: Context) {
    private val started = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, WORKER_THREAD_NAME) }
    private val liveServices = IdentityHashMap<XposedService, Unit>()
    private val diedBeforeBind = IdentityHashMap<XposedService, Unit>()
    private val pendingServices = IdentityHashMap<XposedService, Unit>()
    private val unavailableServices = IdentityHashMap<XposedService, FrameworkConnectionState>()
    private var activeConnection: ActiveConnection? = null

    private val mutableState = MutableStateFlow(FrameworkConnectionState())
    val state: StateFlow<FrameworkConnectionState> = mutableState.asStateFlow()

    private val serviceListener =
        object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                worker.execute { handleServiceBind(service) }
            }

            override fun onServiceDied(service: XposedService) {
                worker.execute { handleServiceDied(service) }
            }
        }

    fun start() {
        check(started.compareAndSet(false, true)) { "Xposed Service listener is already registered" }
        XposedServiceHelper.registerListener(serviceListener)
    }

    fun setModuleEnabled(enabled: Boolean) =
        updateSettings { it.copy(enabled = enabled) }

    /** 呼出方式：扇形 / 侧边条 / 两者。 */
    fun setTriggerMode(mode: TriggerMode) =
        updateSettings { it.copy(triggerMode = mode) }

    fun setCornerSides(leftEnabled: Boolean, rightEnabled: Boolean) =
        updateSettings {
            val bothDisabled = !leftEnabled && !rightEnabled
            it.copy(
                leftCornerEnabled = if (bothDisabled) true else leftEnabled,
                rightCornerEnabled = if (bothDisabled) true else rightEnabled,
            )
        }

    fun setCornerTriggerRangeDp(rangeDp: Int) =
        updateSettings {
            it.copy(
                cornerTriggerRangeDp =
                    ModulePreferences.coerceCornerTriggerRangeDp(rangeDp),
            )
        }

    fun setRadialHitRangeDp(rangeDp: Int) =
        updateSettings {
            it.copy(
                radialHitRangeDp =
                    ModulePreferences.coerceRadialHitRangeDp(rangeDp),
            )
        }

    fun setShadePercent(percent: Int) =
        updateSettings {
            it.copy(shadePercent = ModulePreferences.coerceShadePercent(percent))
        }

    /** 扇形：横屏时屏蔽。只影响底角斜滑，侧边条有自己的开关。 */
    fun setFanPauseInLandscape(enabled: Boolean) =
        updateSettings { it.copy(fanPauseInLandscape = enabled) }

    /** 扇形：游戏模式下屏蔽。 */
    fun setFanPauseInGameMode(enabled: Boolean) =
        updateSettings { it.copy(fanPauseInGameMode = enabled) }

    /** 侧边条：横屏时屏蔽（连把手一起撤掉）。 */
    fun setSidebarPauseInLandscape(enabled: Boolean) =
        updateSettings { it.copy(sidebarPauseInLandscape = enabled) }

    /** 侧边条：游戏模式下屏蔽。 */
    fun setSidebarPauseInGameMode(enabled: Boolean) =
        updateSettings { it.copy(sidebarPauseInGameMode = enabled) }

    /** 侧边条：拉出后是否必须松手点选（false = 滑动选中、松手即开）。 */
    fun setSidebarTapToLaunch(enabled: Boolean) =
        updateSettings { it.copy(sidebarTapToLaunch = enabled) }

    fun setVerboseLogEnabled(enabled: Boolean) =
        updateSettings { it.copy(verboseLogEnabled = enabled) }

    fun setRadialKeepOpen(enabled: Boolean) =
        updateSettings { it.copy(radialKeepOpen = enabled) }

    fun setRadialIconSizeDp(value: Int) =
        updateSettings {
            it.copy(radialIconSizeDp = ModulePreferences.coerceRadialIconSizeDp(value))
        }

    // ---- 侧边条：七项可调参数 ----

    /** 把手离屏幕边缘的内缩；往内挪可把这一段边缘返回手势让出来。 */
    fun setSidebarEdgeOffsetDp(value: Int) =
        updateSettings {
            it.copy(sidebarEdgeOffsetDp = ModulePreferences.coerceSidebarEdgeOffsetDp(value))
        }

    fun setSidebarHandleLengthDp(value: Int) =
        updateSettings {
            it.copy(sidebarHandleLengthDp = ModulePreferences.coerceSidebarHandleLengthDp(value))
        }

    /** 长按多久进入"挪把手"模式。 */
    fun setSidebarHandleHoldMs(value: Int) =
        updateSettings {
            it.copy(sidebarHandleHoldMs = ModulePreferences.coerceSidebarHandleHoldMs(value))
        }

    /** 往内拖多少才认作拉出列表。 */
    fun setSidebarInwardThresholdDp(value: Int) =
        updateSettings {
            it.copy(
                sidebarInwardThresholdDp =
                    ModulePreferences.coerceSidebarInwardThresholdDp(value),
            )
        }

    fun setSidebarRowHeightDp(value: Int) =
        updateSettings {
            it.copy(sidebarRowHeightDp = ModulePreferences.coerceSidebarRowHeightDp(value))
        }

    fun setSidebarPanelWidthDp(value: Int) =
        updateSettings {
            it.copy(sidebarPanelWidthDp = ModulePreferences.coerceSidebarPanelWidthDp(value))
        }

    /** 列表背景不透明度（0–100）。0 时只剩图标悬浮，100 时完全不透明。 */
    fun setSidebarPanelAlpha(value: Int) =
        updateSettings {
            it.copy(sidebarPanelAlpha = ModulePreferences.coerceSidebarPanelAlpha(value))
        }

    /** 整条侧边栏的不透明度（10–100），图标与文字一起淡出。 */
    fun setSidebarContentAlpha(value: Int) =
        updateSettings {
            it.copy(sidebarContentAlpha = ModulePreferences.coerceSidebarContentAlpha(value))
        }

    /** 抬手保护（0–400ms）：拉出后短于该时长就抬手，只留屏不启动。0 = 关闭。 */
    fun setSidebarSettleMs(value: Int) =
        updateSettings {
            it.copy(sidebarSettleMs = ModulePreferences.coerceSidebarSettleMs(value))
        }

    fun setSidebarMaxVisibleRows(value: Int) =
        updateSettings {
            it.copy(
                sidebarMaxVisibleRows =
                    ModulePreferences.coerceSidebarMaxVisibleRows(value),
            )
        }

    /** 侧边条显示在哪一侧：左 / 右 / 两侧，独立于扇形的「触发位置」。 */
    fun setSidebarSides(sides: SideBarSides) {
        updateSettings { it.copy(sidebarSides = sides) }
        // 用户亲手选了一侧：让 system_server 把"拖动换边"的本地覆盖清掉。
        // 少了这条，"拖到右边 → 又在设置里选回左边"会毫无反应（配置值没变，快照看不出变化）。
        notifySideDefault(sides)
    }

    private fun notifySideDefault(sides: SideBarSides) {
        val intent =
            Intent(ModulePreferences.ACTION_SIDEBAR_SIDE_DEFAULT)
                .putExtra(ModulePreferences.EXTRA_SIDEBAR_SIDE, sides.storedValue)
                .setPackage(ModulePreferences.INJECTION_TARGET_PACKAGE)
        runCatching { context.sendBroadcast(intent) }
    }

    /** 面板弹出 / 收起的时长。 */
    fun setSidebarAnimMs(value: Int) =
        updateSettings {
            it.copy(sidebarAnimMs = ModulePreferences.coerceSidebarAnimMs(value))
        }

    /** 列表首行是否显示搜索入口。 */
    fun setSidebarSearchEntry(enabled: Boolean) =
        updateSettings { it.copy(sidebarSearchEntry = enabled) }

    /** 置顶项之后是否按使用频率排序（false = 按名称）。 */
    fun setSidebarUsageSort(enabled: Boolean) =
        updateSettings { it.copy(sidebarUsageSort = enabled) }

    /** 列表图标直径。 */
    fun setSidebarIconSizeDp(value: Int) =
        updateSettings {
            it.copy(sidebarIconSizeDp = ModulePreferences.coerceSidebarIconSizeDp(value))
        }

    /** 设置页统一入口：按字段分派到上面七个 setter。 */
    fun setSidebarStyle(field: SidebarStyleField, value: Int) {
        when (field) {
            SidebarStyleField.EdgeOffset -> setSidebarEdgeOffsetDp(value)
            SidebarStyleField.HandleLength -> setSidebarHandleLengthDp(value)
            SidebarStyleField.HandleHold -> setSidebarHandleHoldMs(value)
            SidebarStyleField.InwardThreshold -> setSidebarInwardThresholdDp(value)
            SidebarStyleField.RowHeight -> setSidebarRowHeightDp(value)
            SidebarStyleField.PanelWidth -> setSidebarPanelWidthDp(value)
            SidebarStyleField.MaxVisibleRows -> setSidebarMaxVisibleRows(value)
            SidebarStyleField.PanelAlpha -> setSidebarPanelAlpha(value)
            SidebarStyleField.ContentAlpha -> setSidebarContentAlpha(value)
            SidebarStyleField.SettleMs -> setSidebarSettleMs(value)
            SidebarStyleField.AnimMs -> setSidebarAnimMs(value)
            SidebarStyleField.IconSize -> setSidebarIconSizeDp(value)
        }
    }

    fun setZoomMaxWindowCount(count: Int) =
        updateSettings {
            it.copy(
                zoomMaxWindowCount = ModulePreferences.coerceZoomMaxWindowCount(count),
            )
        }

    /** 窗口超过数量限制时是否自动关闭旧窗口（默认关闭，保持系统收成浮标的行为）。 */
    fun setAutoCloseWindow(enabled: Boolean) =
        updateSettings { it.copy(autoCloseWindow = enabled) }

    /** 应用选择列表是否列出系统应用。 */
    fun setShowSystemApps(enabled: Boolean) =
        updateSettings { it.copy(showSystemApps = enabled) }

    fun setBlacklistPackages(packages: List<String>) =
        updateSettings { it.copy(blacklistPackages = ModulePreferences.decodePackages(ModulePreferences.encodePackages(packages))) }

    /** 「禁用浮窗」列表；与排除列表各存各的键，互不影响。 */
    fun setZoomExcludedPackages(packages: List<String>) =
        updateSettings {
            it.copy(zoomExcludedPackages = ModulePreferences.decodePackages(ModulePreferences.encodePackages(packages)))
        }

    fun setPinnedTargets(components: List<PinnedTarget>) =
        updateSettings {
            it.copy(
                pinsSaved = true,
                pinnedTargets =
                    io.github.fdmdf.hyperside.config.PinnedTargetCodec.normalize(components),
            )
        }

    /**
     * 让 system_server 把侧边条把手挪回屏幕中央。
     *
     * 位置不是配置项：它是用户在屏幕上拖出来的，存在 system_server 自己的文件里，
     * 设置进程写不进去。所以这里只下发一条指令，改不成功也只是位置没复位。
     */
    fun resetSideBarHandlePosition() {
        val intent = Intent(ModulePreferences.ACTION_RESET_SIDEBAR_HANDLE)
        val options = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        try {
            context.sendBroadcast(intent.setPackage(ModulePreferences.INJECTION_TARGET_PACKAGE), null, options)
        } catch (_: RuntimeException) {
            // 接收方不在时忽略：位置保持原样，不影响其他设置。
        }
    }

    /**
     * 让 system_server 清掉侧边条的本地使用记录。
     *
     * 与把手位置同理：记录由 system_server 侧写入，设置进程只能下发指令。
     */
    fun clearSidebarUsageHistory() {
        val intent = Intent(ModulePreferences.ACTION_CLEAR_SIDEBAR_USAGE)
        val options = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        try {
            context.sendBroadcast(intent.setPackage(ModulePreferences.INJECTION_TARGET_PACKAGE), null, options)
        } catch (_: RuntimeException) {
            // 接收方不在时忽略：记录保持原样，不影响其他设置。
        }
    }

    /**
     * 用一份导入的配置整体覆盖当前设置。
     *
     * 与逐项设置走同一条串行写入路径（[updateSettings]），写入成功后会推送全量快照，
     * hook 侧立刻切到新配置。同时下发一次「触发位置已明确指定」，清掉拖动换边
     * 留下的本地覆盖，避免导入的侧边条位置被旧覆盖顶掉。
     */
    fun importSettings(settings: ModuleSettingsSnapshot) {
        updateSettings { settings }
        notifySideDefault(settings.sidebarSides)
    }

    /**
     * 请求重启作用域（安全中心后台进程）。
     *
     * 模块只接受带共享身份的这条指令并校验发送方 UID；接收方延迟结束自身进程，
     * 系统重新拉起后 LSPosed 会重新加载最新模块。只发不等回执：进程退出本身
     * 不会有回执，界面只提示"已发送"。
     */
    fun restartScope() {
        val intent = Intent(ModulePreferences.ACTION_RESTART_SCOPE)
        val options = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        try {
            context.sendBroadcast(intent.setPackage(ModulePreferences.INJECTION_TARGET_PACKAGE), null, options)
        } catch (_: RuntimeException) {
            // 接收方不在时忽略：没有可重启的作用域进程。
        }
    }

    fun requestMissingScopes() {
        worker.execute {
            val connection = activeConnection ?: return@execute
            val current = mutableState.value
            if (!current.canRequestScope) return@execute
            val requested = current.missingScopes.toList()
            val requesting = current.copy(isRequestingScope = true, issue = null)
            activeConnection = connection.copy(confirmedState = requesting)
            mutableState.value = requesting
            try {
                connection.service.requestScope(
                    requested,
                    object : XposedService.OnScopeEventListener {
                        override fun onScopeRequestApproved(approved: List<String>) {
                            worker.execute { refreshAfterScopeRequest(connection) }
                        }

                        override fun onScopeRequestFailed(message: String) {
                            worker.execute { finishScopeRequestWithError(connection) }
                        }
                    },
                )
            } catch (exception: XposedService.ServiceException) {
                finishScopeRequestWithError(connection)
            } catch (exception: UnsupportedOperationException) {
                finishScopeRequestWithError(connection)
            } catch (exception: SecurityException) {
                finishScopeRequestWithError(connection)
            } catch (exception: RuntimeException) {
                finishScopeRequestWithError(connection)
            }
        }
    }

    private fun updateSettings(transform: (ModuleSettingsSnapshot) -> ModuleSettingsSnapshot) {
        worker.execute {
            val connection = activeConnection ?: return@execute
            val previous = mutableState.value
            if (!previous.canChangeSettings) return@execute
            val next = transform(previous.settings)
            if (next == previous.settings) return@execute
            mutableState.value = previous.copy(isUpdating = true, issue = null)
            val committed = commitSettings(connection.preferences, next)
            if (activeConnection?.service !== connection.service) return@execute
            if (committed) {
                val confirmed = previous.copy(settings = next, isUpdating = false, issue = null)
                activeConnection = connection.copy(confirmedState = confirmed)
                mutableState.value = confirmed
                // 任何设置变更都推送一次：跨进程 SharedPreferences 的变更监听不可靠，
                // 只推固定项会让"详细日志""自动收窗"这类开关停留在旧快照里。
                notifySettingsChanged(next)
            } else {
                isolateFailedConnection(connection, previous)
            }
        }
    }

    private fun notifySettingsChanged(settings: ModuleSettingsSnapshot) {
        val intent = Intent(ModulePreferences.ACTION_PINNED_TARGETS_CHANGED).apply {
            putExtra(
                ModulePreferences.EXTRA_PINNED_TARGETS,
                PinnedTargetCodec.encodeList(settings.pinnedTargets),
            )
            putExtra(ModulePreferences.EXTRA_PINS_SAVED, settings.pinsSaved)
            putExtra(ModulePreferences.EXTRA_MODULE_ENABLED, settings.enabled)
            // 全量快照：hook 侧拿到就能直接 override，不必依赖 remote preferences 的 reload。
            putExtra(
                ModulePreferences.EXTRA_SETTINGS,
                SettingsBundle.write(settings),
            )
        }
        // 必须共享身份：接收方用 getSentFromUid() 校验发起者，普通广播拿到的是 -1，
        // 会被当作伪造请求丢弃（实测固定项变更从未送达 system_server）。
        val options = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        try {
            // 接收方只有 system_server（本模块唯一的作用域）。
            context.sendBroadcast(intent.setPackage(ModulePreferences.INJECTION_TARGET_PACKAGE), null, options)
        } catch (_: RuntimeException) {
            // Remote preference commit remains authoritative if a target process is unavailable.
        }
    }

    private fun handleServiceBind(service: XposedService) {
        if (diedBeforeBind.remove(service) != null) return
        if (liveServices.put(service, Unit) != null) return
        pendingServices[service] = Unit
        reconcileServices()
    }

    private fun handleServiceDied(service: XposedService) {
        if (liveServices.remove(service) == null) {
            diedBeforeBind[service] = Unit
            return
        }
        pendingServices.remove(service)
        unavailableServices.remove(service)
        if (activeConnection?.service === service) activeConnection = null
        reconcileServices()
    }

    private fun reconcileServices() {
        if (liveServices.size > 1) {
            mutableState.value = multipleServicesState()
            return
        }
        val service = liveServices.keys.firstOrNull()
        if (service == null) {
            activeConnection = null
            mutableState.value = FrameworkConnectionState()
            return
        }
        activeConnection?.takeIf { it.service === service }?.let { connection ->
            mutableState.value = connection.confirmedState
            return
        }
        unavailableServices[service]?.let { state ->
            mutableState.value = state
            return
        }
        if (pendingServices.remove(service) != null) {
            activateService(service)
            return
        }
        mutableState.value =
            FrameworkConnectionState(
                status = FrameworkConnectionStatus.Error,
                issue = FrameworkConnectionIssue.ConnectionFailed,
            )
    }

    private fun activateService(service: XposedService) {
        val result = probeService(service)
        if (result.connection != null) {
            unavailableServices.remove(service)
            activeConnection = result.connection
        } else {
            activeConnection = null
            unavailableServices[service] = result.state
        }
        mutableState.value = result.state
    }

    private fun probeService(service: XposedService): ProbeResult {
        var frameworkName: String? = null
        var frameworkVersion: String? = null
        var apiVersion: Int? = null
        return try {
            apiVersion = service.apiVersion
            frameworkName = service.frameworkName.normalizedMetadata()
            frameworkVersion = service.frameworkVersion.normalizedMetadata()
            val properties = service.frameworkProperties
            when {
                apiVersion < XposedService.API_102 ->
                    ProbeResult.failure(frameworkName, frameworkVersion, apiVersion, FrameworkConnectionIssue.ServiceApiTooOld)
                properties and XposedService.PROP_CAP_REMOTE == 0L ->
                    ProbeResult.failure(frameworkName, frameworkVersion, apiVersion, FrameworkConnectionIssue.RemoteCapabilityMissing)
                properties and XposedService.PROP_CAP_SYSTEM == 0L ->
                    ProbeResult.failure(frameworkName, frameworkVersion, apiVersion, FrameworkConnectionIssue.SystemCapabilityMissing)
                else -> {
                    val preferences = service.getRemotePreferences(ModulePreferences.GROUP)
                    val settings = readOrRepairSettings(preferences) ?: return ProbeResult.error(
                        frameworkName,
                        frameworkVersion,
                        apiVersion,
                        FrameworkConnectionIssue.WriteFailed,
                    )
                    val scopes =
                        service.scope.mapNotNullTo(linkedSetOf()) {
                            FrameworkConnectionState.normalizeScope(it)
                        }
                    ProbeResult.connected(service, preferences, frameworkName, frameworkVersion, apiVersion, settings, scopes)
                }
            }
        } catch (exception: XposedService.ServiceException) {
            ProbeResult.error(frameworkName, frameworkVersion, apiVersion)
        } catch (exception: UnsupportedOperationException) {
            ProbeResult.failure(frameworkName, frameworkVersion, apiVersion, FrameworkConnectionIssue.RemoteCapabilityMissing)
        } catch (exception: SecurityException) {
            ProbeResult.error(frameworkName, frameworkVersion, apiVersion)
        } catch (exception: RuntimeException) {
            ProbeResult.error(frameworkName, frameworkVersion, apiVersion)
        }
    }

    private fun readOrRepairSettings(preferences: SharedPreferences): ModuleSettingsSnapshot? =
        try {
            ModuleSettingsSnapshot.readFrom(preferences)
        } catch (exception: ClassCastException) {
            ModuleSettingsSnapshot().takeIf { defaults -> commitSettings(preferences, defaults) }
        }

    // KTX edit 返回 Unit；这里必须将远端 commit 的失败结果传回 UI。
    @SuppressLint("UseKtx")
    private fun commitSettings(preferences: SharedPreferences, settings: ModuleSettingsSnapshot): Boolean =
        try {
            settings.writeTo(preferences.edit()).commit()
        } catch (exception: XposedService.ServiceException) {
            false
        } catch (exception: UnsupportedOperationException) {
            false
        } catch (exception: SecurityException) {
            false
        } catch (exception: RuntimeException) {
            false
        }

    private fun isolateFailedConnection(connection: ActiveConnection, previous: FrameworkConnectionState) {
        activeConnection = null
        val failed =
            previous.copy(
                status = FrameworkConnectionStatus.Error,
                isUpdating = false,
                isRequestingScope = false,
                issue = FrameworkConnectionIssue.WriteFailed,
            )
        unavailableServices[connection.service] = failed
        mutableState.value = failed
    }

    private fun refreshAfterScopeRequest(connection: ActiveConnection) {
        if (activeConnection?.service !== connection.service) return
        pendingServices[connection.service] = Unit
        activeConnection = null
        reconcileServices()
    }

    private fun finishScopeRequestWithError(connection: ActiveConnection) {
        if (activeConnection?.service !== connection.service) return
        val failed =
            connection.confirmedState.copy(
                isRequestingScope = false,
                issue = FrameworkConnectionIssue.ScopeRequestFailed,
            )
        activeConnection = connection.copy(confirmedState = failed)
        mutableState.value = if (liveServices.size > 1) multipleServicesState() else failed
    }

    private fun multipleServicesState() =
        FrameworkConnectionState(
            status = FrameworkConnectionStatus.Incompatible,
            issue = FrameworkConnectionIssue.MultipleServices,
        )

    private fun String.normalizedMetadata(): String? = trim().take(MAX_METADATA_LENGTH).ifEmpty { null }

    private data class ActiveConnection(
        val service: XposedService,
        val preferences: SharedPreferences,
        val confirmedState: FrameworkConnectionState,
    )

    private data class ProbeResult(val connection: ActiveConnection?, val state: FrameworkConnectionState) {
        companion object {
            fun connected(
                service: XposedService,
                preferences: SharedPreferences,
                frameworkName: String?,
                frameworkVersion: String?,
                apiVersion: Int,
                settings: ModuleSettingsSnapshot,
                scopes: Set<String>,
            ): ProbeResult {
                val state =
                    FrameworkConnectionState(
                        status = FrameworkConnectionStatus.Connected,
                        frameworkName = frameworkName,
                        frameworkVersion = frameworkVersion,
                        apiVersion = apiVersion,
                        settings = settings,
                        grantedScopes = scopes,
                    )
                return ProbeResult(ActiveConnection(service, preferences, state), state)
            }

            fun failure(name: String?, version: String?, api: Int?, issue: FrameworkConnectionIssue) =
                ProbeResult(
                    null,
                    FrameworkConnectionState(
                        status = FrameworkConnectionStatus.Incompatible,
                        frameworkName = name,
                        frameworkVersion = version,
                        apiVersion = api,
                        issue = issue,
                    ),
                )

            fun error(
                name: String?,
                version: String?,
                api: Int?,
                issue: FrameworkConnectionIssue = FrameworkConnectionIssue.ConnectionFailed,
            ) =
                ProbeResult(
                    null,
                    FrameworkConnectionState(
                        status = FrameworkConnectionStatus.Error,
                        frameworkName = name,
                        frameworkVersion = version,
                        apiVersion = api,
                        issue = issue,
                    ),
                )
        }
    }

    private companion object {
        const val WORKER_THREAD_NAME = "HyperSide-Service"
        const val MAX_METADATA_LENGTH = 80
    }
}
