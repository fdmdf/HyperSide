package io.github.fdmdf.hyperside.platform.hyperos

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import io.github.fdmdf.hyperside.BuildConfig
import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.config.ModuleSettingsSnapshot
import io.github.fdmdf.hyperside.config.PinnedTarget
import io.github.fdmdf.hyperside.config.PinnedTargetCodec
import io.github.fdmdf.hyperside.config.SettingsBundle
import io.github.fdmdf.hyperside.gesture.AdaptiveCornerGestureConfig
import io.github.fdmdf.hyperside.gesture.CornerGestureConfig
import io.github.fdmdf.hyperside.gesture.CornerGestureEngine
import io.github.fdmdf.hyperside.gesture.CornerPilferPolicy
import io.github.fdmdf.hyperside.gesture.CornerSide
import io.github.fdmdf.hyperside.gesture.CornerTriggerRegion
import io.github.fdmdf.hyperside.gesture.GestureAction
import io.github.fdmdf.hyperside.gesture.GesturePhase
import io.github.fdmdf.hyperside.gesture.PointerStreamGate
import io.github.fdmdf.hyperside.hook.ModuleEnvironmentState
import io.github.fdmdf.hyperside.hook.ProcessConfiguration
import io.github.fdmdf.hyperside.platform.AppCatalogSnapshot
import io.github.fdmdf.hyperside.platform.RadialEntry
import io.github.fdmdf.hyperside.platform.SideBarUsageStore
import io.github.fdmdf.hyperside.window.CornerRadialOverlayView
import io.github.fdmdf.hyperside.window.HyperOsSideBarController
import io.github.fdmdf.hyperside.window.CornerTouchRegionView
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * system_server 侧的 HyperOS 手势与浮层协调器。
 *
 * 与 ColorOS 版共用同一套手势状态机与绘制层，只把厂商相关部分换掉：
 * - 目录：LauncherApps（不再依赖智能侧边栏 Binder）；
 * - 启动：`WINDOWING_MODE_FREEFORM`（不再走 OplusZoomWindowManager）；
 * - 任务：直接读 AOSP 任务树（不再读 ColorOS FlexibleTaskController）。
 *
 * 链路：monitor 把整条指针流喂进 [gestureEngine]；引擎判定 Activate 后在这里创建浮层。
 * 浮层主窗口 FLAG_NOT_TOUCHABLE 只负责画，点选由一块只覆盖菜单区域的小窗口接住，
 * 其余区域的外部点击由 monitor 自己"看到"后关闭菜单。
 */
@SuppressLint("PrivateApi")
internal class HyperOsFreeformCoordinator(
    private val context: Context,
    private val classLoader: ClassLoader,
    private val configuration: ProcessConfiguration,
    private val environmentState: ModuleEnvironmentState,
    private val atms: Any,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
) : CornerRadialOverlayView.Listener {
    private val handler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val gestureEngine = CornerGestureEngine()
    private val pilferEngine = CornerGestureEngine()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val tasks = HyperOsTasks(atms, logger)
    private val windowLimit = HyperOsWindowLimit(tasks, logger)
    private val sideBar =
        HyperOsSideBarController(
            context = context,
            windowManager = windowManager,
            handler = handler,
            catalog = { catalogSnapshot },
            // 侧边条有自己的放行判定：不要求手势导航，横屏/游戏屏蔽独立于扇形。
            isAllowed = {
                lastSettings.sideBarActive &&
                    environmentState.isSideBarAllowed(refreshKeyguard = true) &&
                    !lastSettings.isBlacklisted(focusedWindowPackage())
            },
            // 窗口该不该存在：横屏/游戏屏蔽命中时整条撤掉；黑名单则保留把手但让它不响应。
            handlesAllowed = {
                lastSettings.sideBarActive &&
                    environmentState.sideBarHandlesAllowed()
            },
            onCommitted = ::onSideBarCommitted,
            // 两种呼出互斥：拉出侧边条前先把扇形收掉；顺便看一眼频率名次是不是太旧了。
            onBeforeOpen = {
                removeOverlay(immediate = true)
                refreshCatalogIfRankStale()
            },
            logger = logger,
            debug = ::debug,
        )
    private val launcher =
        HyperOsFreeformLauncher(
            context = context,
            isBlocked = { packageName ->
                lastSettings.isZoomLaunchExcluded(packageName) || lastSettings.isBlacklisted(packageName)
            },
            logger = logger,
        )
    private val catalogExecutor =
        ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue<Runnable>(1),
            { task -> Thread(task, CATALOG_THREAD_NAME) },
            ThreadPoolExecutor.DiscardOldestPolicy(),
        )
    /** 侧边条"点开过几次"的本地记录；系统使用统计读不到时，它就是频率排序的唯一依据。 */
    private val usageStore = SideBarUsageStore(context)
    private val appCatalog =
        HyperOsAppCatalog(context, catalogExecutor, logger, usageStore) { snapshot ->
            handler.post {
                if (snapshot.matches(lastSettings)) {
                    catalogSnapshot = snapshot
                    usageRecordedSinceBuild = false
                    overlay?.updateRadialAppearance(snapshot)
                }
            }
        }

    @Volatile private var catalogSnapshot = AppCatalogSnapshot()
    @Volatile private var lastSettings = ModuleSettingsSnapshot(enabled = false)

    /** 版本日志只打一次，避免每次设置变化都刷屏。 */
    private var buildLogged = false

    /** 上次因"名次过期"请求重建的时刻，用于失败重试的节流。 */
    private var rankRefreshRequestedAt = 0L

    /**
     * 自上次构建以来是否又点开过应用。
     *
     * 有的话，下次拉出侧边条就把名次重算一遍——否则刚点热的应用要等满
     * [USAGE_RANK_TTL_MS] 才排上来，用户会发现"我明明刚用过，它还在下面"。
     */
    @Volatile
    private var usageRecordedSinceBuild = false

    private var gestureMonitor: SystemServerGestureMonitor? = null
    @Volatile private var pointerRegistered = false
    @Volatile private var pointerGeneration = 0L
    @Volatile private var cornerStream = false
    @Volatile private var pilferSessionActive = false
    private var activeEnvironmentApproved = false
    private var activeGestureConfig: CornerGestureConfig? = null
    private var pilferConfig: CornerGestureConfig? = null
    private var pilferDownX = 0f
    private var pilferDownY = 0f
    private var pilferLoggedThisGesture = false
    private var lastPointerEventAt = 0L
    private var cancelWatchToken = 0L
    private var cancelWatchScheduled = false
    private var overlayAtLeft = true
    private var overlay: CornerRadialOverlayView? = null
    private var touchRegion: CornerTouchRegionView? = null
    private var overlayWindowType = OVERLAY_WINDOW_TYPE
    private var lastOverlayFailureLogAt = -OVERLAY_FAILURE_LOG_INTERVAL_MS

    private val pointerQueueLock = Any()
    private val pointerStreamGate = PointerStreamGate()
    private var pendingMove: QueuedPointerEvent? = null
    private var movePosted = false

    private data class QueuedPointerEvent(
        val event: MotionEvent,
        val generation: Long,
        val stream: Long,
    )

    private val packageReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (lastSettings.enabled) appCatalog.refresh(lastSettings)
            }
        }

    private val pinnedTargetsReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_PINNED_TARGETS_CHANGED) return
                val encoded = intent.getStringExtra(ModulePreferences.EXTRA_PINNED_TARGETS)
                val bundle = intent.getBundleExtra(ModulePreferences.EXTRA_SETTINGS)
                val pushed =
                    bundle?.let {
                        runCatching { SettingsBundle.read(it, configuration.snapshot) }
                            .onFailure { error ->
                                logger(Log.WARN, "HYPEROS_SETTINGS_BUNDLE_BAD", error)
                            }
                            .getOrNull()
                    }
                // 窗口操作必须在主线程：广播到的是 Binder 线程，直接改窗口会被 WMS 拒绝，
                // 异常被兜住后表现就是"设置改了但界面没动"。
                handler.post {
                    runCatching {
                        if (pushed != null) {
                            // 全量快照：一步到位，完全不依赖 remote preferences 的 reload。
                            configuration.override(pushed)
                        } else {
                            // 老广播（没有全量快照）：退回重读磁盘 + 补固定项。
                            configuration.forceReload()
                            if (encoded != null) {
                                configuration.override(
                                    configuration.snapshot.copy(
                                        enabled = intent.getBooleanExtra(
                                            ModulePreferences.EXTRA_MODULE_ENABLED,
                                            configuration.snapshot.enabled,
                                        ),
                                        pinsSaved = intent.getBooleanExtra(
                                            ModulePreferences.EXTRA_PINS_SAVED,
                                            configuration.snapshot.pinsSaved,
                                        ),
                                        pinnedTargets = PinnedTargetCodec.decodeList(encoded),
                                    ),
                                )
                            }
                        }
                        // 注意别读 lastSettings：配置 listener 是 post 到主线程的，
                        // 这里还没跑完 applySettings，读到的会是上一份快照。
                        val applied = pushed ?: configuration.snapshot
                        debug(
                            "HYPEROS_SETTINGS_APPLIED_MODE_" + (if (pushed != null) "PUSH" else "RELOAD") +
                                "_TRIGGER_" + applied.triggerMode.name +
                                "_SIDEBAR_" + applied.sideBarActive +
                                "_SIDES_" + applied.sidebarSides.name,
                        )
                    }.onFailure { logger(Log.WARN, "HYPEROS_SETTINGS_APPLY_FAILED", it) }
                }
            }
        }

    /**
     * 设置页「恢复默认位置」。
     *
     * 把手位置存在 system_server 自己的文件里，设置进程改不了，所以只能反过来
     * 收一条指令；指令失败也只是位置不复位，不影响任何开关。
     */
    private val sidebarResetReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_RESET_SIDEBAR_HANDLE) return
                handler.post {
                    runCatching { sideBar.resetHandlePosition() }
                        .onFailure { logger(Log.WARN, "HYPEROS_SIDEBAR_RESET_FAILED", it) }
                }
            }
        }

    /**
     * 设置页明确选了「侧边条触发位置」：清掉拖动换边留下的本地覆盖。
     *
     * 只有"拖过去、又在设置里选回原来那一侧"这一种情形需要它——那时配置值与拖动前
     * 一模一样，快照上看不出变化，不额外说一声，把手会一直停在拖过去的那边。
     */
    private val sidebarSideDefaultReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_SIDEBAR_SIDE_DEFAULT) return
                handler.post {
                    runCatching { sideBar.clearSideOverride() }
                        .onFailure { logger(Log.WARN, "HYPEROS_SIDEBAR_SIDE_DEFAULT_FAILED", it) }
                }
            }
        }

    /**
     * 设置页「清除使用记录」。
     *
     * 与把手位置同理：使用记录由 system_server 侧写入，设置进程只能下发指令。
     * 清空后目录需要重建一次，否则屏幕上还是旧顺序。
     */
    private val sidebarUsageClearReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_CLEAR_SIDEBAR_USAGE) return
                handler.post {
                    runCatching {
                        usageStore.clear()
                        appCatalog.refresh(lastSettings, reloadApps = true)
                    }.onFailure { logger(Log.WARN, "HYPEROS_SIDEBAR_USAGE_CLEAR_FAILED", it) }
                }
            }
        }

    /**
     * 设置页右上角「重启作用域」。
     *
     * 模块注入在安全中心后台进程（com.miui.securitycenter.remote）里，且模块类不支持热替换，
     * 装上新 APK 后必须让这个进程重启一次才会重新加载模块。这里只结束自身进程（SIGKILL），
     * 不碰安全中心其他进程；系统会把这个常驻进程重新拉起，LSPosed 随之重新走一遍
     * onModuleLoaded，相当于重启作用域。
     */
    private val restartScopeReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ModulePreferences.ACTION_RESTART_SCOPE) return
                // 导出广播：只认模块应用自己发来的指令（发送方带 shareIdentity 才读得到真实 UID）。
                if (!isSentByModuleApp(sentFromUid)) {
                    logger(Log.WARN, "HYPEROS_RESTART_SCOPE_REJECTED_UID_" + sentFromUid, null)
                    return
                }
                logger(Log.INFO, "HYPEROS_RESTART_SCOPE_REQUESTED", null)
                // 留一点时间让广播事务结束、日志落盘，再结束本进程由系统拉起。
                handler.postDelayed(
                    { android.os.Process.killProcess(android.os.Process.myPid()) },
                    RESTART_SCOPE_DELAY_MS,
                )
            }
        }

    /** 只有模块应用（[ModulePreferences.MODULE_PACKAGE]）发来的广播才算数。 */
    private fun isSentByModuleApp(uid: Int): Boolean {
        if (uid < 0) return false
        return runCatching {
            context.packageManager.getPackagesForUid(uid)
                ?.contains(ModulePreferences.MODULE_PACKAGE) == true
        }.getOrDefault(false)
    }

    fun start() {
        // 这里是 system_server 的主线程：任何未捕获异常都等于开机失败。
        // 整段包一层，失败只记日志，模块静默失效，不影响系统。
        handler.post {
            runCatching {
                environmentState.start(context)
                environmentState.observe {
                    runCatching { applySettings(configuration.snapshot) }
                        .onFailure { logger(Log.WARN, "HYPEROS_ENV_OBSERVE_FAILED", it) }
                }
                registerObservers()
                configuration.observe {
                    handler.post {
                        runCatching { applySettings(configuration.snapshot) }
                            .onFailure { logger(Log.WARN, "HYPEROS_CONFIG_OBSERVE_FAILED", it) }
                    }
                }
                prewarmOverlay()
                applySettings(configuration.snapshot)
            }.onFailure { logger(Log.ERROR, "HYPEROS_COORDINATOR_START_FAILED", it) }
        }
        logger(Log.INFO, "HYPEROS_COORDINATOR_READY", null)
    }

    private fun registerObservers() {
        try {
            val filter =
                IntentFilter().apply {
                    addAction(Intent.ACTION_PACKAGE_ADDED)
                    addAction(Intent.ACTION_PACKAGE_REMOVED)
                    addAction(Intent.ACTION_PACKAGE_CHANGED)
                    addAction(Intent.ACTION_PACKAGE_REPLACED)
                    addDataScheme("package")
                }
            context.registerReceiver(packageReceiver, filter, Context.RECEIVER_EXPORTED)
            context.registerReceiver(
                pinnedTargetsReceiver,
                IntentFilter(ModulePreferences.ACTION_PINNED_TARGETS_CHANGED),
                Context.RECEIVER_EXPORTED,
            )
            context.registerReceiver(
                sidebarResetReceiver,
                IntentFilter(ModulePreferences.ACTION_RESET_SIDEBAR_HANDLE),
                Context.RECEIVER_EXPORTED,
            )
            context.registerReceiver(
                sidebarSideDefaultReceiver,
                IntentFilter(ModulePreferences.ACTION_SIDEBAR_SIDE_DEFAULT),
                Context.RECEIVER_EXPORTED,
            )
            context.registerReceiver(
                sidebarUsageClearReceiver,
                IntentFilter(ModulePreferences.ACTION_CLEAR_SIDEBAR_USAGE),
                Context.RECEIVER_EXPORTED,
            )
            context.registerReceiver(
                restartScopeReceiver,
                IntentFilter(ModulePreferences.ACTION_RESTART_SCOPE),
                Context.RECEIVER_EXPORTED,
            )
        } catch (exception: RuntimeException) {
            logger(Log.WARN, "HYPEROS_OBSERVER_REGISTER_FAILED", exception)
        }
    }

    /** 预热：把 Compose 的一次性成本挪到开机后的空闲时段，避免首次呼出 400ms 冻住。 */
    private fun prewarmOverlay() {
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, this, ::debug)
            val params = createOverlayParams()
            params.width = 1
            params.height = 1
            params.alpha = 0.01f
            windowManager.addView(view, params)
            view.begin(
                side = CornerSide.Right,
                catalog = catalogSnapshot,
                x = 0f,
                y = 0f,
                hitRangeDp = lastSettings.radialHitRangeDp,
                iconSizeDp = lastSettings.radialIconSizeDp,
                keepOpen = false,
            )
        } catch (_: Throwable) {
            // 预热失败不影响真手势。
        }
        val warm = view ?: return
        handler.postDelayed(
            {
                runCatching {
                    warm.disposeOverlay()
                    windowManager.removeViewImmediate(warm)
                }
            },
            OVERLAY_PREWARM_LIFETIME_MS,
        )
    }

    private fun applySettings(settings: ModuleSettingsSnapshot) {
        // 每次 system_server 起来只打一条：用户反馈"改了设置却没生效"时，
        // 先看这里就知道跑的是不是新装的那份代码（模块类不能热替换，必须软重启）。
        if (!buildLogged) {
            buildLogged = true
            debug("HYPEROS_BUILD_" + BuildConfig.VERSION_NAME)
        }
        val selectionChanged =
            settings.pinsSaved != lastSettings.pinsSaved ||
                settings.pinnedTargets != lastSettings.pinnedTargets
        lastSettings = settings
        overlay?.setBackdropAlpha(settings.shadePercent / 100f)
        // 两种呼出共用同一份目录，因此只要有任何一种启用，就要保证目录是最新的。
        // 注意不能只看扇形的两侧底角开关：只开侧边条、把扇形关掉的用户同样依赖目录，
        // 旧条件会让这类用户的目录在改设置 / 装应用后不再刷新。
        if (settings.fanActive || settings.sideBarActive) {
            if (selectionChanged || !catalogSnapshot.matches(settings) ||
                catalogSnapshot.radialApps.isEmpty() || catalogSnapshot.sidebarApps.isEmpty()
            ) {
                appCatalog.refresh(settings, reloadApps = true)
            }
        }
        if (settings.fanActive) {
            registerPointerListener()
        } else {
            unregisterPointerListener()
            activeEnvironmentApproved = false
            activeGestureConfig = null
            gestureEngine.cancel()
            removeOverlay()
        }
        // 把手是否常驻只由 sideBarActive 决定；关掉后窗口立即从系统里移除。
        sideBar.applySettings(settings)
    }

    private fun isInCornerZone(event: MotionEvent): Boolean {
        val settings = lastSettings
        if (!settings.fanActive) return false
        if (!environmentState.isGestureAllowed()) return false
        val metrics = context.resources.displayMetrics
        return CornerTriggerRegion.detectSide(
            x = event.x,
            y = event.y,
            displayWidth = metrics.widthPixels.toFloat(),
            displayHeight = metrics.heightPixels.toFloat(),
            radius = CornerTriggerRegion.radiusPx(settings.cornerTriggerRangeDp, metrics.density),
            leftEnabled = settings.leftCornerEnabled,
            rightEnabled = settings.rightCornerEnabled,
        ) != null
    }

    private fun registerPointerListener() {
        if (pointerRegistered) return
        val generation = pointerGeneration
        val monitor =
            SystemServerGestureMonitor(
                context = context,
                onEvent = { event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        // 菜单挂着时主窗口不可触摸，事件会穿透到下层应用：
                        // monitor 只"看一眼"有没有点在菜单外，用来关闭菜单。
                        if (overlay != null) {
                            val x = event.x
                            val y = event.y
                            handler.post {
                                runCatching { handleOutsideTouch(x, y) }
                                    .onFailure { logger(Log.WARN, "HYPEROS_OUTSIDE_TOUCH_FAILED", it) }
                            }
                            cornerStream = false
                        } else {
                            cornerStream = isInCornerZone(event)
                        }
                    }
                    if (!cornerStream) {
                        false
                    } else {
                        enqueuePointerEvent(event, generation)
                        // 绝不能在 DOWN 就抢流：pilfer 拿走的是整条流，点击的 UP 也一并拿走。
                        shouldStartPilfer(event)
                    }
                },
                logger = logger,
            )
        if (monitor.start(MONITOR_NAME)) {
            gestureMonitor = monitor
            pointerRegistered = true
            trace("HYPEROS_POINTER_LISTENER_REGISTERED")
        } else {
            logger(Log.WARN, "HYPEROS_POINTER_LISTENER_UNAVAILABLE", null)
        }
    }

    private fun enqueuePointerEvent(event: MotionEvent, generation: Long) {
        if (!pointerRegistered || generation != pointerGeneration) return
        val stream =
            if (event.actionMasked == MotionEvent.ACTION_DOWN) pointerStreamGate.begin()
            else pointerStreamGate.current()
        if (event.actionMasked != MotionEvent.ACTION_DOWN && !pointerStreamGate.shouldForward(stream)) return
        val copy = QueuedPointerEvent(MotionEvent.obtain(event), generation, stream)
        if (event.actionMasked != MotionEvent.ACTION_MOVE) {
            val precedingMove =
                synchronized(pointerQueueLock) {
                    pendingMove.also { pendingMove = null }
                }
            handler.post {
                precedingMove?.let(::processPointerEvent)
                processPointerEvent(copy)
            }
            return
        }
        var shouldPost = false
        synchronized(pointerQueueLock) {
            pendingMove?.event?.recycle()
            pendingMove = copy
            if (!movePosted) {
                movePosted = true
                shouldPost = true
            }
        }
        if (shouldPost) handler.post(::drainPendingMove)
    }

    private fun drainPendingMove() {
        val event =
            synchronized(pointerQueueLock) {
                movePosted = false
                pendingMove.also { pendingMove = null }
            } ?: return
        processPointerEvent(event)
    }

    private fun processPointerEvent(queued: QueuedPointerEvent) {
        val event = queued.event
        try {
            if (queued.generation != pointerGeneration || !pointerRegistered) return
            if (event.actionMasked != MotionEvent.ACTION_DOWN &&
                !pointerStreamGate.shouldForward(queued.stream)
            ) {
                return
            }
            handlePointerEvent(event)
            if (!shouldKeepPointerStream()) {
                activeEnvironmentApproved = false
                activeGestureConfig = null
                pointerStreamGate.ignore(queued.stream)
            }
        } catch (exception: Throwable) {
            gestureEngine.cancel()
            runCatching { removeOverlay() }
            unregisterPointerListener()
            logger(Log.ERROR, "HYPEROS_POINTER_PROCESSING_FAILED", exception)
        } finally {
            event.recycle()
        }
    }

    private fun unregisterPointerListener() {
        pointerGeneration++
        pointerStreamGate.reset()
        clearPendingMove()
        pointerRegistered = false
        gestureMonitor?.stop()
        gestureMonitor = null
    }

    private fun clearPendingMove() {
        synchronized(pointerQueueLock) {
            pendingMove?.event?.recycle()
            pendingMove = null
            movePosted = false
        }
    }

    private fun shouldKeepPointerStream(): Boolean =
        activeEnvironmentApproved && when (gestureEngine.phase) {
            GesturePhase.Armed, GesturePhase.Revealing, GesturePhase.Selecting -> true
            else -> false
        }

    private fun shouldStartPilfer(event: MotionEvent): Boolean =
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pilferEngine.cancel()
                pilferConfig = null
                if (!lastSettings.fanActive || !environmentState.isGestureAllowed()) {
                    false
                } else {
                    val metrics = context.resources.displayMetrics
                    val config =
                        AdaptiveCornerGestureConfig.create(
                            displayWidth = metrics.widthPixels.toFloat(),
                            displayHeight = metrics.heightPixels.toFloat(),
                            touchSlop = touchSlop,
                            density = metrics.density,
                            triggerRangeDp = lastSettings.cornerTriggerRangeDp,
                            leftEnabled = lastSettings.leftCornerEnabled,
                            rightEnabled = lastSettings.rightCornerEnabled,
                        )
                    pilferConfig = config
                    pilferDownX = event.x
                    pilferDownY = event.y
                    pilferEngine.down(event.getPointerId(0), event.x, event.y, config)
                    false
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val config = pilferConfig ?: return false
                val index = event.findPointerIndex(event.getPointerId(0)).coerceAtLeast(0)
                val x = event.getX(index)
                val y = event.getY(index)
                // 抢流时机压到第一个 MOVE：页面滚动按位移累加，多收一帧就多滚一段。
                if (pilferEngine.phase == GesturePhase.Armed) {
                    val downX = pilferDownX
                    val downY = pilferDownY
                    val isLeftSide = downX <= config.displayWidth / 2f
                    val inward = if (isLeftSide) x - downX else downX - x
                    val upward = downY - y
                    val moved = kotlin.math.sqrt(inward * inward + upward * upward)
                    // 阈值用 touchSlop（约 8dp），不是写死的 6px：
                    // 像素阈值在 3x 屏上只有 2dp，手指在角区轻抖一下就抢流，
                    // 表现为"页面点不动"。判定逻辑本身在 CornerPilferPolicy 里，可单测。
                    if (!CornerPilferPolicy.shouldPilfer(moved, touchSlop, inward, upward)) {
                        return false
                    }
                    logFirstPilfer(moved)
                    return true
                }
                pilferEngine.move(
                    event.getPointerId(index),
                    event.pointerCount,
                    x,
                    y,
                    config,
                ) is GestureAction.Activate
            }
            else -> {
                pilferEngine.cancel()
                pilferConfig = null
                false
            }
        }

    private fun logFirstPilfer(movedPx: Float) {
        if (pilferLoggedThisGesture) return
        pilferLoggedThisGesture = true
        trace("HYPEROS_PILFER_AT_" + movedPx.toInt() + "PX")
    }

    private fun handlePointerEvent(event: MotionEvent) {
        val now = SystemClock.uptimeMillis()
        if (pilferSessionActive && now - lastPointerEventAt > SESSION_GAP_MS) {
            trace("HYPEROS_GESTURE_SESSION_RESET_STALE")
            pilferSessionActive = false
            gestureEngine.cancel()
        }
        lastPointerEventAt = now
        // 「更多」面板打开期间，触摸由面板自己的窗口接收。
        // 这里必须先退场：系统手势监视器能看到所有输入，若继续按角区判定，
        // 用户在面板左下角点一下就会被 pilfer 抢走，表现为"点了没反应"。
        if (overlay?.isPanelMode() == true) {
            pilferSessionActive = false
            activeEnvironmentApproved = false
            return
        }
        val settings = lastSettings
        if (!pointerRegistered || !environmentState.isGestureAllowed()) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                trace("HYPEROS_GESTURE_SKIPPED_ENV_" + environmentRejectionReason())
            }
            cancelActiveGesture()
            return
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN && pilferSessionActive) {
            gestureEngine.rebase(event.x, event.y)
            trace("HYPEROS_GESTURE_DOWN_REBASED_" + event.x.toInt() + "_" + event.y.toInt())
            return
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            pilferLoggedThisGesture = false
            trace("HYPEROS_GESTURE_DOWN_" + event.x.toInt() + "_" + event.y.toInt())
            activeEnvironmentApproved = isGestureEnvironmentAllowed()
            if (!activeEnvironmentApproved) {
                trace("HYPEROS_GESTURE_REJECTED_" + environmentRejectionReason())
                activeGestureConfig = null
                return
            }
        } else if (!activeEnvironmentApproved) {
            return
        }
        if (overlay != null && !environmentState.isGestureAllowed()) {
            activeEnvironmentApproved = false
            cancelActiveGesture()
            return
        }
        val metrics = context.resources.displayMetrics
        val config =
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                AdaptiveCornerGestureConfig.create(
                    displayWidth = metrics.widthPixels.toFloat(),
                    displayHeight = metrics.heightPixels.toFloat(),
                    touchSlop = touchSlop,
                    density = metrics.density,
                    triggerRangeDp = settings.cornerTriggerRangeDp,
                    leftEnabled = settings.leftCornerEnabled,
                    rightEnabled = settings.rightCornerEnabled,
                ).also { activeGestureConfig = it }
            } else {
                activeGestureConfig ?: return
            }
        val action =
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    gestureEngine.down(event.getPointerId(0), event.x, event.y, config)
                MotionEvent.ACTION_MOVE -> {
                    val index = event.findPointerIndex(event.getPointerId(0)).coerceAtLeast(0)
                    gestureEngine.move(
                        event.getPointerId(index),
                        event.pointerCount,
                        event.getX(index),
                        event.getY(index),
                        config,
                    )
                }
                MotionEvent.ACTION_UP -> gestureEngine.up(event.getPointerId(event.actionIndex))
                // 抢流后系统可能给旧流补一次 CANCEL：先挂观察窗，没有 MOVE 才按取消收场。
                MotionEvent.ACTION_CANCEL ->
                    if (pilferSessionActive) {
                        scheduleCancelWatch()
                        GestureAction.Ignore
                    } else {
                        gestureEngine.cancel()
                    }
                MotionEvent.ACTION_POINTER_DOWN -> GestureAction.Ignore
                else -> if (gestureEngine.isClaimed) gestureEngine.cancel() else GestureAction.Ignore
            }
        if (event.actionMasked == MotionEvent.ACTION_MOVE || event.actionMasked == MotionEvent.ACTION_UP) {
            cancelWatchOnActivity()
        }
        when (action) {
            is GestureAction.Activate -> {
                pilferSessionActive = true
                trace("HYPEROS_GESTURE_ACTIVATE_" + action.side.name + "_" + action.x.toInt() + "_" + action.y.toInt())
                if (overlay != null && lastSettings.radialKeepOpen) {
                    trace("HYPEROS_GESTURE_ACTIVATE_IGNORED_PINNED")
                    gestureEngine.cancel()
                } else {
                    showOverlay(side = action.side, x = action.x, y = action.y)
                }
            }
            is GestureAction.Update -> {
                val selected = overlay?.updateGesture(action.x, action.y)
                gestureEngine.setSelection(selected)
            }
            is GestureAction.Commit -> {
                val view = overlay
                if (view != null && !view.isSettled() && !lastSettings.radialKeepOpen) {
                    debug("HYPEROS_GESTURE_COMMIT_TOO_EARLY")
                    view.cancelGesture()
                } else {
                    trace("HYPEROS_GESTURE_COMMIT")
                    view?.finishGesture()
                }
            }
            GestureAction.Cancel -> Unit
            GestureAction.Ignore, GestureAction.PassThrough -> Unit
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            activeEnvironmentApproved = false
            activeGestureConfig = null
            pilferSessionActive = false
        }
    }

    /**
     * 名次太旧或变脏就重算一次。
     *
     * 目录原本只在"设置变了 / 应用装卸"时重建，于是用户连用几天应用，
     * 侧边条的顺序也不会有任何变化——看起来就像没按频率排。这里在每次拉出侧边条前
     * 看两个条件：构建时刻超时（[USAGE_RANK_TTL_MS]），或者这次构建之后又点开过应用
     * 且已过 [USAGE_RANK_MIN_INTERVAL_MS]。命中就在后台重建；本次列表仍用旧快照，
     * 下次呼出即按新名次。
     */
    private fun refreshCatalogIfRankStale() {
        if (!lastSettings.enabled) return
        val builtAt = catalogSnapshot.builtAtMs
        val now = SystemClock.uptimeMillis()
        val agedOut = builtAt == 0L || now - builtAt >= USAGE_RANK_TTL_MS
        // 点开过应用、且距上次构建已过一小段：立刻重算，让"刚用过的"下次呼出就靠前。
        val dirty = usageRecordedSinceBuild && now - builtAt >= USAGE_RANK_MIN_INTERVAL_MS
        if (!agedOut && !dirty) return
        // 构建失败时快照不会变新，连续呼出就会反复排队；给一个重试间隔。
        if (now - rankRefreshRequestedAt < USAGE_RANK_RETRY_MS) return
        rankRefreshRequestedAt = now
        appCatalog.refresh(lastSettings, reloadApps = true)
    }

    private fun showOverlay(side: CornerSide, x: Float, y: Float) {
        sideBar.dismiss()
        removeOverlay()
        overlayAtLeft = side == CornerSide.Left
        val hitRangeDp = lastSettings.radialHitRangeDp
        debug(
            "HYPEROS_OVERLAY_HIT_RANGE_" + hitRangeDp + "DP_SIDE_" + side.name +
                "_APPS_" + catalogSnapshot.radialApps.size +
                "_BLACKLIST_" + lastSettings.blacklistPackages.size,
        )
        if (catalogSnapshot.radialApps.isEmpty()) {
            debug("HYPEROS_CATALOG_EMPTY_REFRESH")
            appCatalog.refresh(lastSettings, reloadApps = true)
        }
        val params = createOverlayParams()
        var view: CornerRadialOverlayView? = null
        try {
            view = CornerRadialOverlayView(context, this, ::debug)
            view.setBackdropAlpha(lastSettings.shadePercent / 100f)
            view.begin(
                side = side,
                catalog = catalogSnapshot,
                x = x,
                y = y,
                hitRangeDp = hitRangeDp,
                iconSizeDp = lastSettings.radialIconSizeDp,
                keepOpen = lastSettings.radialKeepOpen,
            )
            overlay = view
            try {
                windowManager.addView(view, params)
                overlayWindowType = OVERLAY_WINDOW_TYPE
                trace("HYPEROS_OVERLAY_SHOWN_" + overlayWindowType)
            } catch (exception: RuntimeException) {
                val fallback = createOverlayParams(type = FALLBACK_OVERLAY_TYPE)
                windowManager.addView(view, fallback)
                overlayWindowType = FALLBACK_OVERLAY_TYPE
                logger(Log.WARN, "HYPEROS_OVERLAY_TYPE_FALLBACK_" + FALLBACK_OVERLAY_TYPE, exception)
            }
            attachTouchRegion()
        } catch (exception: RuntimeException) {
            handleOverlayFailure(view, "HYPEROS_OVERLAY_ADD_FAILED", exception)
        } catch (error: LinkageError) {
            handleOverlayFailure(view, "HYPEROS_OVERLAY_ADD_FAILED", error)
        }
    }

    private fun handleOverlayFailure(
        view: CornerRadialOverlayView?,
        diagnosticCode: String,
        throwable: Throwable,
    ) {
        gestureEngine.cancel()
        if (view != null) {
            overlay = view
            removeOverlay()
        } else {
            overlay = null
        }
        logOverlayFailure(diagnosticCode, throwable)
    }

    private fun environmentRejectionReason(): String {
        val foreground = focusedWindowPackage()
        return when {
            lastSettings.isBlacklisted(foreground) -> "BLACKLISTED_" + foreground
            isCriticalSystemUiForeground() -> "CRITICAL_FOREGROUND"
            else -> environmentState.gestureBlockReason() ?: "UNKNOWN"
        }
    }

    private fun trace(code: String) {
        if (io.github.fdmdf.hyperside.log.VerboseLog.enabled) logger(Log.DEBUG, code, null)
    }

    private fun debug(code: String) {
        if (io.github.fdmdf.hyperside.log.VerboseLog.enabled) logger(Log.DEBUG, code, null)
    }

    private fun logOverlayFailure(diagnosticCode: String, throwable: Throwable) {
        val now = SystemClock.uptimeMillis()
        if (now - lastOverlayFailureLogAt >= OVERLAY_FAILURE_LOG_INTERVAL_MS) {
            lastOverlayFailureLogAt = now
            logger(Log.WARN, diagnosticCode, throwable)
        }
    }

    override fun onEntryCommitted(entry: RadialEntry) {
        val generation = pointerGeneration
        activeEnvironmentApproved = false
        gestureEngine.cancel()
        removeOverlay(immediate = true)
        handler.post {
            if (generation != pointerGeneration) return@post
            runCatching { launchCommittedEntry(entry) }
                .onFailure { logger(Log.WARN, "HYPEROS_LAUNCH_DISPATCH_FAILED", it) }
        }
    }

    /**
     * 侧边条选中后的提交：与扇形完全同一条启动路径，只是贴边方向来自把手的左右。
     */
    private fun onSideBarCommitted(entry: RadialEntry, atLeft: Boolean) {
        overlayAtLeft = atLeft
        activeEnvironmentApproved = false
        gestureEngine.cancel()
        removeOverlay(immediate = true)
        val generation = pointerGeneration
        handler.post {
            if (generation != pointerGeneration) return@post
            runCatching { launchCommittedEntry(entry) }
                .onFailure { logger(Log.WARN, "HYPEROS_LAUNCH_DISPATCH_FAILED", it) }
        }
    }

    private fun launchCommittedEntry(entry: RadialEntry) {
        // 这里**不能**用 isGestureEnvironmentAllowed()：它把桌面、最近任务、负一屏当成
        // "不该呼出"的系统界面（见 CRITICAL_PACKAGES）。那个判定是给"手势要不要开始"
        // 用的；走到这一步时用户已经在列表里点中了一项，这是一条明确的启动指令，
        // 不再是手势。用同一套判定拦在这里，表现就是"在桌面点应用毫无反应"——
        // 侧边条能拉出来、点下去什么都不发生，连日志都没有。
        if (!isLaunchEnvironmentAllowed()) {
            logger(Log.INFO, "HYPEROS_LAUNCH_SKIPPED_" + environmentRejectionReason(), null)
            return
        }
        val target = entry.target as? PinnedTarget.App ?: return
        debug("HYPEROS_LAUNCH_APP_" + target.packageName + "_LEFT_" + overlayAtLeft)
        // 记一次使用：不管这次是新建窗口还是提到前台，用户"用了一次这个应用"都成立。
        // 写盘在独立线程，这里不会被文件 IO 拖住。
        usageStore.record(target.packageName)
        usageRecordedSinceBuild = true
        // 已有可见窗口：提到前台即可。重新启动会被系统复用任务、原地改写窗口形态。
        if (tasks.hasVisibleTask(target.packageName)) {
            if (tasks.bringToFront(target.packageName)) {
                debug("HYPEROS_LAUNCH_FRONT_EXISTING_" + target.packageName)
                return
            }
        }
        when (val result = launcher.launch(
            android.content.ComponentName(target.packageName, target.className),
            atLeft = overlayAtLeft,
        )) {
            HyperOsLaunchResult.Started -> {
                debug("HYPEROS_LAUNCH_APP_OK_" + target.packageName)
                scheduleWindowLimit()
            }
            is HyperOsLaunchResult.Failed -> {
                debug("HYPEROS_LAUNCH_APP_FAILED_" + result.diagnosticCode)
                logger(Log.WARN, result.diagnosticCode, result.cause)
            }
        }
    }

    /**
     * 「自动收窗」：等新窗口真正进入任务树之后，再把超出上限的旧窗口关掉。
     *
     * 延迟不是为了好等，而是必要的：startActivity 返回时任务还没建完，
     * 立刻数树会少数一个，结果就是每开一个窗口就少关一个。
     */
    private fun scheduleWindowLimit() {
        if (!lastSettings.enabled || !lastSettings.autoCloseWindow) return
        val maxCount = lastSettings.zoomMaxWindowCount
        handler.postDelayed(
            {
                runCatching {
                    val closed = windowLimit.enforce(maxCount)
                    if (closed > 0) debug("HYPEROS_WINDOW_LIMIT_CLOSED_" + closed + "_MAX_" + maxCount)
                }.onFailure { logger(Log.WARN, "HYPEROS_WINDOW_LIMIT_FAILED", it) }
            },
            WINDOW_LIMIT_DELAY_MS,
        )
    }

    /**
     * 滑到扇形末尾的三点格松手：面板由模块自己画（见 [CornerRadialOverlayView.showBuiltInMorePanel]）。
     *
     * 与 ColorOS 的区别在于窗口：那边面板是系统侧边栏的独立窗口，只需要把屏幕让出去；
     * 这里面板画在模块自己的浮层里，所以必须先把底部那条触摸层摘掉，再把主窗口从
     * `FLAG_NOT_TOUCHABLE` 改成可触摸，否则面板既点不动也滚不动。
     */
    override fun onMorePanelRequested() {
        val view = overlay
        if (view == null) {
            debug("HYPEROS_MORE_PANEL_NO_OVERLAY")
            return
        }
        if (!isGestureEnvironmentAllowed()) {
            debug("HYPEROS_MORE_PANEL_ENV_BLOCKED")
            removeOverlay()
            return
        }
        if (catalogSnapshot.panelApps.isEmpty()) {
            debug("HYPEROS_MORE_PANEL_EMPTY")
            cancelActiveGesture()
            return
        }
        debug("HYPEROS_MORE_PANEL_OPEN_APPS_" + catalogSnapshot.panelApps.size)
        gestureEngine.cancel()
        detachTouchRegion()
        if (!setOverlayTouchable(true)) {
            debug("HYPEROS_MORE_PANEL_NOT_TOUCHABLE")
            cancelActiveGesture()
            return
        }
        runCatching { view.showBuiltInMorePanel() }
            .onFailure {
                logger(Log.WARN, "HYPEROS_MORE_PANEL_SHOW_FAILED", it)
                removeOverlay()
            }
    }

    /** 浮层主窗口平时不接触摸（手势由底部触摸层代收），开面板时临时改成可触摸。 */
    private fun setOverlayTouchable(touchable: Boolean): Boolean {
        val view = overlay ?: return false
        return try {
            val params = view.layoutParams as? WindowManager.LayoutParams ?: return false
            params.flags =
                if (touchable) {
                    params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                } else {
                    params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                }
            windowManager.updateViewLayout(view, params)
            true
        } catch (exception: RuntimeException) {
            logger(Log.WARN, "HYPEROS_OVERLAY_TOUCHABLE_FAILED", exception)
            false
        }
    }

    override fun onDismissRequested() {
        removeOverlay()
    }

    override fun onCleanupFailed(throwable: Throwable) {
        logOverlayFailure("HYPEROS_OVERLAY_CLEANUP_FAILED", throwable)
    }

    private fun bottomGestureInsetPx(metrics: android.util.DisplayMetrics): Int {
        val resources = context.resources
        val identifier = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val systemHeight =
            if (identifier > 0) {
                runCatching { resources.getDimensionPixelSize(identifier) }.getOrDefault(0)
            } else {
                0
            }
        return if (systemHeight > 0) {
            systemHeight + (4 * metrics.density).toInt()
        } else {
            (BOTTOM_GESTURE_INSET_DP * metrics.density).toInt()
        }
    }

    private fun handleOutsideTouch(x: Float, y: Float) {
        if (overlay == null) return
        val metrics = context.resources.displayMetrics
        val height = metrics.heightPixels.toFloat()
        val inset = bottomGestureInsetPx(metrics).toFloat()
        val menuTop = height - inset - height * CornerTouchRegionView.HEIGHT_FRACTION
        val inMenuRegion = y >= menuTop && y < height - inset
        if (inMenuRegion) return
        trace("HYPEROS_OVERLAY_OUTSIDE_CLOSE")
        cancelActiveGesture()
    }

    private fun attachTouchRegion() {
        detachTouchRegion()
        val metrics = context.resources.displayMetrics
        val inset = bottomGestureInsetPx(metrics)
        val params = CornerTouchRegionView.layoutParams(context, overlayWindowType, inset)
        val view =
            CornerTouchRegionView(context) { event, offsetY ->
                handleTouchRegionEvent(event, offsetY)
            }
        view.screenOffsetY = (metrics.heightPixels - params.height).coerceAtLeast(0)
        try {
            windowManager.addView(view, params)
            touchRegion = view
            trace("HYPEROS_TOUCH_REGION_ATTACHED_H" + params.height)
        } catch (exception: RuntimeException) {
            logger(Log.WARN, "HYPEROS_TOUCH_REGION_FAILED", exception)
        }
    }

    private fun detachTouchRegion() {
        val view = touchRegion ?: return
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: IllegalArgumentException) {
            // 已被系统移除。
        } catch (exception: RuntimeException) {
            // 移除失败时**保留引用**：窗口还在窗口栈里，下一次 attach 前的
            // detachTouchRegion() 还会再试一次。早先是先置 null 再移除，
            // 一旦这里抛异常，那块半屏可触摸窗口就再也没人认得、也永远摘不掉——
            // 表现就是"点哪儿都没反应"，且看不出是谁盖着。
            logger(Log.WARN, "HYPEROS_TOUCH_REGION_REMOVE_FAILED", exception)
            return
        }
        if (touchRegion === view) touchRegion = null
    }

    private fun handleTouchRegionEvent(event: MotionEvent, offsetY: Int) {
        val view = overlay ?: return
        val x = event.x
        val y = event.y + offsetY
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val selected = view.updateGesture(x, y)
                gestureEngine.setSelection(selected)
            }
            MotionEvent.ACTION_UP -> {
                val selected = view.updateGesture(x, y)
                if (selected == null) {
                    trace("HYPEROS_OVERLAY_TOUCH_BLANK_CLOSE")
                    cancelActiveGesture()
                } else {
                    trace("HYPEROS_HIT_RELEASE_TOUCH_REGION")
                    view.finishGesture()
                }
            }
            MotionEvent.ACTION_CANCEL -> view.cancelGesture()
        }
    }

    private fun createOverlayParams(type: Int = overlayWindowType): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.FILL
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            windowAnimations = 0
            title = "HyperSideCornerOverlay"
            // 全屏且不可触摸，但没这一位时下层仍会被判成"被遮挡"：
            // 开了 tapjacking 防护的应用（GitHub）会丢弃整条触摸流，界面正常却点不动。
            HyperOsPrivateFlags.markTrustedOverlay(this)
        }

    private fun scheduleCancelWatch() {
        if (cancelWatchScheduled) return
        cancelWatchScheduled = true
        val token = ++cancelWatchToken
        handler.postDelayed(
            {
                cancelWatchScheduled = false
                if (token != cancelWatchToken) return@postDelayed
                // 观察窗内没有 MOVE 续命：认定流已断，按取消收场。
                runCatching { cancelActiveGesture() }
                    .onFailure { logger(Log.WARN, "HYPEROS_CANCEL_WATCH_FAILED", it) }
            },
            CANCEL_WATCH_MS,
        )
    }

    private fun cancelWatchOnActivity() {
        if (!cancelWatchScheduled) return
        cancelWatchScheduled = false
        cancelWatchToken++
    }

    private fun cancelActiveGesture() {
        gestureEngine.cancel()
        overlay?.cancelGesture()
    }

    private fun removeOverlay(immediate: Boolean = false) {
        detachTouchRegion()
        val view = overlay ?: return
        overlay = null
        try {
            if (immediate) windowManager.removeViewImmediate(view) else windowManager.removeView(view)
        } catch (_: IllegalArgumentException) {
            // 已被系统移除。
        } catch (exception: RuntimeException) {
            logger(Log.WARN, "HYPEROS_OVERLAY_REMOVE_FAILED", exception)
        }
        val cleanupFailure = view.disposeOverlay()
        cleanupFailure?.let { logOverlayFailure("HYPEROS_OVERLAY_DISPOSE_FAILED", it) }
    }

    private fun isGestureEnvironmentAllowed(): Boolean {
        if (!environmentState.isGestureAllowed(refreshKeyguard = true)) return false
        if (isCriticalSystemUiForeground()) return false
        return !lastSettings.isBlacklisted(focusedWindowPackage())
    }

    /**
     * 启动前的环境判定：只问"现在能不能开应用"，不问"能不能呼出"。
     *
     * 与 [isGestureEnvironmentAllowed] 的三点差别，每一条都对应一个真实的失败场景：
     * - **不看系统页面**：桌面、最近任务、负一屏上呼出被禁，但用户在那里点了一项，
     *   应用就该开出来（这正是"桌面点应用没反应"的原因）。
     * - **不要求手势导航**：侧边条是模块自己的窗口，三键导航下同样能按；扇形那条
     *   `gestureNavigation` 前置条件与"能不能启动"无关。
     * - **不看横屏/游戏暂停**：那是"别在这里冒出手势入口"的策略，已经呼出的列表
     *   在旋转后被点，仍然应该把它打开。
     *
     * 保留的是真正会让启动失败或不该启动的两条：模块/显示/锁屏状态，以及前台应用黑名单。
     */
    private fun isLaunchEnvironmentAllowed(): Boolean =
        environmentState.isModuleActive(refreshKeyguard = true) &&
            !lastSettings.isBlacklisted(focusedWindowPackage())

    private fun isCriticalSystemUiForeground(): Boolean {
        focusedWindowPackage()?.let { if (it in CRITICAL_PACKAGES) return true }
        return topRunningPackage()?.let { it in CRITICAL_PACKAGES } ?: false
    }

    private fun topRunningPackage(): String? =
        try {
            val root = readField(atms, "mRootWindowContainer") ?: return null
            val task = findMethod(root.javaClass, "getTopDisplayFocusedRootTask", 0).invoke(root) ?: return null
            val activity = findMethod(task.javaClass, "topRunningActivity", 0).invoke(task) ?: return null
            readField(activity, "packageName") as? String
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    private fun focusedWindowPackage(): String? =
        try {
            val wms = readField(atms, "mWindowManager") ?: return null
            val root = readField(wms, "mRoot") ?: return null
            val display = findMethod(root.javaClass, "getTopFocusedDisplayContent", 0).invoke(root) ?: return null
            val focused = readField(display, "mCurrentFocus") ?: return null
            findMethod(focused.javaClass, "getOwningPackage", 0).invoke(focused) as? String
        } catch (_: ReflectiveOperationException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    private fun findMethod(type: Class<*>, name: String, parameterCount: Int): java.lang.reflect.Method {
        var current: Class<*>? = type
        while (current != null) {
            for (method in current.declaredMethods) {
                if (method.name == name && method.parameterCount == parameterCount) {
                    method.isAccessible = true
                    return method
                }
            }
            current = current.superclass
        }
        throw NoSuchMethodException(type.name + "#" + name)
    }

    private fun readField(instance: Any, name: String): Any? {
        var current: Class<*>? = instance.javaClass
        while (current != null) {
            try {
                return current.getDeclaredField(name).also { it.isAccessible = true }.get(instance)
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return null
    }

    private companion object {
        /** 新窗口进入任务树所需的稳定时间。 */
        const val WINDOW_LIMIT_DELAY_MS = 1_200L
        const val CATALOG_THREAD_NAME = "HyperSide-Catalog"
        const val MONITOR_NAME = "flymefreeform-corner-hyperos"
        const val CANCEL_WATCH_MS = 150L
        const val SESSION_GAP_MS = 800L
        const val BOTTOM_GESTURE_INSET_DP = 40f
        const val OVERLAY_PREWARM_LIFETIME_MS = 400L
        /** 收到「重启作用域」后延迟多久结束本进程：等广播事务收尾并留出日志落盘时间。 */
        const val RESTART_SCOPE_DELAY_MS = 400L
        const val OVERLAY_FAILURE_LOG_INTERVAL_MS = 10_000L

        /**
         * 目录快照的保鲜期。
         *
         * 使用频率是按天的量，没必要每次拉出都重算（枚举几百个应用 + 查统计要几十毫秒）。
         * 半小时一次足够让"今天常用的"排到前面，也不会在连续呼出时反复触发构建。
         */
        const val USAGE_RANK_TTL_MS = 30L * 60 * 1000

        /** 点开过应用后，最快多久允许因"名次脏了"重建一次；避免连续呼出反复构建。 */
        const val USAGE_RANK_MIN_INTERVAL_MS = 30L * 1000

        /** 名次重建失败后的重试间隔：连续呼出时不要每次都重新排队。 */
        const val USAGE_RANK_RETRY_MS = 60L * 1000

        /**
         * 浮层窗口类型。
         *
         * HyperOS 上优先用普通悬浮窗（2038）：这是 system uid 加浮层最稳的一条路，
         * MIUI 的 WMS 不会因为"不是输入法进程"拒绝它。代价是键盘弹出时会盖住扇形；
         * 若系统仍拒绝 2038，再退到输入法对话框层（2011，压在键盘之上）。
         */
        const val OVERLAY_WINDOW_TYPE = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        const val FALLBACK_OVERLAY_TYPE = WindowManager.LayoutParams.TYPE_INPUT_METHOD_DIALOG

        /** 这些界面在前台时不响应呼出：桌面、最近任务、负一屏。 */
        val CRITICAL_PACKAGES =
            setOf(
                "com.miui.home",
                "com.android.systemui",
                "com.miui.securitycenter",
                "com.miui.aod",
            )

        @Suppress("unused")
        const val DISPLAY_ID = Display.DEFAULT_DISPLAY
    }
}
