package io.github.fdmdf.hyperside.window

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.InputMethodManager
import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.config.ModuleSettingsSnapshot
import io.github.fdmdf.hyperside.config.PinnedTarget
import io.github.fdmdf.hyperside.config.SideBarSides
import io.github.fdmdf.hyperside.gesture.CornerSide
import io.github.fdmdf.hyperside.gesture.GestureAction
import io.github.fdmdf.hyperside.gesture.SideBarGeometry
import io.github.fdmdf.hyperside.gesture.SideBarGestureConfig
import io.github.fdmdf.hyperside.gesture.SideBarGestureEngine
import io.github.fdmdf.hyperside.gesture.SideBarInsets
import io.github.fdmdf.hyperside.gesture.SideBarStyle
import io.github.fdmdf.hyperside.platform.AppCatalogSnapshot
import io.github.fdmdf.hyperside.platform.RadialEntry
import io.github.fdmdf.hyperside.platform.hyperos.HyperOsPrivateFlags
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 侧边条模式：常驻把手 + 竖排列表。
 *
 * 三条窗口各司其职：
 * - 把手窗口（[SideBarHandleView]，左右各一）：唯一的触摸入口，常驻；
 * - 列表窗口（[SideBarOverlayView]，全屏、默认不可触摸）：只负责画；
 * - 扇形浮层由宿主在拉出侧边条前关掉，两种呼出不会同时出现。
 *
 * 把手有两种手势，靠按住时长区分：
 * - 直接往内拖（短于设置里的「长按响应」）→ 拉出竖排列表；
 * - 按住不动到长按 → 进入拖动模式，上下移动改变把手在屏幕边缘的位置，
 *   松手写盘（见 [SideBarHandlePositionStore]），重启后保持在原处。
 *
 * 把手的长度、离屏幕边缘的距离（贴边距离）、长按时长与内拖阈值都在设置页可调；
 * 列表的行高、宽度、一屏行数同样如此，由 [SideBarStyle] 统一折算成像素。
 *
 * **开关方式照抄原生侧边栏**（`com.miui.dock.sidebar`，见 [SideBarRevealMotion]）：
 * 只有一条 33dp 的判定线、双向生效、每个 MOVE 都用累计位移重算。越过就整条弹出，
 * 落回来就当场收回——不需要抬手，也没有"半开"这个中间状态。速度完全不参与判定，
 * 所以"甩得太快反而缩回去"这件事从原理上就不再可能发生。
 *
 * 松手的判定与 MOVE 共用同一条线，只是多一层"要不要直接启动应用"：
 * - 触点压在某一项上、且 190ms 的弹出动画已经走完 → 松手即启动，追求快；
 * - 触点不在任何一项上（列表外、行间空隙）→ 什么都不启动，列表留着；
 * - 只是拉出来看看 → 列表留在屏幕上，点哪个开哪个，跟原生侧边栏一致；
 *   只有点列表外才收起，不会因为放着不动自己消失。
 *
 * 生命周期与设置严格绑定：关闭侧边条 / 关掉模块时，把手窗口立即移除，
 * 不在系统里留下任何常驻窗口。
 */
internal class HyperOsSideBarController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val handler: Handler,
    private val catalog: () -> AppCatalogSnapshot,
    private val isAllowed: () -> Boolean,
    /** 把手窗口是否该存在（不含黑名单这类"在但不可点"的判定）。 */
    private val handlesAllowed: () -> Boolean,
    private val onCommitted: (entry: RadialEntry, atLeft: Boolean) -> Unit,
    private val onBeforeOpen: () -> Unit,
    private val logger: (priority: Int, code: String, throwable: Throwable?) -> Unit,
    private val debug: (code: String) -> Unit,
) {
    private val engine = SideBarGestureEngine()
    private val handles = LinkedHashMap<CornerSide, SideBarHandleView>()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val positionStore = SideBarHandlePositionStore(context)

    /**
     * 左右把手各自的纵向比例。
     *
     * 3.5.26 及以前只有一个 `handleFraction`，两侧共用：锁屏会把把手窗口全摘掉，
     * 解锁重建时两边都读同一个值 → "调完右边、解锁后左边也跑到右边那高度"。
     * 现在按侧分开存，任何一侧的动作都只影响自己。
     */
    private val fractions =
        linkedMapOf(
            CornerSide.Left to positionStore.loadFraction(CornerSide.Left),
            CornerSide.Right to positionStore.loadFraction(CornerSide.Right),
        )

    /** 上次重算把手几何时的方向；方向切换时重读该方向自己的槽位（见 [refreshFractionsForOrientation]）。 */
    private var lastOrientationLandscape = isLandscape()

    /** 拖动换边留下的本地覆盖（见 `SideBarSideResolver`）；null = 按配置走。 */
    private var sideOverride: SideBarSides? = positionStore.loadOverride()
    private var sideOverrideBase: SideBarSides? = positionStore.loadOverrideBase()

    /** 解析后的生效侧边：可能来自配置，也可能来自上面那条覆盖。 */
    private var activeSides: SideBarSides = ModulePreferences.DEFAULT_SIDEBAR_SIDES
    /**
     * 正在显示的列表窗口（null = 没在显示）。
     *
     * 与 [overlayView] 分开：窗口本身**常驻复用**，只有"当前是否在显示"会变。
     */
    private var overlay: SideBarOverlayView? = null

    /**
     * 复用的列表 View 实例。
     *
     * 早先这里连着窗口一起常驻，理由是躲开新窗口的进入过渡。3.5.14 之后窗口本身
     * `windowAnimations = 0`、滑入由 View 自己画，那条理由已经消失；常驻一个全屏
     * 悬浮窗反而会让下层应用收到 `FLAG_WINDOW_IS_OBSCURED`，触发 tapjacking 防护的
     * 应用（GitHub）会丢弃整条触摸流。现在只复用 View，窗口按需挂载，
     * 见 [overlayAttached] 与 [detachOverlayWindow]。
     */
    private var overlayView: SideBarOverlayView? = null

    /**
     * 列表窗口此刻是否挂在 WindowManager 上。
     *
     * **不是** [overlay] 的别名：`overlay` 表示"正在显示"，而窗口在收起动画播放期间
     * 仍挂着、不可触摸。空闲态下这个值必须是 false，这是"模块开着但应用点不动"
     * 的修复要点。
     */
    private var overlayAttached = false

    /**
     * 第几次呼出（窗口复用后必须区分会话）。
     *
     * 窗口是同一个实例，光凭 `overlay === view` 判不出"这次淡出属于哪一次呼出"：
     * 收起动画还没走完（90ms）用户又拉出一次，上一轮的收尾回调就会把新一轮的内容清掉。
     * 每次 [showOverlay] 递增，收尾前比对，旧会话的回调一律作废。
     */
    private var overlaySession = 0

    /** 最近一次开始淡出的会话号，用于校验 [onDismissed] 与超时兜底。 */
    private var dismissSession = 0

    /** 诊断用：第一次按下把手时打一条日志，之后不再刷屏。 */
    private var downLogged = false

    private var overlayType = SIDEBAR_OVERLAY_TYPE
    /**
     * 把手窗口类型。正常情况下 `SIDEBAR_HANDLE_TYPE`（层 29，压住返回手势条）；
     * 若系统拒绝（没有 `INTERNAL_SYSTEM_WINDOW`），退到普通悬浮窗，把手照常可用，
     * 只是会重新被返回手势抢触点。
     */
    private var handleType = SIDEBAR_HANDLE_TYPE
    private var overlayTouchable = false

    /**
     * 列表窗口此刻是否可获焦（搜索态）。
     *
     * 与 [overlayTouchable] 分开记：可点 ≠ 可获焦。列表态必须**不可获焦**——
     * 全屏可获焦悬浮窗会把下层应用踢出焦点、还会让输入法误以为要弹出来。
     * 只有进了搜索态才临时打开，退出时立刻关回去。
     */
    private var overlayFocusable = false
    private var downY = 0f

    /** 按下时的屏幕横坐标：每次 MOVE 都拿它算累计内拖距离，这是原生唯一的判定输入。 */
    private var downRawX = 0f

    /**
     * 面板当前的目标态（true = 该展开）。
     *
     * 直接对应原生 `com.miui.dock.sidebar.a#g`：每次 MOVE 用累计位移重算一次，
     * 和它比、不等才播动画。**没有"已经开了就锁定"这一说**——手指往回拉过 33dp
     * 以下，这里翻回 false，面板当场收回，不用等抬手。这就是原生侧边栏的开关方式。
     */
    private var panelOpen = false

    /** 当前环境的系统占位：列表要躲开状态栏与导航条。 */
    private var insets: SideBarInsets = SideBarInsets.None

    private var longPress: Runnable? = null
    private var draggingSide: CornerSide? = null
    private var dragStartRawY = 0f
    private var dragStartTopPx = 0f
    private var dragTopPx = 0f

    /** 拖动起点的屏幕横坐标与窗口 x：横向位移只在这一段里换算，和纵向同一套做法。 */
    private var dragStartRawX = 0f
    private var dragStartLeftPx = 0f
    private var dragLeftPx = 0f

    /** 拖动途中"松手会落在哪一侧"，只在它变化时给一次触感，不每帧刷。 */
    private var dragPreviewSide: CornerSide? = null

    /** 落位 / 飞行动画；非 null 时窗口正被逐帧移动，别的位置计算一律让路。 */
    private var handleFlight: ValueAnimator? = null
    /** 上次落位时的屏幕高度：只有它变了才需要重算把手 y。 */
    private var handleScreenHeight = 0

    /** 每侧把手被系统摘掉后已经补挂过几次，避免反复 add 时刷日志/空转。 */
    private val reattachAttempts = HashMap<CornerSide, Int>()

    private var settings = ModuleSettingsSnapshot(enabled = false)
    private var disposed = false

    /** 当前生效的列表几何：行高、宽度、贴边距离、一屏行数都来自设置。 */
    private val style: SideBarStyle
        get() = SideBarStyle.of(settings)

    fun applySettings(next: ModuleSettingsSnapshot) {
        if (disposed) return
        settings = next
        // 每次设置变化都算一次新的环境：补挂计数归零，让下一轮自检重新有机会救回来。
        reattachAttempts.clear()
        if (!next.sideBarActive) {
            removeHandles()
            dismissOverlay()
            destroyOverlay()
            return
        }
        // 环境屏蔽（横屏 / 游戏 / 锁屏）时**不留窗口**：一条 64dp 的把手横挂在屏幕边上
        // 是实打实的干扰，"留着但不响应"没人能接受。恢复条件成立后环境观察会再调一次
        // 本函数，把手自动回来。黑名单与系统页面不走这里——它们只让把手"在但不可点"，
        // 否则进出一次黑名单应用，把手就再也回不来了。
        if (!handlesAllowed()) {
            removeHandles()
            dismiss()
            destroyOverlay()
            debug("HYPEROS_SIDEBAR_HANDLES_BLOCKED")
            return
        }
        // 左右只看侧边条自己的「侧边条触发位置」，不借用扇形的触发位置；
        // 拖动换边的那一层覆盖在这里叠上去，并在"配置已经表态"时立刻作废。
        val resolution = SideBarSideResolver.resolve(next.sidebarSides, sideOverride, sideOverrideBase)
        if (!resolution.keepOverride && sideOverride != null) {
            sideOverride = null
            sideOverrideBase = null
            positionStore.clearOverride()
            debug("HYPEROS_SIDEBAR_SIDE_OVERRIDE_CLEARED_" + next.sidebarSides.name)
        }
        activeSides = resolution.sides
        syncHandle(CornerSide.Left, resolution.sides.left)
        syncHandle(CornerSide.Right, resolution.sides.right)
        // 旋屏、改显示大小、改把手长度/贴边距离都走这里：参数变了就重算一次窗口位置。
        reapplyHandleGeometry()
        // 列表窗口**不预建**。
        //
        // 3.5.16 及以前这里会 ensureOverlayView()，理由是"热身"——避免第一次呼出赶上
        // 新窗口的进入过渡。那条理由在 3.5.14 之后已经不成立：窗口 own 的
        // `windowAnimations = 0` + `alpha = 1`，且整条的滑入由 View 自己画，
        // 系统不再给这个窗口淡入。
        //
        // 反过来，常驻一个 MATCH_PARENT 的悬浮窗代价很大：它在系统看来始终"盖在
        // 当前应用上面"，下层收到的事件带 FLAG_WINDOW_IS_OBSCURED；开了 tapjacking
        // 防护的应用（GitHub）会因此丢弃整条触摸流——界面正常显示却点不动。
        // 空闲时屏幕上不该存在属于模块的窗口，这是"开模块就点不动"的根因。
        debug(
            "HYPEROS_SIDEBAR_HANDLES_L" + resolution.sides.left +
                "_R" + resolution.sides.right +
                "_LIVE_L" + handles.containsKey(CornerSide.Left) +
                "_R" + handles.containsKey(CornerSide.Right) +
                "_OFFSET" + next.sidebarEdgeOffsetDp +
                "_PA" + next.sidebarPanelAlpha +
                "_CA" + next.sidebarContentAlpha +
                "_SETTLE" + next.sidebarSettleMs,
        )
        // 环境不再成立（横屏 / 游戏 / 锁屏 / 命中黑名单 / 关总开关）时，已经拉出的列表立即收起。
        // 取消超时收起后没有计时器兜底，这一步是唯一的"自己消失"路径，否则横屏后
        // 列表会横着挂在屏幕中间，直到用户碰它一下才走。
        if (overlay != null && !isAllowed()) dismiss()
    }

    fun dismiss() {
        cancelLongPress()
        engine.cancel()
        dismissOverlay()
    }

    fun dispose() {
        disposed = true
        dismiss()
        removeHandles()
        destroyOverlay()
    }

    /** 设置页「恢复默认位置」：清掉本地记录，把两个把手都挪回屏幕上段、回到配置那一侧。 */
    fun resetHandlePosition() {
        if (disposed) return
        cancelHandleFlight()
        positionStore.reset()
        fractions[CornerSide.Left] = ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION
        fractions[CornerSide.Right] = ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION
        sideOverride = null
        sideOverrideBase = null
        draggingSide = null
        // 回到「触发位置」选的那一侧：先补上该有的，再摘掉拖过去的那一只。
        activeSides = settings.sidebarSides
        syncHandle(CornerSide.Left, activeSides.left)
        syncHandle(CornerSide.Right, activeSides.right)
        for ((side, view) in handles.toList()) {
            // capture=false：这次就是要覆盖窗口里的旧位置，不能反被它读回去。
            applyHandleGeometry(side, view, capture = false)
            view.setDragging(false)
            view.setFloating(false)
            debug("HYPEROS_SIDEBAR_HANDLE_RESET_" + side.name)
        }
    }

    /**
     * 设置页明确指定了默认一侧：拖动换边留下的覆盖作废，把手回到配置那一侧。
     *
     * 纵向位置不动（那一份是用户单独拖出来的），只是把"哪一侧"还给配置。
     */
    fun clearSideOverride() {
        if (disposed || sideOverride == null) return
        cancelHandleFlight()
        sideOverride = null
        sideOverrideBase = null
        positionStore.clearOverride()
        activeSides = settings.sidebarSides
        syncHandle(CornerSide.Left, activeSides.left)
        syncHandle(CornerSide.Right, activeSides.right)
        reapplyHandleGeometry()
        debug("HYPEROS_SIDEBAR_SIDE_DEFAULT_APPLIED_" + activeSides.name)
    }

    private fun syncHandle(side: CornerSide, enabled: Boolean) {
        if (!enabled) {
            removeHandle(side)
            return
        }
        if (handles[side] != null) return
        // 回调里现读 view.side()：把手可以被拖到另一侧，构造时捕获的 side 会过期，
        // 过期之后这次触摸算到哪一侧、列表从哪边弹出就全错了。
        lateinit var view: SideBarHandleView
        view =
            SideBarHandleView(context, side) { event ->
                runCatching { handleTouch(view, event) }
                    .getOrElse {
                        logger(Log.WARN, "HYPEROS_SIDEBAR_TOUCH_FAILED", it)
                        false
                    }
            }
        fun buildParams(type: Int): WindowManager.LayoutParams {
            // 首帧就要落在安全位置：本地存的可能还是旧版默认的 0.5（正躺在返回手势区里），
            // 等下一次 applySettings 再夹就晚了——那一瞬间按下会被返回抢走。
            val metrics = context.resources.displayMetrics
            val density = metrics.density
            val height = handleHeightPx(density)
            return SideBarHandleView.layoutParams(
                context = context,
                type = type,
                side = side,
                fraction =
                    gestureZoneClamp(
                        fractionOf(side),
                        density,
                        metrics.heightPixels,
                        height,
                    ),
                heightDp = settings.sidebarHandleLengthDp,
                edgeOffsetDp = settings.sidebarEdgeOffsetDp,
            )
        }
        try {
            windowManager.addView(view, buildParams(handleType))
        } catch (exception: RuntimeException) {
            // 层 29 要求 INTERNAL_SYSTEM_WINDOW。拿不到就退回普通悬浮窗：
            // 把手必须存在（否则侧边条整个消失），但那时会重新被返回手势压住。
            logger(Log.WARN, "HYPEROS_SIDEBAR_HANDLE_LAYER_FALLBACK_" + side.name, exception)
            handleType = SIDEBAR_HANDLE_FALLBACK_TYPE
            try {
                windowManager.addView(view, buildParams(handleType))
            } catch (inner: RuntimeException) {
                logger(Log.WARN, "HYPEROS_SIDEBAR_HANDLE_ADD_FAILED_" + side.name, inner)
                return
            }
        }
        handles[side] = view
        handleScreenHeight = context.resources.displayMetrics.heightPixels
        debug("HYPEROS_SIDEBAR_HANDLE_ADDED_" + side.name + "_TYPE_" + handleType)
        verifyHandlePlacement(side, view)
        verifyHandleAttributes(side, view)
    }

    /**
     * 落窗后把窗口参数从 `ViewRootImpl` 读回来，确认三件事真的生效了：
     * `type` 有没有被系统改回去、`miuiFlags` 的 32 位有没有设上、`flags` 是不是原生那一套。
     *
     * 这几个值都改不了窗口行为，**只用来分锅**：
     * - 日志里 `TYPE_2026` 而按下把手仍触发返回 → 问题不在窗口层；
     * - 日志里 `TYPE_2038` → 系统把类型拒了，[handleType] 回退过；
     * - 根本没有 `ATTRS` 这条 → `ViewRootImpl` 还没挂上，看 `HANDLE_ADD_FAILED`。
     */
    private fun verifyHandleAttributes(side: CornerSide, view: SideBarHandleView) {
        view.post {
            if (disposed || handles[side] !== view) return@post
            runCatching {
                val root = view.parent ?: return@post
                val field = root.javaClass.getDeclaredField("mWindowAttributes")
                field.isAccessible = true
                val attrs = field.get(root) as? WindowManager.LayoutParams ?: return@post
                val miui =
                    runCatching { attrs.javaClass.getField("miuiFlags").getInt(attrs) }
                        .getOrDefault(-1)
                debug(
                    "HYPEROS_SIDEBAR_HANDLE_ATTRS_" + side.name +
                        "_TYPE_" + attrs.type +
                        "_MIUI_" + miui +
                        "_FLAGS_" + attrs.flags,
                )
            }.onFailure { logger(Log.DEBUG, "HYPEROS_SIDEBAR_HANDLE_ATTRS_FAILED", it) }
        }
    }

    private fun removeHandle(side: CornerSide) {
        val view = handles.remove(side) ?: return
        if (draggingSide == side) draggingSide = null
        runCatching { windowManager.removeViewImmediate(view) }
            .onFailure { logger(Log.WARN, "HYPEROS_SIDEBAR_HANDLE_REMOVE_FAILED", it) }
    }

    private fun removeHandles() {
        cancelLongPress()
        cancelHandleFlight()
        for (side in handles.keys.toList()) removeHandle(side)
    }

    /** 侧边条列表的条目：优先用侧边条专用目录，老快照没有这份时退回扇形目录。 */
    private fun entriesOf(snapshot: AppCatalogSnapshot): List<RadialEntry> =
        snapshot.sidebarApps.ifEmpty { snapshot.radialApps }

    /**
     * 把手窗口里的触摸。
     *
     * 坐标一律用 raw：把手窗口本身只有 32dp 宽，局部坐标没有意义；
     * 列表的定位与行号必须和屏幕坐标对齐。
     */
    private fun handleTouch(handle: SideBarHandleView, event: MotionEvent): Boolean {
        val side = handle.side()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 一次性诊断：按下能进到这里，说明窗口已经赢下了这次触摸的归属。
                // 若日志里始终没有这一条，而 `HANDLE_ATTRS_..._TYPE_2026` 在，
                // 那问题就只剩"窗口没收到事件"，与手势逻辑无关。
                if (!downLogged) {
                    downLogged = true
                    debug("HYPEROS_SIDEBAR_HANDLE_DOWN_" + side.name)
                }
                // 只有窗口已经不在了（被系统摘掉、上一次会话已销毁）才清理残留。
                // **正在收起的面板绝不能在这里摘**：用户没等它缩完就又拉出来时，
                // 摘掉窗口 = 面板从眼前消失，接着又从屏幕外重新滑入，中间空一帧——
                // 这就是"一闪而过"。原生侧边条的面板窗口全程常驻，任何一次按下
                // 都不会让它消失，这里与之一致：保留它，交给本次手势从当前位置接着走。
                if (!overlayAttached) overlay?.let { hideOverlayContent(it) }
                // 上一次"收起"挂的超时兜底必须作废，否则它会在 520ms 后把这一轮
                // 刚拉出来的窗口摘掉（用户在手势中途看到面板凭空消失）。
                dismissSession = -1
                if (!isAllowed()) return false
                // 换边飞行的半路上被按下：立刻停在当前位置交给这次手势，
                // 否则动画会在手指按着的时候继续把它拽走。（放在权限判断之后——
                // 这次触摸不归我们时，动画要照常跑完。）
                cancelHandleFlight()
                // 旋转后把手可能已经被算到屏幕外：先按当前高度纠正一次，再照常处理触摸。
                ensureHandleOnScreen()
                val entries = entriesOf(catalog())
                if (entries.isEmpty()) {
                    debug("HYPEROS_SIDEBAR_EMPTY_CATALOG")
                    // 让系统继续处理这次触摸：把手在内容为空时等同不存在。
                    return false
                }
                downY = event.rawY
                downRawX = event.rawX
                // 目标态取面板此刻的**目标方向**，不是"面板还在不在"（原生 `a#g`）。
                // - 完整展开 / 正在展开 → true
                // - 正在收回（哪怕还剩半条）→ false
                // 取"还在不在"的话，用户没等它缩完就再拉，第一次 MOVE 的 `want=true`
                // 会被"目标没变"挡掉，那段收回动画继续跑完，面板从眼前彻底消失，
                // 之后才从 0 重新弹出——正是"闪一下"的成因。
                panelOpen = overlay?.isOpening() ?: false
                // 面板已在屏幕上、且这一次按下最终只是"点一下"时，松手要能关掉它：
                // 由 UP 分支按同一条 33dp 线判定（dx 不足即收），无需在这里预设。
                // 列表要躲开状态栏/导航条，这里把当前环境读一次；横竖屏切换后
                // 每次按下都会重新读，不需要监听配置变化。
                insets = SystemBarInsets.of(context)
                val metrics = context.resources.displayMetrics
                // 接管阈值与「拉出判定线」是两件事：
                // - 接管阈值只决定"什么时候把这条触摸流算作拉列表"，取一个很小的值，
                //   让面板能在判定线之前就准备好窗口（原生的把手窗口本来就是自己的，
                //   不存在接管这一步）；
                // - 真正的开关判定是 [wantsOpenAt] 那条可调的判定线。
                // 两者曾经是同一个值，结果是把判定线调大时会连带"接管得更晚"，
                // 手指在 18–40dp 之间完全没有反馈。
                val claimThreshold =
                    min(
                        max(touchSlop, metrics.density * CLAIM_THRESHOLD_DP),
                        metrics.density *
                            ModulePreferences.coerceSidebarInwardThresholdDp(
                                settings.sidebarInwardThresholdDp,
                            ),
                    )
                val config =
                    SideBarGestureConfig(
                        side = side,
                        originX = event.rawX,
                        originY = event.rawY,
                        displayWidth = metrics.widthPixels.toFloat(),
                        displayHeight = metrics.heightPixels.toFloat(),
                        itemCount = entries.size,
                        density = metrics.density,
                        inwardThreshold = claimThreshold,
                    )
                engine.down(event.getPointerId(0), event.rawX, event.rawY, config)
                scheduleHandleDrag(handle)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingSide == side) {
                    moveHandle(event.rawX, event.rawY)
                    return true
                }
                // 手指一动手就不该再进拖动模式：那是"拉列表"，不是"挪把手"。
                if (abs(event.rawY - downY) > touchSlop || engine.isClaimed) cancelLongPress()
                val index = event.findPointerIndex(event.getPointerId(0)).coerceAtLeast(0)
                val action = engine.move(event.getPointerId(index), event.rawX, event.rawY)
                return when (action) {
                    is GestureAction.Activate -> {
                        cancelLongPress()
                        // 控件接管触摸的那一刻面板还是"关"的：内拖可能只有起手阈值那么多，
                        // 离原生那条 33dp 还差一截。窗口先挂上、完全藏在屏幕外，
                        // 越过判定线时才真正滑出来——素材早就绪，弹出不用等一次 addView。
                        showOverlay(action.side, action.y)
                        // 起手阈值被调到 33dp 以上时，接管的瞬间就已经越线，直接展开。
                        if (wantsOpenAt(side, action.x)) setPanelOpen(side, true)
                        true
                    }
                    is GestureAction.Update -> {
                        // 逐帧重算目标态，跟原生 `a#i` 里那句 `if (a.g != toPanel)` 同一件事。
                        // 手指往回拉就会翻回 false，面板当场收回——**不需要抬手**。
                        val want = wantsOpenAt(side, action.x)
                        if (want != panelOpen) setPanelOpen(side, want)
                        // 手指位移只换算高亮，列表一格都不滚（见 SideBarOverlayView.updateFinger）。
                        // 面板没露出来时不高亮：亮一行等于告诉用户"已经选中"，可他什么都没看到。
                        // 点选模式下整段手势都不高亮——真正的挑选在松手之后。
                        if (!settings.sidebarTapToLaunch) {
                            if (panelOpen) {
                                overlay?.updateFinger(action.y)?.let(engine::setSelection)
                            } else {
                                overlay?.clearSelection()
                            }
                        }
                        true
                    }
                    GestureAction.Cancel -> {
                        // 引擎只在"还没接管"时给 Cancel（接管之后不再作废手势，见
                        // [SideBarGestureEngine.move]）。这里什么都不做，尤其**不能**
                        // 收起面板——那等于用一次误触否决用户已经拉出来的列表。
                        true
                    }
                    GestureAction.PassThrough, GestureAction.Ignore, is GestureAction.Commit -> true
                }
            }
            MotionEvent.ACTION_UP -> {
                cancelLongPress()
                if (draggingSide == side) {
                    finishHandleDrag(handle)
                    return true
                }
                val action = engine.up(event.getPointerId(event.actionIndex))
                val view = overlay
                if (view == null) {
                    // 没越过起手阈值：这次触摸从头到尾都没让列表露过面（比如"按一下手抖"）。
                    // 直接把把手恢复原样，屏幕上不留任何痕迹。
                    handles[side]?.animateRevealDim(0f)
                    return true
                }
                // 抬手判定与 MOVE 用的是同一个式子、同一份累计位移（原生 `h#j` 里
                // `if ((!a.e(m, p5)) && ...) g()` 就是这句），所以"拉出来又推回去再松手"
                // 一定是关的，"推回去又拉出来再松手"一定是开的，不存在两套规则打架。
                val open = wantsOpenAt(side, event.rawX)
                debug(
                    "HYPEROS_SIDEBAR_GESTURE_END_UP_inward_${inwardOf(side, event.rawX).toInt()}" +
                        "_open_$open",
                )
                if (!open) {
                    if (panelOpen) setPanelOpen(side, false)
                    dismissOverlay()
                    return true
                }
                // 中途回落后又推回来：目标态补成"开"，避免 keepOpen 与动画方向不一致。
                if (!panelOpen) setPanelOpen(side, true)
                if (settings.sidebarTapToLaunch) {
                    // 点选模式：只要列表已经拉出来，松手就留成可点的菜单，绝不因为滑到某项就启动。
                    // 可触摸要等这一刻再打开：手势中途把全屏窗口改成可触摸，部分 ROM 会
                    // 直接把当前触摸流打断（把手收到 CANCEL），菜单刚出现就没了。
                    view.clearSelection()
                    keepOpen()
                    return true
                }
                if (action is GestureAction.Commit) {
                    // 只有"触点确实压在某一项上"才启动：落在列表外或行间空隙就什么都不开，
                    // 列表留着等用户重新指。
                    //
                    // 这里**不再要求手指额外滑过半行**。列表拉出时会把起手点那一行放到
                    // 手指下面，如果用户要选的正好是这一行，他全程没动过手指——旧逻辑
                    // 会判成"没滑"而留屏，表现就是"滑到某项松手却不打开"（Via 那一行
                    // 最容易复现：它恰好落在起手高度上）。现在看的是"整条是否真的展开了"：
                    // 190ms 的弹出动画还没走完就松手（[SideBarOverlayView.isSettled]
                    // 里同时看进度与时间窗），仍留屏；正常拉出后松手即开。
                    //
                    // 虚拟首行与"没压到"必须分开：前者是搜索入口，松手要进搜索；
                    // 后者只是没指着东西，列表留着让用户重指。混成一个"null"的话，
                    // 搜索入口永远打不开。
                    val hit = view.hitAt(event.rawX, event.rawY)
                    if (view.isSettled()) {
                        when (hit) {
                            SideBarHit.Search -> enterSearchMode()
                            is SideBarHit.App -> commitAt(hit.index)
                            SideBarHit.None -> keepOpen()
                        }
                    } else {
                        keepOpen()
                    }
                } else {
                    keepOpen()
                }
                return true
            }
            // 原生用**未掩码**的 `getAction()` 判分支：ACTION_POINTER_UP(6) 不等于
            // 0/1/2/3 中任何一个，于是直接落到 UP 与 CANCEL 共用的收尾段
            // （`h#onTouch` 末尾那段 `this.p.e()/h()` → `i(rawX - this.b)`）。
            // 也就是说，原生**抬起任意一根手指都会按同一条 33dp 线收尾**。
            // 这里照做，只少一步"启动应用"：抬起的不一定是主指，
            // 误启动是不可撤销的，误留屏只是多点一下。
            MotionEvent.ACTION_POINTER_UP -> {
                if (draggingSide == side) return true
                cancelLongPress()
                if (overlay == null) return true
                val open = wantsOpenAt(side, event.rawX)
                debug("HYPEROS_SIDEBAR_GESTURE_END_PTR_UP_open_$open")
                if (open) {
                    if (!panelOpen) setPanelOpen(side, true)
                    keepOpen()
                } else {
                    if (panelOpen) setPanelOpen(side, false)
                    dismissOverlay()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelLongPress()
                if (draggingSide == side) {
                    finishHandleDrag(handle)
                    return true
                }
                engine.cancel()
                // CANCEL 不等于"用户放弃"。
                //
                // 系统抢走触摸流也会发 CANCEL：边缘返回手势、多指误触、窗口层级变动。
                // HyperOS 的侧滑返回正是"快划"，所以快甩最容易被抢。
                //
                // 这里不看 CANCEL 的坐标（系统给的最后一个点常常已经飘了），判据只取两样：
                //
                // 1. 最后一个 MOVE 定下的目标态 [panelOpen]：面板已经展开就留着，
                //    已经收回就收尾。真想取消的人一定先把手指拉回 33dp 以内，
                //    那时 [panelOpen] 已经是 false，语义不会走错。
                // 2. 面板当前的展开程度：覆盖"第一帧 MOVE 刚过起手阈值、窗口刚挂上，
                //    还没到 33dp 就被抢走触摸流"这一窄口——那一刻 [panelOpen] 还没
                //    来得及翻成 true，但面板确实已经在往外出。
                val view = overlay
                val keep = view != null && (panelOpen || view.isMostlyOpen())
                if (keep) {
                    view?.clearSelection()
                    keepOpen()
                } else {
                    if (panelOpen) setPanelOpen(side, false)
                    dismissOverlay()
                }
                debug("HYPEROS_SIDEBAR_GESTURE_END_CANCEL_keep_$keep")
                return true
            }
        }
        return true
    }

    // ---- 原生开关判定 ----

    /**
     * 从按下点起算的内拖距离（像素，向内为正）。
     *
     * 原生侧边栏的判定用的就是这个量：`rawX - downX`（左侧）或 `downX - rawX`（右侧），
     * 见 `com.miui.dock.sidebar.h#onTouch` 里的 `v8_2 = rawX - this.b`。
     * 注意是**累计值**、不是增量——只有累计值才会在手指回拉时重新变小，
     * 从而把目标态翻回"关"。
     */
    private fun inwardOf(side: CornerSide, rawX: Float): Float =
        if (side == CornerSide.Left) rawX - downRawX else downRawX - rawX

    /** 这个位置该不该展开：直接问 [SideBarRevealMotion.panelOpenReached] 那条判定线。 */
    /**
     * 收起兜底的等待时长。
     *
     * 动画时长可调（120–300ms），系统还能再乘一个动画缩放；兜底必须比两者之积更长，
     * 否则"收回到一半突然消失"。取 3 倍再加 60ms，覆盖 2× 缩放的极端情况。
     */
    private fun dismissTimeoutMs(): Long = (animMs() * 3 + 60L).coerceAtLeast(MIN_DISMISS_TIMEOUT_MS)

    /** 面板弹出 / 收起的时长，取设置页那一格（默认 190ms，与原生同量级）。 */
    private fun animMs(): Long =
        ModulePreferences.coerceSidebarAnimMs(settings.sidebarAnimMs).toLong()

    private fun wantsOpenAt(side: CornerSide, rawX: Float): Boolean =
        SideBarRevealMotion.panelOpenReached(
            inwardPx = inwardOf(side, rawX),
            density = context.resources.displayMetrics.density,
            thresholdDp =
                ModulePreferences
                    .coerceSidebarInwardThresholdDp(settings.sidebarInwardThresholdDp)
                    .toFloat(),
        )

    /**
     * 按原生那条判定线切换面板目标态，并立刻播对应的 190ms 动画。
     *
     * 与原生 `a.k(view, toPanel, ...)` 一一对应：目标态没变就不动（防重复触发），
     * 变了就把整段往新目标滑——**反向也一样**，所以"拉出来再往回拉"是当场收回，
     * 而不是等抬手。这正是这次对齐的核心：我们的面板曾经是"手指位置的纯函数"，
     * 回拉会跟着缩，但一旦越过判定线就被锁死；原生没有锁，方向永远跟着累计位移走。
     */
    private fun setPanelOpen(side: CornerSide, open: Boolean) {
        if (panelOpen == open) return
        panelOpen = open
        debug(if (open) "HYPEROS_SIDEBAR_PANEL_OPEN" else "HYPEROS_SIDEBAR_PANEL_CLOSE")
        val view = overlay
        if (view == null) {
            handles[side]?.animateRevealDim(if (open) 1f else 0f, animMs())
            return
        }
        view.settleTo(open, animMs())
        // 把手让位：列表窗口的层比把手低，展开时把把手淡下去，
        // 免得一条竖线压在面板边缘上。两段用同一个时长，看起来是一起动。
        handles[side]?.animateRevealDim(if (open) 1f else 0f, animMs())
    }

    // ---- 把手拖动 ----
    private fun scheduleHandleDrag(view: SideBarHandleView) {
        cancelLongPress()
        val runnable =
            Runnable {
                if (disposed || draggingSide != null) return@Runnable
                // 已经拉出列表或正在选应用：长按让位给列表手势，避免把手被误拖走。
                if (engine.isClaimed || overlay != null) return@Runnable
                startHandleDrag(view)
            }
        longPress = runnable
        // 「长按响应」是可调项：调短一点更容易挪把手，调长一点则更不容易误触。
        handler.postDelayed(
            runnable,
            ModulePreferences
                .coerceSidebarHandleHoldMs(settings.sidebarHandleHoldMs)
                .toLong(),
        )
    }

    private fun cancelLongPress() {
        longPress?.let(handler::removeCallbacks)
        longPress = null
    }

    /**
     * 只留一侧时，长按后的拖动允许**横向**换边；两侧都留时横向没有意义
     * （那边本来就有一只把手），只做纵向调整，`x` 一动不动。
     */
    private fun canCrossSide(): Boolean = SideBarSideResolver.singleSide(activeSides) != null

    private fun startHandleDrag(view: SideBarHandleView) {
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        val side = view.side()
        cancelHandleFlight()
        engine.cancel()
        draggingSide = side
        dragStartRawY = downY
        dragStartRawX = downRawX
        dragStartTopPx = params.y.toFloat()
        dragTopPx = dragStartTopPx
        dragStartLeftPx = params.x.toFloat()
        dragLeftPx = dragStartLeftPx
        dragPreviewSide = side
        // 可换边时立刻进入"悬浮"画法：把手从边缘脱开，表示它现在可以被搬到别处。
        view.setFloating(canCrossSide())
        view.setDragging(true)
        runCatching {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
        debug("HYPEROS_SIDEBAR_HANDLE_DRAG_START_" + side.name + "_Y" + dragStartTopPx.toInt())
    }

    private fun moveHandle(rawX: Float, rawY: Float) {
        val side = draggingSide ?: return
        val view = handles[side] ?: return
        val metrics = context.resources.displayMetrics
        val handleHeight = view.height.takeIf { it > 0 } ?: handleHeightPx(metrics.density)
        val travel = SideBarHandleView.travelPx(context, handleHeight)
        dragTopPx = (dragStartTopPx + (rawY - dragStartRawY)).coerceIn(0f, travel)
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        val nextY = dragTopPx.toInt()
        var changed = nextY != params.y
        if (changed) params.y = nextY
        if (canCrossSide()) {
            // 横向完全跟手，只夹在屏幕内：拖过中线之后再松手就落在另一侧。
            val nextX =
                SideBarSideResolver.clampHandleLeft(
                    desiredPx = (dragStartLeftPx + (rawX - dragStartRawX)).roundToInt(),
                    screenWidthPx = metrics.widthPixels,
                    handleWidthPx = params.width,
                )
            if (nextX != params.x) {
                params.x = nextX
                changed = true
            }
            dragLeftPx = nextX.toFloat()
            val target =
                SideBarSideResolver.snapSide(nextX, params.width, metrics.widthPixels)
            if (target != dragPreviewSide) {
                // 越过中线的瞬间给一次轻触感：这是"松手会落在另一边"的唯一提示，
                // 不给的话用户只能靠松手后的结果去猜。
                dragPreviewSide = target
                runCatching { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                debug("HYPEROS_SIDEBAR_HANDLE_DRAG_CROSS_" + target.name)
            }
        }
        if (!changed) return
        runCatching { windowManager.updateViewLayout(view, params) }
            .onFailure { logger(Log.WARN, "HYPEROS_SIDEBAR_HANDLE_MOVE_FAILED", it) }
    }

    /**
     * 松手落位。
     *
     * 三件事：算出纵向比例、决定落在哪一侧、用一段动画把窗口送回边缘。
     *
     * **归属在动画开始前就改完**（`handles` 的 key、覆盖、[activeSides] 一起），
     * 动画只负责把窗口挪过去：这样飞行途中才有唯一一致的答案——`applySettings`
     * 按新的一侧算几何、`moveHandle` 能找到窗口、中途按下也能原地接着拖。
     * 反过来（飞完再改）会在 260ms 里留一个"窗口还在旧侧、地图已经换了"的空档，
     * 那段时间开一次设置页就会把飞行中的把手摘掉。
     */
    private fun finishHandleDrag(view: SideBarHandleView) {
        val fromSide = view.side()
        draggingSide = null
        dragPreviewSide = null
        view.setDragging(false)
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        val handleHeight = view.height.takeIf { it > 0 } ?: handleHeightPx(density)
        val fraction =
            gestureZoneClamp(
                SideBarHandleView.fractionFor(dragTopPx, metrics.heightPixels, handleHeight),
                density,
                metrics.heightPixels,
                handleHeight,
            )
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        val targetSide =
            if (canCrossSide()) {
                SideBarSideResolver.snapSide(params.x, params.width, metrics.widthPixels)
            } else {
                fromSide
            }
        val targetLeft = canonicalHandleLeft(targetSide, params.width, metrics)
        val targetTop = params.y
        val crossing = targetSide != fromSide
        // 落位开始就贴回边缘：先翻侧，之后的飞行看起来就是"它已经属于那边了，正在滑过去"。
        view.setSide(targetSide)
        view.setFloating(false)
        if (crossing) {
            adoptSide(view, fromSide, targetSide, fraction)
        } else {
            saveFraction(targetSide, fraction)
        }
        animateHandleEdge(
            view = view,
            targetX = targetLeft,
            targetY = targetTop,
            durationMs = if (crossing) CROSS_FLIGHT_MS else SETTLE_MS,
            overshoot = crossing,
        ) {
            debug(
                "HYPEROS_SIDEBAR_HANDLE_DRAG_END_" + targetSide.name +
                    "_P" + (fraction * 100f).toInt() + "_Y" + targetTop +
                    "_CROSS_" + crossing,
            )
        }
    }

    /**
     * 换边的归属变更：改窗口归属、记下纵向比例与本地覆盖、通知设置应用。
     *
     * 覆盖的意义：配置只有设置应用写得进去，拖动结果只能存在 system_server 自己这儿；
     * 广播则是反方向的一次"对账"，让设置页的「触发位置」跟上，避免两边长期不一致。
     * 广播送不到不影响行为——覆盖仍然生效（见 `SideBarSideResolver`）。
     */
    private fun adoptSide(
        view: SideBarHandleView,
        fromSide: CornerSide,
        targetSide: CornerSide,
        fraction: Float,
    ) {
        if (handles[fromSide] === view) handles.remove(fromSide)
        handles[targetSide] = view
        saveFraction(targetSide, fraction)
        val target = sidesOf(targetSide)
        sideOverride = target
        sideOverrideBase = settings.sidebarSides
        positionStore.saveOverride(target, settings.sidebarSides)
        activeSides = target
        broadcastSideAdopted(targetSide)
        debug("HYPEROS_SIDEBAR_HANDLE_ADOPTED_" + targetSide.name + "_BASE_" + settings.sidebarSides.name)
    }

    private fun sidesOf(side: CornerSide): SideBarSides =
        if (side == CornerSide.Left) SideBarSides.Left else SideBarSides.Right

    private fun broadcastSideAdopted(side: CornerSide) {
        val stored = sidesOf(side)
        val intent =
            Intent(ModulePreferences.ACTION_SIDEBAR_SIDE_DRAGGED).apply {
                setPackage(ModulePreferences.MODULE_PACKAGE)
                putExtra(ModulePreferences.EXTRA_SIDEBAR_SIDE, stored.storedValue)
                // 应用可能没在跑：带上这个标志，系统会为这次广播拉起它的接收器。
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            }
        // 与设置下发同一条约定：共享身份，接收方才能用 getSentFromUid() 认出发起者。
        val options = android.app.BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        runCatching { context.sendBroadcast(intent, null, options) }
            .onFailure { logger(Log.DEBUG, "HYPEROS_SIDEBAR_SIDE_BROADCAST_FAILED", it) }
    }

    /** 某侧把手贴边时的标准横向位置。 */
    private fun canonicalHandleLeft(
        side: CornerSide,
        handleWidthPx: Int,
        metrics: android.util.DisplayMetrics,
    ): Int {
        val offsetPx =
            (metrics.density * ModulePreferences.coerceSidebarEdgeOffsetDp(settings.sidebarEdgeOffsetDp))
                .toInt()
        return SideBarGeometry.handleLeftPx(
            screenWidthPx = metrics.widthPixels,
            handleWidthPx = handleWidthPx,
            edgeOffsetPx = offsetPx,
            atLeft = side == CornerSide.Left,
        )
    }

    /**
     * 逐帧把把手窗口移到目标位置。
     *
     * 为什么不用 `ViewPropertyAnimator`：要动的是**窗口**位置（`LayoutParams.x/y`），
     * 不是 View 的平移，只能自己算每一帧。260ms ≈ 15 帧，窗口只有 32dp，
     * 这点 relayout 完全吃得下。
     *
     * 跨边时 x 用 `OvershootInterpolator`：末端轻微越过再回弹，是 MIUI 浮窗那套
     * 位移手感；同侧收拢只用减速，不需要弹。
     */
    private fun animateHandleEdge(
        view: SideBarHandleView,
        targetX: Int,
        targetY: Int,
        durationMs: Long,
        overshoot: Boolean,
        onEnd: () -> Unit,
    ) {
        val params = view.layoutParams as? WindowManager.LayoutParams ?: run {
            onEnd()
            return
        }
        val startX = params.x
        val startY = params.y
        if (startX == targetX && startY == targetY) {
            onEnd()
            return
        }
        val scale = SystemMotion.durationScale()
        if (!SystemMotion.animationsRunning(scale)) {
            params.x = targetX
            params.y = targetY
            runCatching { windowManager.updateViewLayout(view, params) }
            onEnd()
            return
        }
        val xInterpolator: TimeInterpolator =
            if (overshoot) OvershootInterpolator(OVERSHOOT_TENSION) else DecelerateInterpolator(1.2f)
        val yInterpolator: TimeInterpolator = DecelerateInterpolator(1.4f)
        val maxLeft = (context.resources.displayMetrics.widthPixels - params.width).coerceAtLeast(0)
        var cancelled = false
        val animator =
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration =
                    SystemMotion
                        .scaledMillis(durationMs, scale)
                        .coerceAtLeast(1)
                        .toLong()
                addUpdateListener { animation ->
                    val t = animation.animatedValue as Float
                    // 过冲会让 x 短暂越过贴边位置：夹回屏幕内，否则右把手会飞出屏幕一帧。
                    params.x =
                        (startX + (targetX - startX) * xInterpolator.getInterpolation(t))
                            .roundToInt()
                            .coerceIn(0, maxLeft)
                    params.y =
                        (startY + (targetY - startY) * yInterpolator.getInterpolation(t)).roundToInt()
                    runCatching { windowManager.updateViewLayout(view, params) }
                }
                addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationCancel(animation: Animator) {
                            // 手指在飞行途中按下：停在当前这一帧，交给新一轮拖动。
                            cancelled = true
                        }

                        override fun onAnimationEnd(animation: Animator) {
                            if (handleFlight === animation) handleFlight = null
                            if (cancelled) return
                            params.x = targetX
                            params.y = targetY
                            runCatching { windowManager.updateViewLayout(view, params) }
                            onEnd()
                        }
                    },
                )
            }
        handleFlight = animator
        animator.start()
    }

    private fun cancelHandleFlight() {
        val animator = handleFlight ?: return
        handleFlight = null
        runCatching { animator.cancel() }
    }

    /**
     * 返回手势区的第二条保险，只在**降级**时启用。
     *
     * `GestureStubView#updateTouchRegion()` 声明的可触摸矩形是
     * `[0.4 × 屏高 − 25dp, 屏高 − 25dp]`（`mGestureTouchHeight = 屏高 × 0.6`）。
     * 把手落进这个区间，就等于和返回手势抢同一块地，只能靠层号压制。
     *
     * 3.5.12 无条件把位置夹在这条线之上。真机上确实解决了冲突，但副作用是**整块屏幕
     * 只有上 27% 能放把手**：往下拖一律弹回，用户看到的就是"怎么调都回到默认位置"。
     * 层 29 + `miuiFlags |= 32` 已经在真机上验证过能赢下边缘的 DOWN，位置就不必再替它兜底。
     *
     * 所以只在 `type` 被系统拒绝、退回普通悬浮窗（层 11）时启用夹取——那种情况下
     * 层号帮不上忙，位置是唯一的保险，宁可限制摆放范围也不能让返回手势抢走按下。
     */
    private fun gestureZoneClamp(
        fraction: Float,
        density: Float,
        screenHeightPx: Int,
        handleHeightPx: Int,
    ): Float {
        if (handleType == SIDEBAR_HANDLE_TYPE) return fraction.coerceIn(0f, 1f)
        return clampAboveGestureZone(fraction, density, screenHeightPx, handleHeightPx)
    }

    /**
     * 把整个窗口压到返回手势区之上（只在降级层时需要，见 [gestureZoneClamp]）。
     *
     * 上限随「把手长度」自动收缩：把手调长，能待的位置就更靠上。
     */
    private fun clampAboveGestureZone(
        fraction: Float,
        density: Float,
        screenHeightPx: Int,
        handleHeightPx: Int,
    ): Float =
        fraction.coerceIn(
            0f,
            SideBarGeometry.maxFractionAboveGestureZone(screenHeightPx, density, handleHeightPx),
        )

    /** 把手高度（像素）：取设置里的「把手长度」，每次现算，改完设置立刻生效。 */
    private fun handleHeightPx(density: Float): Int =
        (density *
            ModulePreferences.coerceSidebarHandleLengthDp(settings.sidebarHandleLengthDp))
            .toInt()
            .coerceAtLeast(1)

    /**
     * 把窗口**当前真实的纵向位置**读回来，作为后续一切重算的基准。
     *
     * 早先位置只有一个字段，窗口被谁挪过都不知道：只要这个字段与屏幕上的实际位置脱节
     * （进程内重建、旧版本存下的默认值、夹取把位置改小过），下一次设置变化就会把把手
     * 拽回它记着的那个值——用户看到的就是"改任何设置都回默认"。
     *
     * 现在窗口自己就是唯一事实来源：每次重算几何前先按 `params.y / params.height`
     * 反算一次比例，写回**这一侧**的槽位并落盘，之后的 `y` 从这个比例来。
     * 按侧分开是 3.5.27 的修复：共用一个槽位时，右侧的位置会顺着锁屏重建传染给左侧。
     */
    private fun captureHandleFraction(
        side: CornerSide,
        params: WindowManager.LayoutParams,
        metrics: android.util.DisplayMetrics,
    ) {
        val height = params.height.takeIf { it > 0 } ?: return
        val fraction =
            SideBarHandleView.fractionFor(
                params.y.toFloat(),
                metrics.heightPixels,
                height,
            )
        if (abs(fraction - fractionOf(side)) < FRACTION_EPSILON) return
        saveFraction(side, fraction)
        debug("HYPEROS_SIDEBAR_HANDLE_FRACTION_SYNC_" + side.name + "_P" + (fraction * 100f).toInt())
    }

    /** 某一侧记着的纵向比例。 */
    private fun fractionOf(side: CornerSide): Float =
        fractions[side] ?: ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION

    private fun saveFraction(side: CornerSide, fraction: Float) {
        fractions[side] = fraction
        positionStore.saveFraction(side, fraction)
    }

    /**
     * 按当前设置重算一个把手的窗口参数。
     *
     * 长度、贴边距离与纵向位置一起更新：只改 y 的话，用户把「把手长度」调长之后
     * 窗口仍是旧高度，底部会拖出屏幕；只改高度的话，贴边距离又不会跟着动。
     */
    private fun applyHandleGeometry(
        side: CornerSide,
        view: SideBarHandleView,
        capture: Boolean = true,
    ) {
        if (draggingSide == side) return
        // 飞行中窗口的位置由动画逐帧决定，这里再算一次只会把它拽回起点。
        if (handleFlight != null) return
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        // 先读回真实位置，再改宽高：顺序反了的话，反算会用上新高度，得到错误的比例。
        if (capture) captureHandleFraction(side, params, metrics)
        val height = handleHeightPx(density)
        params.width =
            (density * ModulePreferences.SIDEBAR_HANDLE_TOUCH_WIDTH_DP)
                .toInt()
                .coerceAtLeast(1)
        params.height = height
        // 横向一律用 LEFT + 绝对 x：END/RIGHT 引力下 x 是"从右边往左推"，负值会把把手
        // 推出屏幕，右侧把手曾经因此整条消失（详见 SideBarGeometry.handleLeftPx）。
        // 用 LEFT 而非 START：START 跟随布局方向，RTL 下等于 RIGHT，会再踩一次。
        //
        // 「贴边距离」直接参与：把手（连同触摸区）整体内缩，边缘那一条缝还给系统返回手势。
        // 3.5.12 曾把它钉成 0，理由是"缝里的按下会归 GestureStub"——层 29 生效后这个理由
        // 不成立了，钉死只会让设置看起来是坏的。
        val offsetPx =
            (density * ModulePreferences.coerceSidebarEdgeOffsetDp(settings.sidebarEdgeOffsetDp))
                .toInt()
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.x =
            SideBarGeometry.handleLeftPx(
                screenWidthPx = metrics.widthPixels,
                handleWidthPx = params.width,
                edgeOffsetPx = offsetPx,
                atLeft = side == CornerSide.Left,
            )
        params.y =
            SideBarHandleView.topPxFor(
                gestureZoneClamp(
                    fractionOf(side),
                    density,
                    metrics.heightPixels,
                    height,
                ),
                metrics.heightPixels,
                height,
            )
        handleScreenHeight = metrics.heightPixels
        runCatching { windowManager.updateViewLayout(view, params) }
            .onFailure { logger(Log.WARN, "HYPEROS_SIDEBAR_HANDLE_MOVE_FAILED", it) }
        debug(
            "HYPEROS_SIDEBAR_HANDLE_GEOMETRY_" + side.name +
                "_X" + params.x + "_Y" + params.y + "_W" + params.width + "_H" + params.height +
                "_OFFSET" + offsetPx + "_P" + (fractionOf(side) * 100f).toInt(),
        )
        verifyHandlePlacement(side, view)
    }

    /**
     * 落位后自检：把手必须还挂在窗口上、且实际屏幕坐标与屏幕有交集。
     *
     * 位置算式本身已经夹过界限，自检是为了把"算错了"和"系统没照做"分开：
     * - `HYPEROS_SIDEBAR_HANDLE_DETACHED_*`：窗口被 WMS 摘掉了（旋屏、切显示大小后偶发），
     *   这里直接补挂一次，否则用户看到的就是"把手凭空消失"；
     * - `HYPEROS_SIDEBAR_HANDLE_OFFSCREEN_*`：窗口在但被排到屏幕外，
     *   说明偏移方向或屏幕尺寸取值有问题。
     */
    private fun verifyHandlePlacement(side: CornerSide, view: SideBarHandleView) {
        view.post {
            if (disposed) return@post
            runCatching {
                if (view.parent == null) {
                    debug("HYPEROS_SIDEBAR_HANDLE_DETACHED_" + side.name)
                    reattachHandle(side, view)
                    return@runCatching
                }
                val width = context.resources.displayMetrics.widthPixels
                val location = IntArray(2)
                view.getLocationOnScreen(location)
                val left = location[0]
                val right = left + view.width
                if (right <= 0 || left >= width) {
                    debug(
                        "HYPEROS_SIDEBAR_HANDLE_OFFSCREEN_" + side.name +
                            "_X" + left + "_W" + view.width + "_SCREEN" + width,
                    )
                }
            }
        }
    }

    /** 把手被系统摘掉后补挂：先清掉旧条目，再按当前设置重建一个。 */
    private fun reattachHandle(side: CornerSide, view: SideBarHandleView) {
        if (disposed) return
        if (handles[side] !== view) return
        // 补挂最多两次：真挂不上的话反复 add 只会刷日志，救不回来。
        val attempts = (reattachAttempts[side] ?: 0) + 1
        reattachAttempts[side] = attempts
        handles.remove(side)
        if (draggingSide == side) draggingSide = null
        runCatching { windowManager.removeViewImmediate(view) }
        val wanted =
            when (side) {
                CornerSide.Left -> activeSides.left
                CornerSide.Right -> activeSides.right
            }
        if (wanted && attempts <= MAX_REATTACH_ATTEMPTS) syncHandle(side, true)
    }

    /**
     * 尺寸变化后把所有把手重新落位。
     *
     * 位置记的是"屏幕高度的比例"，而窗口只认像素偏移：竖屏 2400px 上拖到 90% 的把手，
     * 换到 1080px 的横屏会算出屏幕外的 y，用户再也按不到。另外把手长度与贴边距离
     * 也是可调项，调完必须连带改窗口宽高与 x，所以这里一律走 [applyHandleGeometry]。
     *
     * 方向切换是这条路径里的特例：此时要读回"该方向自己的比例"而不是沿用旧方向的，
     * 也不能 capture（窗口当前 y 是旧方向的过渡值，反算回写会污染新方向的槽位）。
     */
    private fun reapplyHandleGeometry() {
        if (disposed) return
        val orientationChanged = refreshFractionsForOrientation()
        for ((side, view) in handles) {
            applyHandleGeometry(side, view, capture = !orientationChanged)
        }
    }

    /**
     * 方向切换时把把手位置切到该方向自己的槽位，返回"是否发生了方向切换"。
     *
     * 竖屏/横屏各存一份纵向比例（见 [SideBarHandlePositionStore]），旋转后读对应那份，
     * 两边的位置互不覆盖。调用方据此决定是否跳过 capture 回写。
     */
    private fun refreshFractionsForOrientation(): Boolean {
        val landscape = isLandscape()
        if (landscape == lastOrientationLandscape) return false
        lastOrientationLandscape = landscape
        fractions[CornerSide.Left] = positionStore.loadFraction(CornerSide.Left)
        fractions[CornerSide.Right] = positionStore.loadFraction(CornerSide.Right)
        debug("HYPEROS_SIDEBAR_ORIENTATION_" + if (landscape) "LANDSCAPE" else "PORTRAIT")
        return true
    }

    /** 与位置存储的方向判断保持一致：用 displayMetrics 宽高比判断横屏。 */
    private fun isLandscape(): Boolean {
        val metrics = context.resources.displayMetrics
        return metrics.widthPixels > metrics.heightPixels
    }

    /** 按下时的兜底：某些机型不派发配置变化，只有屏幕高度变了才重算一次。 */
    private fun ensureHandleOnScreen() {
        if (disposed) return
        if (handleScreenHeight == context.resources.displayMetrics.heightPixels) return
        reapplyHandleGeometry()
        debug("HYPEROS_SIDEBAR_HANDLE_REPOSITIONED")
    }

    // ---- 列表 ----

    private fun showOverlay(side: CornerSide, anchorY: Float) {
        // 两种呼出互斥：先让宿主管线把扇形收掉，再拉列表。
        onBeforeOpen()
        val entries = entriesOf(catalog())
        if (entries.isEmpty()) {
            debug("HYPEROS_SIDEBAR_OPEN_EMPTY")
            return
        }
        val view = ensureOverlayView() ?: return
        // 已经完整摊在屏幕上、正等用户点：不重排列表，免得正在挑的那一行跳到别处。
        if (overlay === view && view.isInteractive() && view.isFullyOpen()) return
        // **面板可能正收到一半**（用户没等它缩完就又把手指往里推）。
        // 这时必须从它现在露出的位置接着展开，不能从 0 重新开始——
        // 从 0 开始会让已经在外面的那一条先跳回屏幕外，观感就是"闪一下"。
        // 原生侧边条的面板窗口常驻、只改 translation，天然就是连续的；
        // 我们靠"复用窗口 + 保留进度"达到同样的效果。
        val fromReveal = if (overlay === view) view.revealProgress() else 0f
        overlaySession++
        val metrics = context.resources.displayMetrics
        view.begin(
            side = side,
            entries = entries,
            anchorY = anchorY,
            iconSizeDp = ModulePreferences.coerceSidebarIconSizeDp(settings.sidebarIconSizeDp),
            displayWidth = metrics.widthPixels.toFloat(),
            displayHeight = metrics.heightPixels.toFloat(),
            style = style,
            // 点选模式：呼出瞬间不预选任何一项，否则"还没点就亮着一行"很像已选中。
            preselect = !settings.sidebarTapToLaunch,
            insets = insets,
            initialReveal = fromReveal,
            showSearchRow = settings.sidebarSearchEntry,
        )
        view.setInteractive(false)
        setOverlayTouchable(view, false)
        overlay = view
        // 把手让位到与面板相同的程度：从半收状态接着拉时，把手不该先亮回来再淡下去。
        handles[side]?.setRevealDim(fromReveal)
        debug("HYPEROS_SIDEBAR_SHOWN_REUSED")
    }

    /**
     * 取出（必要时挂载）列表窗口。只在 [showOverlay] 里调用——窗口不再常驻。
     *
     * View 实例复用，窗口本身每次呼出重新 `addView`：`windowAnimations = 0`
     * 保证不会播进入过渡，第一帧的 alpha 就是 1。
     */
    private fun ensureOverlayView(): SideBarOverlayView? {
        val existing = overlayView
        if (existing != null && overlayAttached && existing.parent != null) return existing
        if (overlayAttached) {
            // 窗口被 WMS 摘掉了（旋屏、切显示大小偶发）：先清干净再重建。
            debug("HYPEROS_SIDEBAR_OVERLAY_DETACHED")
            destroyOverlay()
        }
        val view =
            overlayView
                ?: SideBarOverlayView(context, debug).also { fresh ->
                    fresh.onDismissed = {
                        handler.post {
                            if (dismissSession == overlaySession) hideOverlayContent(fresh)
                        }
                    }
                    fresh.onTap = { index -> commitAt(index) }
                    fresh.onOutsideTap = { dismissOverlay() }
                    // 点/松手落在虚拟首行：进搜索。
                    fresh.onSearchRequested = { enterSearchMode() }
                    // 搜索态按返回：只退回完整列表，面板留着。
                    fresh.onSearchExitRequested = { exitSearchMode() }
                    overlayView = fresh
                }
        return try {
            windowManager.addView(view, overlayParams(overlayType, touchable = false))
            overlayAttached = true
            overlayTouchable = false
            view
        } catch (exception: RuntimeException) {
            val fallback = overlayParams(SIDEBAR_FALLBACK_OVERLAY_TYPE, touchable = false)
            try {
                windowManager.addView(view, fallback)
                overlayAttached = true
                overlayType = SIDEBAR_FALLBACK_OVERLAY_TYPE
                overlayTouchable = false
                logger(Log.WARN, "HYPEROS_SIDEBAR_TYPE_FALLBACK", exception)
                view
            } catch (inner: RuntimeException) {
                view.disposeOverlay()
                overlayView = null
                logger(Log.WARN, "HYPEROS_SIDEBAR_ADD_FAILED", inner)
                null
            }
        }
    }

    /**
     * 松手但没上下滑（或触点不在任何一项上）：把列表留在屏幕上等点击。
     *
     * 这里刻意**不做超时自动收起**。列表会列出整机应用，用户可能边看边想、或者滚到一半停手，
     * 定时器一动就把刚翻到的位置清掉，用起来很别扭。收起只由两个明确的动作触发：
     * 点某一项（启动并收起）、点列表外（收起）；环境暂停（横屏/游戏/锁屏/关侧边条）
     * 由宿主管线调 [dismiss]，也不依赖这里的计时。
     */
    private fun keepOpen(touchableNow: Boolean = false) {
        val view = overlay ?: return
        // 越过 33dp 那一刻已经开始滑了；这里只保证"一定滑到位"：动画中途松手时
        // 不重开一段，已经把目标定成 1 的就会自然走完。
        view.settleOpen(animMs())
        panelOpen = true
        handles[view.side()]?.animateRevealDim(1f)
        view.setInteractive(true)
        if (touchableNow) {
            makeTouchable(view)
        } else {
            // **手势刚结束，先不要把窗口改成可触摸。**
            //
            // 去掉 `FLAG_NOT_TOUCHABLE` 会让 InputDispatcher 重算触摸目标：如果此刻
            // 屏幕上还有第二根手指（快速甩出时拇指根部、另一只手几乎必然会带一下），
            // 那条仍在进行中的触摸流会被转交给这个刚变可触摸的全屏窗口，落点在面板
            // 之外 —— 它自己的 `onOutsideTap` 于是判定"点了空白"，面板当场收起。
            // 用户看到的就是"甩出来了，又缩回去"，且只在偶尔有第二根手指时才出现。
            //
            // 原生侧边条的面板窗口从头到尾都是可触摸的，根本没有这个切换点，所以不会
            // 出现这种闪回。这里用"等这一轮触摸真正结束"来等价实现：隔两帧再变可触摸，
            // 人手要完成"抬起再按下"至少 60ms，赶不上这 32ms。
            val session = overlaySession
            handler.postDelayed(
                {
                    if (disposed || overlay !== view || overlaySession != session) return@postDelayed
                    makeTouchable(view)
                },
                TOUCHABLE_SETTLE_MS,
            )
        }
        debug("HYPEROS_SIDEBAR_KEEP_OPEN")
    }

    /** 把列表窗口改成可触摸；改不动就只能收起（那种 ROM 上留着也点不了）。 */
    private fun makeTouchable(view: SideBarOverlayView) {
        if (disposed || overlay !== view) return
        if (!setOverlayTouchable(view, true)) {
            debug("HYPEROS_SIDEBAR_KEEP_OPEN_NOT_TOUCHABLE")
            dismissOverlay()
        }
    }

    // ---- 搜索 ----

    /**
     * 进入搜索态。
     *
     * 三步按顺序来，每一步都可能失败，失败就退化成"能用但没那么好"：
     * 1. 先把面板留在屏幕上（补完展开 + 可触摸），否则接下来聚焦的是个不可点的窗口；
     * 2. 去掉 `FLAG_NOT_FOCUSABLE`——**只有获焦的窗口才会被输入法认领**；
     * 3. 主动叫一次键盘，并挂 1.5 秒的降级计时（见 [scheduleImeFallback]）。
     */
    private fun enterSearchMode() {
        val view = overlay ?: return
        if (!view.isSearching()) {
            // 搜索要立刻拿到可触摸 + 可获焦的窗口，键盘才认领得到，所以这里不等那两帧。
            keepOpen(touchableNow = true)
            // keepOpen 在极端情况下会自己收起（改不了窗口参数时），那就别再往下走了。
            if (overlay !== view) return
            view.enterSearch()
        }
        view.setInteractive(true)
        if (!setOverlayTouchable(view, true)) {
            debug("HYPEROS_SIDEBAR_SEARCH_NOT_TOUCHABLE")
            view.exitSearch()
            dismissOverlay()
            return
        }
        if (!setOverlayFocusable(view, true)) {
            // 焦点都拿不到，键盘必然弹不出来：直接走轨道，不用户等那 1.5 秒。
            debug("HYPEROS_SIDEBAR_SEARCH_FOCUS_FAILED")
            view.setKeyboardUnavailable(true)
            return
        }
        view.requestFocus()
        showIme(view)
        // 窗口刚变成可获焦，WMS 授予焦点是异步的：`showSoftInput` 在"还没有窗口焦点"时
        // 会直接返回 false 且不留痕迹。150ms 后补一次，绝大多数 ROM 在这一次就能弹出来；
        // 仍然不行就等 [scheduleImeFallback] 的降级。
        handler.postDelayed(
            {
                if (disposed || overlay !== view || !view.isSearching()) return@postDelayed
                if (view.isImeVisible()) return@postDelayed
                view.requestFocus()
                showIme(view)
            },
            IME_RETRY_MS,
        )
        scheduleImeFallback(view)
        debug("HYPEROS_SIDEBAR_SEARCH_ENTER")
    }

    /** 退出搜索：收键盘、交还焦点、面板退回列表宽。收起面板时不必调它，[reset] 会清干净。 */
    private fun exitSearchMode() {
        val view = overlay ?: return
        if (!view.isSearching()) return
        hideIme(view)
        view.exitSearch()
        setOverlayFocusable(view, false)
        debug("HYPEROS_SIDEBAR_SEARCH_EXIT")
    }

    /**
     * 1.5 秒内没等到键盘就降级成 A–Z 轨道。
     *
     * 为什么用"等"而不是"查"：`showSoftInput` 没有回调告诉调用方键盘到底弹没弹出来，
     * 只能过一会儿去看 `WindowInsets.Type.ime()` 的高度。等待期间用户已经可以点结果，
     * 不是干等。
     */
    private fun scheduleImeFallback(view: SideBarOverlayView) {
        handler.postDelayed(
            {
                if (disposed || overlay !== view || !view.isSearching()) return@postDelayed
                if (view.isImeVisible()) return@postDelayed
                view.setKeyboardUnavailable(true)
                debug("HYPEROS_SIDEBAR_SEARCH_IME_FALLBACK")
            },
            IME_GRACE_MS,
        )
    }

    private fun showIme(view: SideBarOverlayView) {
        runCatching {
            val imm =
                context.getSystemService(InputMethodManager::class.java) ?: return@runCatching
            imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }.onFailure { logger(Log.WARN, "HYPEROS_SIDEBAR_SEARCH_IME_FAILED", it) }
    }

    private fun hideIme(view: SideBarOverlayView) {
        runCatching {
            val imm =
                context.getSystemService(InputMethodManager::class.java) ?: return@runCatching
            imm.hideSoftInputFromWindow(view.windowToken, 0)
        }.onFailure { logger(Log.DEBUG, "HYPEROS_SIDEBAR_SEARCH_IME_HIDE_FAILED", it) }
    }

    /**
     * 切换列表窗口的可获焦状态。
     *
     * 只有搜索态需要获焦。列表态必须保持 `FLAG_NOT_FOCUSABLE`：全屏可获焦悬浮窗会
     * 把下层应用踢出焦点，某些 ROM 上还会连带弹出输入法——用户只是拉一下侧边条，
     * 屏幕底下却冒出键盘。
     */
    private fun setOverlayFocusable(view: SideBarOverlayView, focusable: Boolean): Boolean {
        if (!overlayAttached) {
            overlayFocusable = false
            return false
        }
        if (overlayFocusable == focusable) return true
        return try {
            val params = view.layoutParams as? WindowManager.LayoutParams ?: return false
            params.flags =
                if (focusable) {
                    params.flags and
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() and
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                } else {
                    params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                }
            params.softInputMode =
                if (focusable) {
                    // 键盘位置由 View 自己按 IME insets 让位（applyImeBottom），
                    // 不让窗口被系统重新布局：这个窗口是全屏的，resize 会把面板挪到奇怪的位置。
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                } else {
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                }
            windowManager.updateViewLayout(view, params)
            overlayFocusable = focusable
            true
        } catch (exception: RuntimeException) {
            logger(Log.WARN, "HYPEROS_SIDEBAR_FOCUS_FAILED", exception)
            false
        }
    }

    private fun commitAt(selectedIndex: Int?) {
        val view = overlay ?: return
        val atLeft = view.side() == CornerSide.Left
        val entry = selectedIndex?.let(view::entryAt)
        // 统一走 [dismissOverlay]，不要只让 View 播收起动画。
        //
        // 早先这里只让 View 自己播一段收起动画，收起、关可触摸、摘窗口全押在
        // `ValueAnimator.onEnd` 一个回调上。启动应用时窗口会被系统暂停渲染，
        // 动画帧回调可能一帧都不再走，回调就永远不触发——全屏窗口以"可触摸"
        // 状态留在屏幕上，用户点哪儿都被它吃掉，而且没有任何日志。
        // [dismissOverlay] 除了同样的动画，还注册了超时兜底，回调丢了也一定会摘。
        dismissOverlay()
        if (entry == null) {
            debug("HYPEROS_SIDEBAR_COMMIT_EMPTY")
            return
        }
        runCatching { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
        val label = (entry.target as? PinnedTarget.App)?.packageName ?: "OTHER"
        debug("HYPEROS_SIDEBAR_COMMIT_" + label + "_LEFT_" + atLeft)
        onCommitted(entry, atLeft)
    }

    private fun setOverlayTouchable(view: SideBarOverlayView, touchable: Boolean): Boolean {
        // 窗口没挂载时改不了参数——`updateViewLayout` 对未 attach 的 View 会抛
        // IllegalArgumentException（有的 ROM 是 IllegalStateException），
        // 这里直接判掉，也顺手让状态缓存与实际一致。
        if (!overlayAttached) {
            overlayTouchable = false
            return false
        }
        if (overlayTouchable == touchable) return true
        return try {
            val params = view.layoutParams as? WindowManager.LayoutParams ?: return false
            params.flags =
                if (touchable) {
                    params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                } else {
                    params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                }
            windowManager.updateViewLayout(view, params)
            overlayTouchable = touchable
            true
        } catch (exception: RuntimeException) {
            logger(Log.WARN, "HYPEROS_SIDEBAR_TOUCHABLE_FAILED", exception)
            false
        }
    }

    private fun overlayParams(type: Int, touchable: Boolean) =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            // 窗口层不允许再叠一层透明度：整条的不透明度只由设置决定（画在 View 里），
            // 这里留一个固定的 1.0，避免不同 ROM 给悬浮窗塞默认的淡入 alpha。
            alpha = 1f
            // 关掉窗口自身的过渡动画。
            //
            // 系统给每个新窗口都排一段 enter transition（surface alpha 从 0 淡到 1）。
            // 在"不可触摸 + 无焦点"的悬浮窗上这段过渡常常推不到终点：窗口不重绘就
            // 不 commit，alpha 一直停在起始值；等松手改参数触发 relayout 才继续，
            // 于是整条"咔嚓"一下变实。我们自己在 View 里画滑入，不需要系统再淡一遍，
            // 置 0 = 完全不用窗口动画，surface alpha 从第一帧起就是 1。
            windowAnimations = 0
            title = "HyperSideSideBar"
            // 可信覆盖层：不加这一位，全屏窗口会让下层应用收到 FLAG_WINDOW_IS_OBSCURED，
            // 开了 tapjacking 防护的应用会整条丢弃触摸流（GitHub 就是这么"点不动"的）。
            HyperOsPrivateFlags.markTrustedOverlay(this)
        }

    /**
     * 收起列表。
     *
     * 与呼出共用同一条位移通道：整条沿原路滑回屏幕外，时长与原生那条收回动画一致
     * （[SideBarRevealMotion.NATIVE_ANIM_MS]）。不再有"淡出"这一步——淡出会让人看到
     * "面板颜色先变浅、位置却没动"，和滑回去叠在一起反而更乱。
     */
    private fun dismissOverlay() {
        // 目标态先落下：后续任何一条路径（含 CANCEL 兜底）读到的都必须是"关"。
        panelOpen = false
        val view = overlay ?: return
        dismissSession = overlaySession
        // 搜索态收起：先收键盘、交还焦点，再滑回去。顺序反了的话键盘会悬在
        // 已经滑走的面板上面，要等系统自己发现窗口没了才消失。
        if (overlayFocusable) {
            hideIme(view)
            setOverlayFocusable(view, false)
        }
        view.setInteractive(false)
        runCatching { setOverlayTouchable(view, false) }
        view.settleClosed(animMs())
        handles[view.side()]?.animateRevealDim(0f, animMs())
        // 动画结束后自己收尾；若这一帧就被收掉，交给下面的兜底。
        // 兜底还要管"动画回调彻底没来"的情况（启动应用时窗口被暂停渲染），
        // 所以它同时负责把窗口摘掉——只 reset 内容是不够的，可触摸窗口会留在屏幕上。
        val session = dismissSession
        handler.postDelayed(
            {
                if (dismissSession != session) return@postDelayed
                if (overlay === view) {
                    hideOverlayContent(view)
                } else {
                    detachOverlayWindow()
                }
            },
            dismissTimeoutMs(),
        )
    }

    /**
     * 收起内容并**把窗口从 WindowManager 摘掉**（View 实例留着下次复用）。
     *
     * 为什么必须真的摘掉，而不是只置 `FLAG_NOT_TOUCHABLE`：全屏悬浮窗即使不吃触摸，
     * 在 InputDispatcher 眼里仍然盖在下层之上，下层收到的事件会带
     * `FLAG_WINDOW_IS_OBSCURED`。开启 tapjacking 防护的应用见到这个标记就丢弃
     * 整条事件流——界面正常显示，点哪儿都没反应。空闲时屏幕上不该有模块的窗口。
     */
    private fun hideOverlayContent(view: SideBarOverlayView) {
        if (overlay === view) overlay = null
        // 可能是"上一次搜索还开着，用户又按了把手"这条路径进来的：
        // 收键盘、交还焦点，否则窗口被摘掉之后键盘还悬在屏幕上。
        if (overlayFocusable) {
            hideIme(view)
            setOverlayFocusable(view, false)
        }
        view.reset()
        overlayTouchable = false
        detachOverlayWindow()
        // 列表走了，把手回到正常亮度：下一次拉出仍然看得见它。
        panelOpen = false
        for (handle in handles.values) handle.setRevealDim(0f)
    }

    /** 摘掉列表窗口，保留 View 实例。重复调用安全。 */
    private fun detachOverlayWindow() {
        val view = overlayView ?: return
        if (!overlayAttached) return
        overlayAttached = false
        overlayTouchable = false
        // 下一次 addView 用的是新参数（NOT_FOCUSABLE），这里同步记回来，
        // 否则下一次搜索会以为窗口已经可获焦而不去改 flag。
        overlayFocusable = false
        runCatching { windowManager.removeViewImmediate(view) }
            .onFailure { logger(Log.WARN, "HYPEROS_SIDEBAR_REMOVE_FAILED", it) }
    }

    /** 真正丢弃窗口与 View：关侧边条、环境屏蔽、模块销毁时才走。 */
    private fun destroyOverlay() {
        val view = overlayView ?: return
        overlayView = null
        overlayAttached = false
        if (overlay === view) overlay = null
        overlayTouchable = false
        view.disposeOverlay()
        runCatching { windowManager.removeViewImmediate(view) }
            .onFailure { logger(Log.WARN, "HYPEROS_SIDEBAR_REMOVE_FAILED", it) }
    }

    private companion object {
        /**
         * 兜底时长的下界。
         *
         * 动画时长本身由设置页决定（120–300ms），系统还能再乘一个动画缩放（最大 2×），
         * 所以真正的兜底按 [dismissTimeoutMs] 现算；这个常量只保证下限不低于
         * 默认 190ms × 2 再加两帧余量。
         */
        const val MIN_DISMISS_TIMEOUT_MS = 520L

        /**
         * 接管阈值（dp）：横向位移超过它就把这条触摸流算作"拉列表"。
         *
         * 只影响"多早开始接管"，不参与开关判定——判定由设置里的「拉出判定线」负责。
         * 取 10dp 是为了在判定线（默认 33dp）之前挂好窗口，同时又不至于把
         * 贴着边缘的纵向滚动误判成拉列表。
         */
        const val CLAIM_THRESHOLD_DP = 10f

        /**
         * 叫键盘之后等多久算"没弹出来"。
         *
         * `showSoftInput` 没有回调，只能等一段时间去量 IME insets。1.5 秒是权衡：
         * 太短会在慢机型上误判成"不支持键盘"，太长则用户对着一个敲不出字的输入框干等。
         */
        const val IME_GRACE_MS = 1500L

        /** 等窗口拿到焦点之后再补叫一次键盘的间隔（见 [enterSearchMode]）。 */
        const val IME_RETRY_MS = 150L

        /**
         * 松手后隔多久才把列表窗口改成可触摸（见 [keepOpen]）。
         *
         * 两帧：足够让当前这一轮触摸流在 InputDispatcher 里彻底结束，又短到用户
         * 抬手再点下来（最快约 60ms）之前一定已经生效。
         */
        const val TOUCHABLE_SETTLE_MS = 32L

        /** 把手被系统摘掉后最多补挂几次；再挂不上说明是系统侧拒绝，重试无意义。 */
        const val MAX_REATTACH_ATTEMPTS = 2

        /** 位置回读的容差：1px 级别的抖动不算"位置变了"，避免每次都写盘。 */
        const val FRACTION_EPSILON = 0.0005f

        /**
         * 松手后"同侧回贴边缘"的时长。
         *
         * 只有横向被拖出来一点（或者贴边距离刚调过）才需要走这一步，短促、不带过冲，
         * 观感上就是把手自己滑回边上，而不是被弹回去。
         */
        const val SETTLE_MS = 160L

        /**
         * 跨侧飞行的时长。
         *
         * 比面板的 190ms 略长：跨越整块屏幕的位移，太快会看不出发生了什么；
         * 260ms 正好落在"眼睛跟得上、又不拖沓"的区间，与 MIUI 浮窗位移同量级。
         */
        const val CROSS_FLIGHT_MS = 260L

        /** 跨侧飞行的过冲张力：0.55 是"看得见一点点回弹、但不夸张"的一档。 */
        const val OVERSHOOT_TENSION = 0.55f

        /**
         * 返回手势条触摸区在屏高的 40% 处开始（`GestureStubView` 的
         * `mGestureTouchHeight = 屏高 × 0.6`，再减掉底部 25dp 的导航条）。
         *
         * 算式在 [SideBarGeometry.gestureZoneTopPx] 里，只有降级层才用它限制位置。
         */
        const val SIDEBAR_OVERLAY_TYPE = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        const val SIDEBAR_FALLBACK_OVERLAY_TYPE = WindowManager.LayoutParams.TYPE_INPUT_METHOD_DIALOG

        /**
         * 把手单独用一个高层的窗口类型，这是本模块能压住系统返回手势的**唯一**原因。
         *
         * 层号来自 MIUI 自己的 `WindowManagerPolicy#getWindowLayerFromTypeLw`
         * （已从 HyperOS 3.0.307 的 `services.jar` 里取出并逐条核对）：
         *
         * | type | 含义 | layer |
         * |---|---|---|
         * | 2026 | `TYPE_NAVIGATION_BAR_PANEL`（**原生侧边栏把手就用它**） | **29** |
         * | 2027 | `TYPE_MAGNIFICATION_OVERLAY`（launcher 的返回手势条 GestureStub） | 28 |
         * | 2024 | `TYPE_NAVIGATION_BAR`（底部导航条） | 25 |
         * | 2038 | `TYPE_APPLICATION_OVERLAY`（普通悬浮窗，面板用的就是它） | 11 |
         *
         * 边缘返回手势既不在 SystemUI、也不走 gesture monitor，而是桌面进程里一个贴边
         * 的 `GestureStubView` 窗口：它用 `InternalInsetsInfo.touchableRegion` 只把
         * 自己那一小条声明成可触摸，其余穿透。WMS 派发触摸是**自顶向下取第一个命中**，
         * 所以只要把手层号比 28 大，DOWN 就落不到 GestureStub 上，返回手势的状态机
         * 根本不会启动——既不用申请手势排除区，也不用抢流。
         *
         * 3.5.8（View 层 `systemGestureExclusionRects`）和 3.5.9（system_server 侧
         * hook 排除区）全部无效，根因就在这里：层 11 的窗口连参与派发的资格都没有。
         *
         * 面板**不**跟着提层：面板是全屏尺寸，层 29 会盖住状态栏和通知栏。展开后的
         * 点击发生在列表内部、离边缘已超过手势条宽度，没必要付这个视觉代价。
         */
        // WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL 在 SDK 里是 @hide，
        // 编译期拿不到符号，这里直接写它的值。
        const val SIDEBAR_HANDLE_TYPE = 2026
        const val SIDEBAR_HANDLE_FALLBACK_TYPE = WindowManager.LayoutParams.TYPE_INPUT_METHOD_DIALOG
    }
}
