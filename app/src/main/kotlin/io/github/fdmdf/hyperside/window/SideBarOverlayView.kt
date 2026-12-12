package io.github.fdmdf.hyperside.window

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.text.InputType
import android.text.TextPaint
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.OverScroller
import io.github.fdmdf.hyperside.gesture.CornerSide
import io.github.fdmdf.hyperside.gesture.SideBarGeometry
import io.github.fdmdf.hyperside.gesture.SideBarInsets
import io.github.fdmdf.hyperside.gesture.SideBarStyle
import io.github.fdmdf.hyperside.platform.RadialEntry
import io.github.fdmdf.hyperside.search.AppSearch
import io.github.fdmdf.hyperside.search.AppSearchIndex
import io.github.fdmdf.hyperside.search.SearchHit
import io.github.fdmdf.hyperside.search.SearchKeys
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 一次点击/松手命中的是什么。
 *
 * 用密封接口而不是"返回 Int、-1 表示首行"：虚拟首行是**搜索入口**，不是应用，
 * 两件事必须在类型上分开，否则调用方很容易把 -1 当成"没命中"而吞掉搜索。
 */
internal sealed interface SideBarHit {
    /** 虚拟首行：列表态是搜索入口，搜索态是输入框本身。 */
    data object Search : SideBarHit

    /** 应用项；[index] 是**当前显示列表**里的下标（搜索态是结果下标）。 */
    data class App(val index: Int) : SideBarHit

    data object None : SideBarHit
}

/**
 * 侧边条的竖排列表。
 *
 * 纯 View + Canvas 绘制，不用 Compose：这个窗口在 system_server 里只在拉出到松手的
 * 两三百毫秒内存在，Compose 的初始化成本比动画本身还长，而且它还要额外接管
 * Lifecycle / SavedState，换来的只是一个圆角矩形加几行图标文字。
 *
 * 几何全部来自 [SideBarGeometry]，与手势状态机共用同一套行列换算。
 *
 * **位置是两态 + 一段动画**，与原生侧边栏一致（见 [SideBarRevealMotion]）：
 * 内拖没到 33dp 时整条藏在屏幕外（[reveal] = 0），越过那一刻滑到 1，落回 33dp 以内
 * 又滑回 0，两种切换都是固定的 190ms。手指回拉时不需要抬手，动画当场反向。
 *
 * 透明度与位置彻底解耦：任何时刻整条的浓淡都等于设置页那两个滑条，
 * 呼出、拖动、留屏、点选全程不变——只有位置在动。
 *
 * 滚动只在**松手之后**发生：
 * - 手势还在手上（未松手）→ 列表一格都不滚。手指位移只决定高亮落在哪一行，
 *   1:1 跟手、严格单调；内容坐标固定，不存在"手指与内容互相追"的抖动来源。
 * - 已松手（列表留成菜单）→ 直接在列表上拖动即可滚动，松手带惯性。
 *
 * 代价是手势期间只能选到当前可见的一屏；要选更远的项，把手指拖到面板外松手，
 * 列表会留成可滚动的菜单，滚完再点。
 *
 * ## 虚拟首行
 *
 * 列表第 0 行不是应用，而是**搜索行**：放大镜 + 「搜索应用」，始终显示。
 * 它固定在面板顶部、不参与滚动（滚动的是下面应用行），因为输入框滚出视野后
 * 用户就不知道自己还在搜索态了。
 *
 * 进入搜索用的是既有动作——手指滑到这一行松手，和"滑到某个应用上松手就打开"
 * 是同一件事，不新增手势。进入后：
 * - 面板横向展开到 `min(面板宽 × 1.5, 屏宽 × 62%)`（[SideBarGeometry.searchPanelWidthPx]），
 *   160ms 减速曲线，与呼出/收回共用同一种手感；
 * - 键盘弹出后每敲一个字实时过滤（见 [SideBarSearchSession]），命中片段高亮；
 * - 回车打开第一项，点任意一行打开该项，点列表外/返回键退出，查询不保留。
 *
 * 键盘弹不出来时（个别 ROM 不放行 system_server 里的可获焦悬浮窗），1.5 秒后
 * 自动降级成右侧 A–Z 轨道：按住滑动选首字母分组，功能不缺失，也不会"点了没反应"。
 */
@SuppressLint("ViewConstructor")
internal class SideBarOverlayView(
    context: Context,
    private val debug: (String) -> Unit = {},
) : View(context) {
    private val density = resources.displayMetrics.density
    /**
     * 当前是否深色模式。
     *
     * 不再是构造时定死的 `val`：这个窗口建好之后常驻复用（见控制器里的 `overlayView`），
     * 用户中途切深浅色时，旧写法永远停在首次创建那一刻的配色，浅色主题下会画出一块
     * 深色面板——"不跟随系统颜色"就是这么来的。
     */
    private var night = isNightMode()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    /** 面板底色按**完全不透明**定义，最终 alpha 由设置里的「背景不透明度」乘出来。
     *
     * 这样默认值 94% 正好等于老版本的 0xF0（240），升级后一像素都不变；
     * 而 100% 是真的不透明，不会被底色自带的 alpha 提前打折。
     */
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** 面板底、描边、高亮各自的原始不透明度，绘制时再乘以设置里的「背景不透明度」。 */
    private val panelBaseAlpha = 0xFF
    private var strokeBaseAlpha = 0
    private var highlightBaseAlpha = 0

    private val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density
        }

    /**
     * 面板外侧的分离层（暗底当投影、亮底当描边）。
     *
     * 面板是浮在**任意内容**上的：白底设置页、全黑视频、花色壁纸、灰底表格都可能。
     * 只靠面板自身的底色时，浅色面板贴白底就"没有边"，深色面板贴黑底同理。
     * 这一层用反色画在面板外面，任何背景上都能把轮廓勾出来；它只在面板底不透明度
     * 足够时出现，拉到 0（只剩图标文字）就自动让位，不会凭空多出一个框。
     */
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var haloBaseAlpha = 0

    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** 面板完全透明时，选中行改用**描边**：实心底色在花色背景上会糊成一片。 */
    private val highlightRingPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density * 1.4f
        }
    private val scrollBarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var scrollBarBaseAlpha = 0
    private val iconPaint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val textPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = scaledDensity * 14f
        }

    /**
     * 搜索行的输入框。
     *
     * 独立一套画笔而不是复用面板底：面板拉到全透明时（只剩图标文字），
     * 输入框仍然需要一个能看清的轮廓，否则用户不知道往哪儿敲字。
     */
    private val fieldPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fieldStrokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density * 1f
        }
    private val fieldIconPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density * 1.6f
            strokeCap = Paint.Cap.ROUND
        }
    private var fieldBaseAlpha = 0
    private var fieldStrokeBaseAlpha = 0

    /** 占位提示与空结果文案：比正文淡，但仍然跟着整条的不透明度走。 */
    private val hintPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = scaledDensity * 14f
        }

    /** 命中片段的高亮色。 */
    private val accentPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = scaledDensity * 14f
        }

    /** 空结果文案相对整条透明度的额外折扣。 */
    private val emptyPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = scaledDensity * 13f
            textAlign = Paint.Align.CENTER
        }

    /** 右侧 A–Z 轨道。 */
    private val railPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = scaledDensity * 9f
            textAlign = Paint.Align.CENTER
        }
    private val railActivePaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = scaledDensity * 9f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }

    /** 输入框里的光标。 */
    private val caretPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        applyPalette()
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** 按当前深浅色重设全部颜色。深浅色的差别只在这里，绘制代码不必再判断。 */
    private fun applyPalette() {
        panelPaint.color = if (night) 0xFF242427.toInt() else 0xFFF8F8FA.toInt()
        strokePaint.color = if (night) 0x38FFFFFF else 0x14000000
        highlightPaint.color = if (night) 0x33FFFFFF else 0x12000000
        highlightRingPaint.color = if (night) 0x8CFFFFFF.toInt() else 0x66000000
        // 反色分离层：深色面板配亮描边、浅色面板配暗投影。
        haloPaint.color = if (night) 0x1FFFFFFF else 0x26000000
        scrollBarPaint.color = if (night) 0x59FFFFFF else 0x33000000
        textPaint.color = if (night) 0xFFF2F2F4.toInt() else 0xFF232326.toInt()
        strokeBaseAlpha = if (night) 0x38 else 0x14
        highlightBaseAlpha = if (night) 0x33 else 0x12
        haloBaseAlpha = if (night) 0x1F else 0x26
        scrollBarBaseAlpha = if (night) 0x59 else 0x33
        // 输入框：比正文行更"凹"一点，靠底色 + 描边两条同时说明这是可输入区域。
        //
        // 深色主题下用**浅色低透明度**而不是深色：深色底上再叠一层深色等于没有，
        // 只剩一根描边，看着像个空框；浅色主题下反过来，用接近纯白的实底把它从面板里抬起来。
        fieldPaint.color = 0xFFFFFFFF.toInt()
        fieldBaseAlpha = if (night) 0x1E else 0xB4
        fieldStrokePaint.color = if (night) 0x40FFFFFF else 0x1F000000
        fieldStrokeBaseAlpha = if (night) 0x40 else 0x1F
        fieldIconPaint.color = if (night) 0xFFCFCFD4.toInt() else 0xFF5A5A60.toInt()
        hintPaint.color = if (night) 0xFFB8B8BE.toInt() else 0xFF7A7A82.toInt()
        emptyPaint.color = if (night) 0xFFA8A8AE.toInt() else 0xFF8A8A92.toInt()
        accentPaint.color = if (night) 0xFF9CC7FF.toInt() else 0xFF0B63CE.toInt()
        railPaint.color = if (night) 0xFFB8B8BE.toInt() else 0xFF7A7A82.toInt()
        railActivePaint.color = accentPaint.color
        caretPaint.color = accentPaint.color
    }

    private fun refreshPaletteIfNeeded() {
        val current = isNightMode()
        if (current == night) return
        night = current
        applyPalette()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshPaletteIfNeeded()
        invalidate()
    }
    private val srcRect = Rect()
    private val dstRect = RectF()
    /** 命中矩形：固定为动画结束后的位置，点击判定只用它。 */
    private val panelRect = RectF()
    private val drawRect = RectF()
    private val rowRect = RectF()
    private val iconClipPath = Path()

    private var side = CornerSide.Left
    private var entries: List<RadialEntry> = emptyList()
    private var style = SideBarStyle()
    private var panelTop = 0f
    /** 不含键盘位移的顶边：键盘收起后要能原样回到这里。 */
    private var basePanelTop = 0f
    private var panelLeft = 0f
    private var panelHeight = 0f
    /** 列表态的宽度（来自设置）。搜索态的宽度另算，两者之间做动画。 */
    private var basePanelWidth = 0f
    private var searchPanelWidth = 0f
    /** 0 = 列表宽，1 = 搜索宽。搜索态展开/收起只改这一个值。 */
    private var widthFraction = 0f
    private var displayWidthPx = 0f
    private var displayHeightPx = 0f
    /** 键盘占掉的高度：面板要整体上移，否则底部几行压在键盘下面。 */
    private var imeBottomPx = 0
    /** 面板到屏幕边缘的距离：决定"完全藏起来"要横向挪多远。 */
    private var edgeGapPx = 0f
    /** 本次展开用到的系统占位（状态栏 / 导航条 / 刘海侧边）。 */
    private var insets = SideBarInsets.None
    private var iconSizePx = 0f
    private var visibleRows = 0
    private var scrollPx = 0f
    private var maxScrollPx = 0f
    /**
     * 当前高亮：`HEADER` 表示虚拟首行，`0..n` 是应用行下标，null 表示没高亮。
     *
     * 用 -1 而不是另一个可空字段：高亮只有"在哪一行"一个维度，
     * 两个可空字段会出现"首行和某项同时亮着"这种不存在的状态。
     */
    private var selectedRow: Int? = null

    /**
     * 展开进度：0 = 整条藏在屏幕外，1 = 停在最终位置。
     *
     * 只有三个来源：呼出瞬间的初值（[begin]）、越过 33dp 判定线后的 [settleTo]、
     * 收尾的 [settleOpen] / [settleClosed]。手势本身**不再逐帧写这个值**——
     * 原生没有"半开"状态，宽度也不跟手，跟手的只是那条线。
     * **只驱动位置，绝不参与透明度**：浓淡自始至终等于设置值，
     * 不会出现"按着时半透明、松手后变实"的跳变。
     */
    private var reveal = 0f

    private var animator: ValueAnimator? = null

    /**
     * 当前动画的目标进度（null = 没有在播）。
     *
     * 用来把"同一个目标的重复请求"去重：手势末段可能在同一帧里连续要求"开 / 关 / 开"，
     * 每次重启动画都会把计时清零，最后那段就永远走不完。
     */
    private var revealTarget: Float? = null
    private var widthAnimator: ValueAnimator? = null
    private var disposed = false

    /** 拉出时刻：用来区分"闪电式拉一下立刻抬手"和"正常拉出后再松手"。 */
    private var shownAtMs = 0L

    // ---- 搜索态 ----

    /** 是否已进入搜索（输入框接管了列表）。 */
    /** 首行搜索入口是否显示（见 [begin] 的 showSearchRow）。 */
    private var headerVisible = true

    private var searching = false
    /** 搜索用的三路键：进搜索那一刻建一次，之后随目录复用。 */
    private var searchKeys: List<SearchKeys> = emptyList()
    /** 轨道上要点的字母：随索引一起算一次，不要在每帧绘制里重新扫几百个名称。 */
    private var railAvailable: Set<Char> = emptySet()
    /** [searchKeys] 是为哪一份目录建的；目录换了才需要重建。 */
    private var keyedFor: List<RadialEntry>? = null
    private var searchHits: List<SearchHit> = emptyList()
    private val session = SideBarSearchSession()
    /** 键盘弹不出来 → 降级成 A–Z 轨道。 */
    private var keyboardUnavailable = false
    private var caretVisible = true
    private var railTracking = false

    /** 收起动画结束（窗口可以移除了）。 */
    var onDismissed: (() -> Unit)? = null

    /** 展开后直接点选：把列表留着当菜单用，而不是"松手即启动"。 */
    var onTap: ((Int) -> Unit)? = null

    /** 点到列表外：收起。 */
    var onOutsideTap: (() -> Unit)? = null

    /** 命中虚拟首行：需要控制器把窗口改成可获焦并把键盘叫出来。 */
    var onSearchRequested: (() -> Unit)? = null

    /** 用户在搜索态按了返回：退回列表态（不收起面板）。 */
    var onSearchExitRequested: (() -> Unit)? = null

    /**
     * 是否接收触摸。
     *
     * 拉出来后松手而没上下滑时，控制器会把窗口改成可触摸并置为 true，
     * 于是列表留在屏幕上等点击——这才是原生侧边栏的手感。
     */
    private var interactive = false

    /**
     * 触摸会话门禁（见 [SideBarTouchGate]）。
     *
     * 窗口是在手势结束后才从 `NOT_TOUCHABLE` 切成可触摸的，快甩时事件队列里还压着
     * 上一次手势的尾巴；窗口一变成可点，InputDispatcher 就会按新的 hit-test 把它们
     * 派进来。没有配对 DOWN 的 UP/CANCEL 落到面板外，本来会被当成"点了面板外"，
     * 刚拉出来的列表当场收掉——手越快越容易踩到。
     */
    private val touchGate = SideBarTouchGate()

    private var touchDownY = 0f
    private var lastTouchY = 0f
    private var touchScrolling = false

    private val scroller = OverScroller(context)
    private val minFlingVelocity =
        ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat()
    private val maxFlingVelocity =
        ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()
    private var velocityTracker: VelocityTracker? = null
    private val flingRunnable =
        object : Runnable {
            override fun run() {
                if (disposed) return
                if (!scroller.computeScrollOffset()) return
                val next = scroller.currY.toFloat().coerceIn(0f, maxScrollPx)
                if (next != scrollPx) {
                    scrollPx = next
                    invalidate()
                }
                if (!scroller.isFinished) postOnAnimation(this)
            }
        }

    /** 光标闪烁：只在搜索态跑，且每次按键都把相位复位到"亮"。 */
    private val caretBlink =
        object : Runnable {
            override fun run() {
                if (disposed || !searching) return
                caretVisible = !caretVisible
                invalidate()
                postDelayed(this, CARET_BLINK_MS)
            }
        }

    fun setInteractive(value: Boolean) {
        interactive = value
        // 变成可点的一瞬间补一帧：窗口参数刚被改过（去掉了 NOT_TOUCHABLE），
        // 有些 ROM 会保留上一帧的 surface 内容，不重绘就看到"松手前后不一致"。
        if (value) {
            touchGate.arm(SystemClock.uptimeMillis())
            invalidate()
        }
    }

    /** 是否已经进入"可点选"状态（= 这一次呼出已经完成，正在等用户点）。 */
    fun isInteractive(): Boolean = interactive

    /**
     * 面板是否已经明显弹出（超过一半）。
     *
     * 只给 ACTION_CANCEL 的兜底判定用：系统抢走触摸流时给的坐标常常是 0 或上一帧
     * 的残留，不能拿它重算开关；而"面板已经摊在屏幕上"这件事是客观的，
     * 不该因为抢流就把它收掉。
     */
    fun isMostlyOpen(): Boolean = reveal >= 0.5f

    /** 当前展开进度 0–1（只读）。手势力图"接着上次的位置继续"时要用它。 */
    fun revealProgress(): Float = reveal

    /**
     * 面板此刻的**目标态**：正在/已经展开为 true，正在/已经收回为 false。
     *
     * 与 [revealProgress] 的区别在"半路"：收到一半时进度是 0.4，目标却是关。
     * 控制器在按下把手时用它初始化 `panelOpen`（对应原生 `a#g`）——
     * 若拿"面板还在不在"当目标态，用户没等它缩完就又拉，第一次 MOVE 算出的
     * `want=true` 会被"目标没变"挡掉，收回动画继续跑完，然后才从 0 重新弹出，
     * 屏幕上就是"闪一下"。
     */
    fun isOpening(): Boolean = revealTarget?.let { it > 0.5f } ?: (reveal >= 0.5f)

    /** 是否已经完整展开（差一个像素以内）。 */
    fun isFullyOpen(): Boolean = SideBarRevealMotion.isFullyOpen(reveal)

    fun begin(
        side: CornerSide,
        entries: List<RadialEntry>,
        anchorY: Float,
        iconSizeDp: Int,
        displayWidth: Float,
        displayHeight: Float,
        style: SideBarStyle = SideBarStyle(),
        /**
         * 起手点是否预选一行。
         *
         * 「松手后点选」模式下必须传 false：那时用户还没做任何挑选，呼出瞬间就有一行
         * 亮着会被读成"已经选中了"，松手却不启动，观感与预期都对不上。
         */
        preselect: Boolean = true,
        /** 系统占位：列表不压状态栏、不压导航条。 */
        insets: SideBarInsets = SideBarInsets.None,
        /** 起始展开进度：越过阈值的那一刻已经有了一段内拖距离，不该从 0 重来。 */
        initialReveal: Float = 0f,
        /**
         * 是否显示首行搜索入口。
         *
         * 关闭时首行整体消失：不占高度、不绘制、不参与命中，列表从第一行开始。
         * 代价是这一轮没法再进搜索（搜索只由这一行进入）。
         */
        showSearchRow: Boolean = true,
    ) {
        this.side = side
        this.entries = entries
        this.style = style
        this.insets = insets.sanitized()
        this.iconSizePx = density * iconSizeDp.coerceIn(24, 72)
        this.headerVisible = showSearchRow
        displayWidthPx = displayWidth
        displayHeightPx = displayHeight
        // 新一次呼出：搜索状态（查询、结果、宽度、键盘降级）一律清空。
        resetSearchState()
        basePanelWidth = SideBarGeometry.panelWidthPx(density, style)
        searchPanelWidth =
            SideBarGeometry.searchPanelWidthPx(
                density = density,
                style = style,
                displayWidth = displayWidth,
            )
        // 可视行数按"虚拟首行 + 全部应用"算：搜索态结果再少，面板高度也不缩，
        // 否则每敲一个字面板都跟着跳一下。
        visibleRows =
            SideBarGeometry.visibleRows(
                entries.size + headerRows(),
                displayHeight,
                density,
                style,
                this.insets,
            ).coerceAtLeast(headerRows())
        panelHeight = SideBarGeometry.panelHeightPx(visibleRows, density, style)
        basePanelTop =
            SideBarGeometry.panelTop(
                anchorY,
                panelHeight,
                displayHeight,
                density,
                style,
                this.insets,
            )
        panelTop = basePanelTop
        maxScrollPx =
            SideBarGeometry.maxScrollPx(itemCount(), itemRows(), density, style)
        scrollPx =
            SideBarGeometry.initialScrollPx(
                anchorY = anchorY,
                panelTop = itemsTop(),
                itemCount = itemCount(),
                visibleRows = itemRows(),
                density = density,
                style = style,
            )
        panelLeft =
            SideBarGeometry.panelLeft(
                atLeft = side == CornerSide.Left,
                displayWidth = displayWidth,
                panelWidth = basePanelWidth,
                density = density,
                style = style,
                insets = this.insets,
            )
        // 面板从屏幕外滑进来，"藏起来"要挪的距离 = 面板宽 + 它离边缘的空隙。
        edgeGapPx =
            if (side == CornerSide.Left) {
                panelLeft
            } else {
                (displayWidth - panelLeft - basePanelWidth).coerceAtLeast(0f)
            }
        updatePanelRect()
        // 起手点可能因列表被夹到屏幕边缘而落在内容区外，这时退回"最近的一行"，
        // 至少让用户看到高亮从哪开始，而不是一片空白。
        selectedRow =
            if (!preselect) {
                null
            } else {
                strictRowAt(anchorY) ?: looseRowAt(anchorY)
            }
        reveal = initialReveal.coerceIn(0f, 1f)
        shownAtMs = SystemClock.uptimeMillis()
        // 带上实际生效的两个不透明度：真机上"设了 100 却还是半透明"时，
        // 看这一条就能分清是设置没同步到 system_server（这里不是 100），
        // 还是画出来了但被窗口层压暗（这里是 100、屏幕却淡）。
        debug(
            "HYPEROS_SIDEBAR_SHOWN_" + side.name + "_N" + entries.size +
                "_ROWS" + visibleRows + "_TOP" + panelTop.toInt() + "_W" + displayWidth.toInt() +
                "_PA" + (style.panelAlpha * 100f).toInt() +
                "_CA" + (style.contentAlpha * 100f).toInt() +
                "_IN" + insets.top.toInt() + "/" + insets.bottom.toInt() +
                "_R" + (reveal * 100f).toInt(),
        )
        // 关键的一帧：窗口是常驻复用的，呼出时**不会再发生 addView**，
        // 也就没有"首次显示"那一帧。不主动重绘的话，屏幕上留的还是上一轮
        // 收起动画的残帧，看起来就是"呼出时有个不归设置管的默认透明度"。
        invalidate()
    }

    // ---- 行模型 ----

    /** 首行占几行：显示搜索入口时 1，关掉后 0（列表整体上移一行）。 */
    private fun headerRows(): Int = if (headerVisible) 1 else 0

    /** 虚拟首行占几行：开了就是 1，搜索行与输入框是同一个位置。 */
    private fun itemRows(): Int = (visibleRows - headerRows()).coerceAtLeast(0)

    /** 当前显示的应用条数：列表态是全部，搜索态是命中数。 */
    private fun itemCount(): Int = if (filtered()) searchHits.size else entries.size

    /**
     * 当前列表是否已被搜索结果替换。
     *
     * 只看 [SideBarSearchSession.isActive]，不看 `searching`：刚进搜索、还一个字都没敲时
     * 应该继续显示完整列表——这时把列表清空、只留一句"没有匹配的应用"，
     * 用户会以为搜索把应用弄丢了。
     */
    private fun filtered(): Boolean = searching && session.isActive

    private fun rowHeightPx(): Float = SideBarGeometry.rowHeightPx(density, style)

    /**
     * 应用行的"内容原点"。
     *
     * [SideBarGeometry] 的行列换算都以"panelTop + 内边距"为起点，虚拟首行占掉第一行，
     * 所以应用行要整体下移一行。把起点挪一行比给每个算式加偏移参数更不容易出错：
     * 绘制、命中、滚动三处拿到的是同一个值。
     */
    private fun itemsTop(): Float = panelTop + headerRows() * rowHeightPx()

    /** 应用行内容的上下边界（裁剪与命中都用它）。 */
    private fun itemsClipTop(): Float =
        itemsTop() + SideBarGeometry.contentPaddingPx(density, style)

    private fun itemsClipBottom(): Float =
        itemsClipTop() + itemRows() * rowHeightPx()

    /**
     * 手指 Y 落在哪：`HEADER` 表示虚拟首行，`>= 0` 是应用行，null 是没压到。
     *
     * 虚拟首行**固定在顶部**，不随滚动移动，所以先单独判它。
     */
    private fun strictRowAt(y: Float): Int? {
        if (visibleRows <= 0) return null
        val padding = SideBarGeometry.contentPaddingPx(density, style)
        if (headerVisible) {
            val headerTop = panelTop + padding
            val headerBottom = headerTop + rowHeightPx()
            if (y >= headerTop && y < headerBottom) return HEADER
        }
        return SideBarGeometry.rowIndexAt(
            y = y,
            panelTop = itemsTop(),
            itemCount = itemCount(),
            visibleRows = itemRows(),
            scrollPx = scrollPx,
            density = density,
            strict = true,
            style = style,
        )
    }

    /** 宽松版：落在两行之间或内容区外时，退回最近的一行。 */
    private fun looseRowAt(y: Float): Int? {
        if (visibleRows <= 0) return null
        val padding = SideBarGeometry.contentPaddingPx(density, style)
        if (headerVisible) {
            val headerMid = panelTop + padding + rowHeightPx() / 2f
            if (y < headerMid) return HEADER
        }
        return SideBarGeometry.rowIndexAt(
            y = y,
            panelTop = itemsTop(),
            itemCount = itemCount(),
            visibleRows = itemRows(),
            scrollPx = scrollPx,
            density = density,
            strict = false,
            style = style,
        )
    }

    // ---- 搜索态 ----

    fun isSearching(): Boolean = searching

    /**
     * 进入搜索：建索引、切状态、横向展开。
     *
     * 索引在**这一刻**才建：它要遍历几百个应用名做转写，放在手势进行中会掉帧。
     * 目录构建时已在后台线程预热过（见 `HyperOsAppCatalog`），这里通常只是查表。
     */
    fun enterSearch() {
        if (disposed || searching) return
        ensureSearchKeys()
        searching = true
        // 输入法只认"有焦点的文本编辑器"：纯 View 默认不可获焦，不显式打开的话
        // 后面 requestFocus() 会静默失败，键盘永远弹不出来。
        isFocusable = true
        isFocusableInTouchMode = true
        requestFocus()
        session.reset()
        searchHits = emptyList()
        scrollPx = 0f
        selectedRow = null
        keyboardUnavailable = false
        railTracking = false
        restartCaretBlink()
        relayoutItems()
        animateWidthTo(1f)
        invalidate()
        debug("HYPEROS_SIDEBAR_SEARCH_ENTER_N" + searchKeys.size)
    }

    /** 退出搜索，回到完整列表；查询不保留。 */
    fun exitSearch() {
        if (!searching) return
        resetSearchState()
        animateWidthTo(0f)
        invalidate()
        debug("HYPEROS_SIDEBAR_SEARCH_EXIT")
    }

    /** 控制器在 1.5 秒内没等到键盘时调用：改用字母轨道。 */
    fun setKeyboardUnavailable(value: Boolean) {
        if (keyboardUnavailable == value) return
        keyboardUnavailable = value
        invalidate()
    }

    /**
     * 键盘是否真的弹出来了（控制器用它判断要不要降级）。
     *
     * 两条路都看：`onApplyWindowInsets` 记下的高度可能还没来得及更新（那一次回调
     * 在有些 ROM 上会被合并掉），而 `rootWindowInsets` 是随时可查的当前值。
     * 少查一条就可能把"键盘已经弹出来"误判成"弹不出来"，白白降级成字母轨道。
     */
    fun isImeVisible(): Boolean {
        if (imeBottomPx > 0) return true
        val fromRoot =
            runCatching { rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0 }
                .getOrDefault(0)
        return fromRoot > 0
    }

    /** 输入法上屏。 */
    fun commitText(text: String) {
        if (!searching || text.isEmpty()) return
        session.append(text)
        refreshHits()
    }

    /** 输入法候选串变化：一样参与过滤，中文敲到一半就能看到结果。 */
    fun setComposingText(text: String) {
        if (!searching) return
        session.setComposing(text)
        refreshHits()
    }

    /** 退格。 */
    fun backspace() {
        if (!searching) return
        if (session.backspace()) refreshHits()
    }

    /**
     * 回车/输入法"搜索"键：打开第一项。
     *
     * 只在**已经过滤**（用户真的敲了字或选了字母）时才动手：刚进搜索、什么都没输入时
     * 按回车就打开列表第一项，等于把"确认输入"变成了"盲开应用的快捷键"。
     */
    fun launchFirstResult() {
        if (!searching || !filtered() || searchHits.isEmpty()) return
        onTap?.invoke(0)
    }

    private fun ensureSearchKeys() {
        if (keyedFor === entries && searchKeys.size == entries.size) return
        val started = SystemClock.uptimeMillis()
        searchKeys = AppSearchIndex.keys(entries.map { it.label })
        railAvailable = AppSearch.leadingLetters(searchKeys)
        keyedFor = entries
        debug(
            "HYPEROS_SIDEBAR_SEARCH_INDEX_N" + searchKeys.size +
                "_MS" + (SystemClock.uptimeMillis() - started),
        )
    }

    private fun refreshHits() {
        searchHits = session.hits(searchKeys)
        // 新查询从顶部开始看：停在上一轮的滚动位置会让人以为结果没变。
        scrollPx = 0f
        selectedRow = null
        relayoutItems()
        restartCaretBlink()
        invalidate()
    }

    private fun relayoutItems() {
        maxScrollPx = SideBarGeometry.maxScrollPx(itemCount(), itemRows(), density, style)
        scrollPx = scrollPx.coerceIn(0f, maxScrollPx)
    }

    /** 清空搜索状态但不触发动画（呼出、销毁、以及 [exitSearch] 的前半段都走它）。 */
    private fun resetSearchState() {
        searching = false
        // 退出搜索就把焦点交还：留着焦点会让下一次呼出时窗口"看起来"还是输入态，
        // 个别 ROM 会因此自动弹键盘。
        if (hasFocus()) clearFocus()
        isFocusable = false
        isFocusableInTouchMode = false
        session.reset()
        searchHits = emptyList()
        keyboardUnavailable = false
        railTracking = false
        caretVisible = true
        removeCallbacks(caretBlink)
        widthAnimator?.cancel()
        widthAnimator = null
        widthFraction = 0f
        applyImeBottom(0)
        if (visibleRows > 0) {
            panelTop = basePanelTop
            updatePanelRect()
        }
    }

    private fun restartCaretBlink() {
        removeCallbacks(caretBlink)
        caretVisible = true
        if (searching) postDelayed(caretBlink, CARET_BLINK_MS)
    }

    // ---- 几何 ----

    private fun panelWidthNow(): Float =
        basePanelWidth + (searchPanelWidth - basePanelWidth) * widthFraction

    /**
     * 当前左边。
     *
     * 左侧面板钉住左边、往右长；右侧面板钉住**右边**、往左长——否则展开时整块会
     * 从屏幕外长出来一部分，看着像"面板跑偏了"。
     */
    private fun panelLeftNow(): Float {
        if (side == CornerSide.Left) return panelLeft
        val rightEdge = panelLeft + basePanelWidth
        return (rightEdge - panelWidthNow()).coerceAtLeast(0f)
    }

    /** 命中矩形始终按"动画结束后的位置"算，点击判定不受展开进度影响。 */
    private fun updatePanelRect() {
        val width = panelWidthNow()
        val left = panelLeftNow()
        panelRect.set(left, panelTop, left + width, panelTop + panelHeight)
    }

    /**
     * 键盘占位：面板整体上移，底部不被键盘压住。
     *
     * 只改 [panelTop]（而不是在绘制时再加一个偏移）：行位置、命中判定、滚动裁剪
     * 全都从它派生，一处改动各处一致；漏改任何一处都会出现"看得见却点不到"。
     */
    private fun applyImeBottom(bottom: Int) {
        val next = bottom.coerceAtLeast(0)
        if (next == imeBottomPx) return
        imeBottomPx = next
        val margin = SideBarGeometry.panelMarginPx(density, style)
        val minTop = margin + insets.top
        // 位移一律从**不含键盘位移**的顶边重算：拿当前 panelTop 去算，
        // 键盘高度变一次就会在旧位移上再叠一层，面板越推越高。
        val bottomLimit = displayHeightPx - imeBottomPx - margin
        val shift = (basePanelTop + panelHeight - bottomLimit).coerceAtLeast(0f)
        panelTop = (basePanelTop - shift).coerceAtLeast(minTop)
        updatePanelRect()
        invalidate()
    }

    override fun onApplyWindowInsets(windowInsets: WindowInsets): WindowInsets {
        if (searching) {
            // 只有搜索态关心键盘：列表态窗口不可获焦，本来就不会弹键盘。
            applyImeBottom(windowInsets.getInsets(WindowInsets.Type.ime()).bottom)
        }
        return super.onApplyWindowInsets(windowInsets)
    }

    /** 手势进行中：手指 Y 换算成第几行。
     *
     * 这里**不滚动**，一行都不滚。手指在屏幕上移动多少，高亮就走多少：
     * 内容坐标固定、手指位置唯一决定选中行，所以高亮是严格单调的，
     * 不存在"手指和内容同时动、在行边界上互相追"的可能。
     *
     * 代价是手势期间只能选到当前可见的那一屏；要选更远的项，把手指拖到面板外
     * 松手，列表会留成可滚动的菜单，滚完再点。这是刻意换来的确定性。
     *
     * 返回 null 表示手指当前没压在任何一行上（面板外或内边距里），
     * 上层据此清掉高亮，松手时也就不会启动任何东西。
     */
    fun updateFinger(y: Float): Int? = publishSelection(strictRowAt(y))

    /** 清掉高亮：点选模式松手后，不希望留一个"好像已经选中"的行。 */
    fun clearSelection() {
        if (selectedRow == null) return
        selectedRow = null
        invalidate()
    }

    private fun publishSelection(row: Int?): Int? {
        if (row != selectedRow) {
            selectedRow = row
            invalidate()
        }
        return row
    }

    /** 松手后靠剩余速度继续滑一段：几百项的列表靠它才能"甩"到底。 */
    private fun stopFling() {
        scroller.forceFinished(true)
        removeCallbacks(flingRunnable)
    }

    /** 取出松手瞬时速度（px/s，向上为负）并回收 tracker。 */
    private fun consumeFlingVelocity(event: MotionEvent): Float {
        val tracker = velocityTracker ?: return 0f
        tracker.addMovement(event)
        tracker.computeCurrentVelocity(1000, maxFlingVelocity)
        val velocity = tracker.yVelocity
        tracker.recycle()
        velocityTracker = null
        return velocity
    }

    private fun startFling(velocityY: Float) {
        if (maxScrollPx <= 0f) return
        if (abs(velocityY) < minFlingVelocity) return
        // 惯性滚动时不再按手指位置高亮：手指已经抬起，跟着内容跳只会闪。
        selectedRow = null
        scroller.fling(
            0,
            scrollPx.toInt(),
            0,
            -velocityY.toInt(),
            0,
            0,
            0,
            maxScrollPx.toInt(),
        )
        postOnAnimation(flingRunnable)
        invalidate()
    }

    /**
     * 列表是否已经"展开到位"——决定松手是启动还是留屏。
     *
     * 只看时间窗：按下到松手是否超过了设置里的「启动延时」。默认 0，等于抬手即启动，
     * 与原生一致。
     *
     * **不再看展开进度**。3.5.23 起面板只有开 / 关两态，越过判定线就开始一段固定
     * 时长的过渡；拿"动画走到 92%"当闸，会让快速甩出后立刻松手的人明明已经展开、
     * 却被告知"还没到位"，表现就是"拉出来了却没打开"。动画只是视觉，不该决定逻辑。
     */
    fun isSettled(): Boolean =
        SideBarGeometry.isSettled(SystemClock.uptimeMillis() - shownAtMs, style.settleMs)

    fun side(): CornerSide = side

    /**
     * 按下标取应用。
     *
     * 搜索态下 [index] 是**结果列表**里的下标，要换算回原目录位置——
     * 启动的是屏幕上那一行对应的应用，不是原列表同一位置的应用。
     */
    fun entryAt(index: Int): RadialEntry? {
        if (index < 0) return null
        val real =
            if (filtered()) {
                searchHits.getOrNull(index)?.index ?: return null
            } else {
                index
            }
        return entries.getOrNull(real)
    }

    /** 严格命中：只有真正压在某一行的内容区上才算。 */
    fun hitAt(x: Float, y: Float): SideBarHit {
        if (!panelRect.contains(x, y)) return SideBarHit.None
        val row = strictRowAt(y) ?: return SideBarHit.None
        return if (row == HEADER) SideBarHit.Search else SideBarHit.App(row)
    }

    /**
     * 展开：从当前进度滑到最终位置。
     *
     * 时长固定 [SideBarRevealMotion.NATIVE_ANIM_MS]，与原生那条 190ms 的 morph 一致；
     * 系统关掉动画（动画缩放 0）时直接跳到终点，不做过渡。
     */
    fun settleOpen(durationMs: Long = SideBarRevealMotion.NATIVE_ANIM_MS) {
        if (disposed) return
        if (SideBarRevealMotion.isFullyOpen(reveal)) return
        animateRevealTo(1f, onEnd = null, durationMs = durationMs)
    }

    /**
     * 收回：从当前进度滑回屏幕外，结束后回调 [onDismissed]。
     *
     * 与呼出共用同一条位移通道，所以"拉开又推回去"看起来是一次连续的动作，
     * 而不是"先弹回再淡出"两段。
     */
    fun settleClosed(durationMs: Long = SideBarRevealMotion.NATIVE_ANIM_MS) {
        if (disposed) return
        // 已经贴在屏幕外：不必再播一段 190ms 的空动画，直接收尾。
        if (reveal <= SideBarRevealMotion.FULL_OPEN_EPSILON) {
            reveal = 0f
            invalidate()
            onDismissed?.invoke()
            return
        }
        animateRevealTo(0f, onEnd = { onDismissed?.invoke() }, durationMs = durationMs)
    }

    /**
     * 手势中按原生那条判定线切换目标态：展开 → 收回，收回 → 展开。
     *
     * 与 [settleOpen] / [settleClosed] 的区别只有一个：**不绑定 [onDismissed]**。
     * 手势还没结束，面板可能只是"暂时退回去"——手指再往里推就越线重开了，
     * 那时窗口必须还在，不能在这一步被摘掉。
     */
    fun settleTo(open: Boolean, durationMs: Long = SideBarRevealMotion.NATIVE_ANIM_MS) {
        if (disposed) return
        val target = if (open) 1f else 0f
        if (abs(target - reveal) < SideBarRevealMotion.FULL_OPEN_EPSILON) return
        animateRevealTo(target, onEnd = null, durationMs = durationMs)
    }

    private fun animateRevealTo(
        target: Float,
        onEnd: (() -> Unit)?,
        durationMs: Long,
    ) {
        // 已经在往同一个目标走：不要重启动画。
        // 手势末段「越线 → 收回 → 又越线 → 抬手」会在同一帧里连发几次相同目标，
        // 每来一次就把 190ms 的计时清零，观感是"最后一段怎么也走不完"。
        if (revealTarget == target && animator?.isRunning == true) return
        animator?.cancel()
        revealTarget = target
        val from = reveal
        val scale = SystemMotion.durationScale()
        if (!SystemMotion.animationsRunning(scale)) {
            reveal = target
            revealTarget = null
            invalidate()
            onEnd?.invoke()
            return
        }
        val duration =
            SystemMotion
                .scaledMillis(durationMs, scale)
                .coerceAtLeast(1)
        animator =
            ValueAnimator.ofFloat(from, target).apply {
                this.duration = duration.toLong()
                // 纯减速：手指抬起时速度已经带着方向，再叠一条 S 曲线会显得"迟疑"。
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener {
                    reveal = it.animatedValue as Float
                    invalidate()
                }
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        private var cancelled = false

                        override fun onAnimationCancel(animation: android.animation.Animator) {
                            cancelled = true
                        }

                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            // 目标已经落地（或这一段被取消）：下一次请求必须重新判定，
                            // 否则"到 1 之后又要求到 1"会被上面那条去重挡掉。
                            if (revealTarget == target) revealTarget = null
                            if (cancelled || disposed) return
                            onEnd?.invoke()
                        }
                    },
                )
                start()
            }
    }

    /**
     * 搜索态横向展开/收回。
     *
     * 160ms 减速曲线：和呼出、收回完全同一种手感。系统关掉动画时直接跳到终点——
     * 那时任何过渡对用户都是"多余的延迟"。
     */
    private fun animateWidthTo(target: Float) {
        widthAnimator?.cancel()
        val from = widthFraction
        if (abs(target - from) < WIDTH_EPSILON) {
            widthFraction = target
            updatePanelRect()
            return
        }
        val scale = SystemMotion.durationScale()
        if (!SystemMotion.animationsRunning(scale)) {
            widthFraction = target
            updatePanelRect()
            return
        }
        widthAnimator =
            ValueAnimator.ofFloat(from, target).apply {
                duration = SystemMotion.scaledMillis(SEARCH_EXPAND_MS, scale).toLong()
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener {
                    widthFraction = it.animatedValue as Float
                    updatePanelRect()
                    invalidate()
                }
                start()
            }
    }

    /**
     * 清空内容但保留窗口，供下次呼出复用。
     *
     * 不复用窗口的话，每次呼出 `addView` 都会让系统播一段进入过渡；那段过渡在
     * "不可触摸 + 无焦点"的悬浮窗上可能一直不结束，整条就停在偏淡的 alpha 上，
     * 直到松手改窗口参数触发 relayout 才"变实"——这就是用户看到的松手跳变。
     *
     * 清空后 [onDraw] 第一行就 return，屏幕上什么都不会画。
     */
    fun reset() {
        stopFling()
        velocityTracker?.recycle()
        velocityTracker = null
        animator?.cancel()
        animator = null
        revealTarget = null
        resetSearchState()
        removeCallbacks(caretBlink)
        entries = emptyList()
        keyedFor = null
        searchKeys = emptyList()
        railAvailable = emptySet()
        selectedRow = null
        scrollPx = 0f
        maxScrollPx = 0f
        reveal = 0f
        interactive = false
        invalidate()
    }

    fun disposeOverlay() {
        disposed = true
        stopFling()
        velocityTracker?.recycle()
        velocityTracker = null
        animator?.cancel()
        animator = null
        widthAnimator?.cancel()
        widthAnimator = null
        removeCallbacks(caretBlink)
        onDismissed = null
        onSearchRequested = null
        onSearchExitRequested = null
    }

    private fun scrollBy(delta: Float) {
        if (maxScrollPx <= 0f) return
        val next = (scrollPx + delta).coerceIn(0f, maxScrollPx)
        if (next == scrollPx) return
        scrollPx = next
        invalidate()
    }

    // ---- 输入 ----

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (searching) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_BACK -> {
                        // 返回只退出搜索，不收起面板：用户多半是想回到完整列表再挑。
                        onSearchExitRequested?.invoke()
                        return true
                    }
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER,
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    -> {
                        launchFirstResult()
                        return true
                    }
                    KeyEvent.KEYCODE_DEL -> {
                        backspace()
                        return true
                    }
                }
            }
            // 其余按键交给输入法连接处理（拼音串就是从这里进来的）。
            return super.dispatchKeyEvent(event)
        }
        return super.dispatchKeyEvent(event)
    }

    /** 搜索态才声明自己是文本编辑器；其余时候窗口本来也拿不到键盘。 */
    override fun onCheckIsTextEditor(): Boolean = searching

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        if (!searching) return super.onCreateInputConnection(outAttrs)
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions =
            EditorInfo.IME_ACTION_SEARCH or
                EditorInfo.IME_FLAG_NO_FULLSCREEN or
                EditorInfo.IME_FLAG_NO_EXTRACT_UI
        outAttrs.initialCapsMode = 0
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                text?.let { this@SideBarOverlayView.commitText(it.toString()) }
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                this@SideBarOverlayView.setComposingText(text?.toString().orEmpty())
                return true
            }

            override fun finishComposingText(): Boolean {
                this@SideBarOverlayView.setComposingText("")
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                // 一次最多删 32 个（与查询上限同量级）：输入法偶尔会发一个很大的值，
                // 真按它循环会把主线程拖住。
                repeat(beforeLength.coerceIn(0, MAX_DELETE_PER_EVENT)) {
                    this@SideBarOverlayView.backspace()
                }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DEL -> {
                            this@SideBarOverlayView.backspace()
                            return true
                        }
                        KeyEvent.KEYCODE_ENTER,
                        KeyEvent.KEYCODE_NUMPAD_ENTER,
                        -> {
                            this@SideBarOverlayView.launchFirstResult()
                            return true
                        }
                    }
                }
                return true
            }

            override fun performEditorAction(actionCode: Int): Boolean {
                this@SideBarOverlayView.launchFirstResult()
                return true
            }

            override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence =
                session.filterText().takeLast(n.coerceAtLeast(0))

            override fun getTextAfterCursor(n: Int, flags: Int): CharSequence = ""

            override fun getSelectedText(flags: Int): CharSequence? = null

            override fun getCursorCapsMode(reqModes: Int): Int = 0
        }
    }

    // ---- 触摸 ----

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive) return false
        // 会话门禁：只有真正的 DOWN 才开启一轮触摸，滞留的 UP/CANCEL 不算数。
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchGate.onDown(panelRect.contains(event.x, event.y))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                when (touchGate.onUpOrCancel(event.downTime)) {
                    SideBarTouchDrop.ORPHAN -> {
                        debug("HYPEROS_SIDEBAR_TOUCH_ORPHAN")
                        return true
                    }
                    SideBarTouchDrop.STALE -> {
                        debug("HYPEROS_SIDEBAR_TOUCH_STALE")
                        return true
                    }
                    null -> Unit
                }
            }
        }
        if (railVisible()) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    if (isOnRail(event.x)) {
                        // 按住轨道时，列表的惯性滚动必须立刻停下：轨道选中的是新的一组结果，
                        // 让旧列表还在滑会看起来像"点了没反应"。
                        stopFling()
                        railTracking = true
                        updateRail(event.y)
                        return true
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (railTracking) {
                        updateRail(event.y)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (railTracking) {
                        railTracking = false
                        return true
                    }
                }
            }
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 手指再落下就接管：惯性滚动立刻停住，否则列表会"抢"手指。
                stopFling()
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                touchDownY = event.y
                lastTouchY = event.y
                touchScrolling = false
                // 按下只高亮、不滚动：点在最上面一行时，任何自动滚动都会让抬手选中别的一项。
                // 按在面板外就什么都不做——那一下只是"点空白收起"，不该顺带点亮一行。
                if (!touchGate.isOutsideDown()) updateFinger(event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                val delta = event.y - lastTouchY
                lastTouchY = event.y
                if (!touchScrolling && abs(event.y - touchDownY) > touchSlop) {
                    touchScrolling = true
                    // 一开始滚就把高亮摘掉：手在滚动，不是在指某一项。
                    selectedRow = null
                }
                if (touchScrolling) {
                    scrollBy(-delta)
                } else if (!touchGate.isOutsideDown()) {
                    updateFinger(event.y)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (touchScrolling) {
                    // 滚动结束：列表留在原地，不当作点选；按松手时的速度再滑一段。
                    touchScrolling = false
                    startFling(consumeFlingVelocity(event))
                    return true
                }
                consumeFlingVelocity(event)
                when (val hit = hitAt(event.x, event.y)) {
                    SideBarHit.Search -> onSearchRequested?.invoke()
                    is SideBarHit.App -> onTap?.invoke(hit.index)
                    SideBarHit.None -> onOutsideTap?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                consumeFlingVelocity(event)
                // 只有"确实按在面板外"才算点外部收起。滚动中途被系统打断
                // （切后台、来电、系统手势抢占）不该顺手把面板关掉——那不是用户表达过的意图。
                if (!touchScrolling && touchGate.isOutsideDown()) onOutsideTap?.invoke()
                touchScrolling = false
                return true
            }
        }
        return true
    }

    // ---- 绘制 ----

    override fun onDraw(canvas: Canvas) {
        if (entries.isEmpty() || disposed || visibleRows <= 0) return
        // 主题可能在两次绘制之间被切走（自动深色、手动切换），这里再确认一次。
        refreshPaletteIfNeeded()
        applyContentAlphas()

        // 位置只由 [reveal] 决定：0 时整条在屏幕外，1 时就是 panelRect。
        // 宽度用当前（可能是动画中途的）值，横向展开与纵向跟手各走各的通道。
        val width = panelWidthNow()
        val left = panelLeftNow()
        val slide =
            SideBarRevealMotion.slidePx(
                progress = reveal,
                panelWidthPx = width,
                insetPx = edgeGapPx,
                atLeft = side == CornerSide.Left,
            )
        drawRect.set(left + slide, panelTop, left + slide + width, panelTop + panelHeight)

        val radius = density * 20f
        // 外侧分离层：比面板外扩 2.5dp，深浅色都靠它把边界从背景里勾出来。
        val halo = density * 2.5f
        if (haloPaint.alpha > 2) {
            canvas.drawRoundRect(
                drawRect.left - halo,
                drawRect.top - halo,
                drawRect.right + halo,
                drawRect.bottom + halo,
                radius + halo,
                radius + halo,
                haloPaint,
            )
        }
        canvas.drawRoundRect(drawRect, radius, radius, panelPaint)
        canvas.drawRoundRect(drawRect, radius, radius, strokePaint)

        if (headerVisible) drawSearchRow(canvas)
        if (filtered() && itemCount() == 0) drawEmptyHint(canvas) else drawItems(canvas)
        drawScrollBar(canvas)
        if (railVisible()) drawRail(canvas)
    }

    /** 逐画笔乘不透明度（原因见类注释里的"透明度与位置解耦"）。 */
    private fun applyContentAlphas() {
        // 背景不透明度：面板底与描边一起淡出，拉到 0 就只剩图标和文字悬在内容上。
        // 没有面板底时，文字必须自己解决可读性——加一层反色阴影，贴什么壁纸都读得清。
        val panelAlpha = style.panelAlpha.coerceIn(0f, 1f)
        // 整条不透明度：**只有设置这一个来源**（收起也不再淡出，位置会把它移出屏幕）。
        //
        // 这里逐个画笔乘，而不是像以前那样包一层 saveLayerAlpha：
        // 全屏离屏层在 system_server 的软件画布上合成时机与窗口重新布局不同步，
        // 表现就是"手指还按着时停在某个固定偏淡的值，松手后窗口一 relayout 才变实"。
        val tint = SideBarGeometry.contentTint(style.contentAlpha)
        panelPaint.alpha = (panelBaseAlpha * panelAlpha * tint).toInt().coerceIn(0, 255)
        strokePaint.alpha = (strokeBaseAlpha * panelAlpha * tint).toInt().coerceIn(0, 255)
        haloPaint.alpha = (haloBaseAlpha * panelAlpha * tint).toInt().coerceIn(0, 255)
        // 面板越透明，选中行的底色越容易被内容吃掉，按透明度反向补一点，
        // 否则拉到 0 时"选中了哪一项"完全看不出来。
        highlightPaint.alpha =
            (highlightBaseAlpha * (1f + (1f - panelAlpha) * 0.9f) * tint)
                .toInt()
                .coerceIn(0, 0x66)
        highlightRingPaint.alpha = (0x66 * tint).toInt().coerceIn(0, 0xFF)
        scrollBarPaint.alpha = (scrollBarBaseAlpha * tint).toInt().coerceIn(0, 255)
        iconPaint.alpha = (0xFF * tint).toInt().coerceIn(0, 255)
        // 文字与它的反色阴影一起淡出，避免"字淡了影子还在"。
        textPaint.alpha = (0xFF * tint).toInt().coerceIn(0, 255)
        hintPaint.alpha = (0xFF * tint).toInt().coerceIn(0, 255)
        emptyPaint.alpha = (0xFF * tint).toInt().coerceIn(0, 255)
        accentPaint.alpha = (0xFF * tint).toInt().coerceIn(0, 255)
        railPaint.alpha = (0xFF * tint).toInt().coerceIn(0, 255)
        railActivePaint.alpha = (0xFF * tint).toInt().coerceIn(0, 255)
        caretPaint.alpha = (0xFF * tint).toInt().coerceIn(0, 255)
        // 输入框的底色不受「背景不透明度」影响：它是"可输入区域"的唯一标识，
        // 面板拉到全透明时也得看得见，否则用户不知道往哪儿敲。
        fieldPaint.alpha = (fieldBaseAlpha * tint).toInt().coerceIn(0, 255)
        fieldStrokePaint.alpha = (fieldStrokeBaseAlpha * tint).toInt().coerceIn(0, 255)
        fieldIconPaint.alpha = (0xFF * tint).toInt().coerceIn(0, 255)
        if (panelAlpha < 0.6f) {
            textPaint.setShadowLayer(
                density * 3f,
                0f,
                density * 0.6f,
                if (night) 0xFF000000.toInt() else 0xFFFFFFFF.toInt(),
            )
            // 命中高亮是同一行字的一部分，阴影必须一致，否则会看出"两段字"。
            accentPaint.setShadowLayer(
                density * 3f,
                0f,
                density * 0.6f,
                if (night) 0xFF000000.toInt() else 0xFFFFFFFF.toInt(),
            )
        } else {
            textPaint.clearShadowLayer()
            accentPaint.clearShadowLayer()
        }
        // 没有板子时图标也可能糊进壁纸：给它们挂一层薄阴影，谁浅谁深都不至于看不见。
        if (panelAlpha < 0.35f) {
            iconPaint.setShadowLayer(
                density * 3f,
                0f,
                density * 0.8f,
                if (night) 0xA6000000.toInt() else 0x8CFFFFFF.toInt(),
            )
        } else {
            iconPaint.clearShadowLayer()
        }
    }

    /**
     * 虚拟首行：搜索入口 / 输入框。
     *
     * 两种形态共用同一个位置与同一套配色，只换内容——切换时除了宽度在动，
     * 其余一切都不跳，用户的视线不用重新找落点。
     */
    private fun drawSearchRow(canvas: Canvas) {
        val padding = SideBarGeometry.contentPaddingPx(density, style)
        val height = rowHeightPx()
        val top = panelTop + padding
        val fieldTop = top + density * 6f
        val fieldBottom = top + height - density * 6f
        if (fieldBottom <= fieldTop) return
        rowRect.set(
            drawRect.left + density * 6f,
            fieldTop,
            drawRect.right - density * 6f,
            fieldBottom,
        )
        val radius = (fieldBottom - fieldTop) / 2f
        // 手势滑到这一行时要有和普通应用行同样的反馈：没有高亮的话，用户不知道
        // 自己是不是已经"压在搜索入口上"，松手会不会进搜索全靠猜。
        if (selectedRow == HEADER) {
            if (style.panelAlpha >= 0.35f) {
                canvas.drawRoundRect(rowRect, radius, radius, highlightPaint)
            }
            canvas.drawRoundRect(rowRect, radius, radius, highlightRingPaint)
        }
        canvas.drawRoundRect(rowRect, radius, radius, fieldPaint)
        canvas.drawRoundRect(rowRect, radius, radius, fieldStrokePaint)

        // 放大镜：一个圆 + 一根斜柄，比画矢量图省事，任何尺寸下都不会糊。
        val iconCx = rowRect.left + density * 15f
        val iconCy = (fieldTop + fieldBottom) / 2f
        val iconRadius = density * 4.8f
        canvas.drawCircle(iconCx, iconCy - density * 0.8f, iconRadius, fieldIconPaint)
        canvas.drawLine(
            iconCx + iconRadius * 0.72f,
            iconCy + iconRadius * 0.15f,
            iconCx + iconRadius * 1.55f,
            iconCy + iconRadius * 0.98f,
            fieldIconPaint,
        )

        val textLeft = iconCx + density * 13f
        val baseline = (fieldTop + fieldBottom) / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        val maxTextWidth = (rowRect.right - density * 10f - textLeft).coerceAtLeast(1f)
        val display = session.displayText()
        val typing = searching && !keyboardUnavailable
        if (display.isEmpty()) {
            val hint = if (searching && keyboardUnavailable) "点右侧字母查找" else "搜索应用"
            canvas.drawText(hint, textLeft, baseline, hintPaint)
            return
        }
        val width = textPaint.measureText(display)
        if (width <= maxTextWidth) {
            canvas.drawText(display, textLeft, baseline, textPaint)
        } else {
            // 太长就从尾部截断：输入时用户盯的是最后敲进去的字。
            val visible = TextUtils.ellipsize(display, textPaint, maxTextWidth, TextUtils.TruncateAt.START)
            canvas.drawText(visible, 0, visible.length, textLeft, baseline, textPaint)
        }
        // 候选串（输入法还没确定的拼音）加一条下划线：和已上屏文字区分开。
        if (session.composingLength > 0 && width <= maxTextWidth) {
            val composeStart = textLeft + textPaint.measureText(display.substring(0, display.length - session.composingLength))
            canvas.drawLine(
                composeStart,
                baseline + density * 3f,
                textLeft + width,
                baseline + density * 3f,
                caretPaint,
            )
        }
        if (typing && caretVisible && width <= maxTextWidth) {
            val caretX = (textLeft + width + density * 1.5f).coerceAtMost(rowRect.right - density * 8f)
            canvas.drawRect(
                caretX,
                baseline + textPaint.ascent() * 0.85f,
                caretX + density * 1.6f,
                baseline + textPaint.descent() * 0.85f,
                caretPaint,
            )
        }
    }

    /**
     * 结果为空时的提示。
     *
     * 不弹 toast：面板本身就在屏幕中间，旁边一行灰字比一个飘过去的气泡更安静，
     * 也不会盖住用户正要继续敲的输入框。
     */
    private fun drawEmptyHint(canvas: Canvas) {
        val top = itemsClipTop()
        val height = itemRows() * rowHeightPx()
        if (height <= 0f) return
        val baseline = top + height / 2f - (emptyPaint.descent() + emptyPaint.ascent()) / 2f
        canvas.drawText(
            "没有匹配的应用",
            (drawRect.left + drawRect.right) / 2f,
            baseline,
            emptyPaint,
        )
    }

    private fun drawItems(canvas: Canvas) {
        val padding = SideBarGeometry.contentPaddingPx(density, style)
        val rowHeight = rowHeightPx()
        val iconLeft = drawRect.left + padding + density * 8f
        val textLeft = iconLeft + iconSizePx + density * 12f
        // 轨道占掉右边一条，文字要让开，不能钻到字母底下。
        val railRoom = if (railVisible()) railWidthPx() else 0f
        val maxTextWidth =
            (drawRect.right - railRoom - padding - density * 12f - textLeft).coerceAtLeast(1f)
        val count = itemCount()
        if (count <= 0) return
        val first =
            SideBarGeometry.firstVisibleIndex(scrollPx, count, itemRows(), density, style)
        // 预加载一行：滚动偏移落在两行之间时（拖拽/fling 的中间态），内容整体上移，
        // 底部会露出不足一行的空白。把 last 放宽到 first + itemRows，多画出的那一行
        // 会把这段空白顶满，往上拖的时候面板底边就不会再露出一块没内容的白。
        // 超出可视区的部分由下方 clipRect 裁掉，不参与命中判定。
        val last = (first + itemRows()).coerceAtMost(count - 1)

        // 内容裁剪：滚动时首尾半行不会溢到圆角外面。
        val clip =
            canvas.save()
        canvas.clipRect(
            drawRect.left + density * 2f,
            itemsClipTop(),
            drawRect.right - density * 2f,
            itemsClipBottom(),
        )
        for (index in first..last) {
            val entry = entryAt(index) ?: continue
            val top = SideBarGeometry.rowTop(index, itemsTop(), scrollPx, density, style)
            val centerY = top + rowHeight / 2f
            if (index == selectedRow) {
                rowRect.set(
                    drawRect.left + density * 4f,
                    top + density * 3f,
                    drawRect.right - density * 4f,
                    top + rowHeight - density * 3f,
                )
                // 有板子时用实心高亮；板子接近透明时补一圈描边，
                // 否则实心高亮会和背后的内容混在一起，"选中了哪一项"看不出来。
                if (style.panelAlpha >= 0.35f) {
                    canvas.drawRoundRect(rowRect, density * 14f, density * 14f, highlightPaint)
                }
                canvas.drawRoundRect(rowRect, density * 14f, density * 14f, highlightRingPaint)
            }
            val scale = if (index == selectedRow) 1.08f else 1f
            val size = iconSizePx * scale
            val iconTop = centerY - size / 2f
            dstRect.set(iconLeft - (size - iconSizePx) / 2f, iconTop, iconLeft - (size - iconSizePx) / 2f + size, iconTop + size)
            drawIcon(canvas, entry.icon, dstRect)
            val baseline = centerY - (textPaint.descent() + textPaint.ascent()) / 2f
            drawLabel(canvas, entry.label, rangeAt(index), textLeft, baseline, maxTextWidth)
        }
        canvas.restoreToCount(clip)
    }

    /** 搜索态给这一行的高亮区间；列表态没有。 */
    private fun rangeAt(index: Int): IntRange? =
        if (filtered()) searchHits.getOrNull(index)?.range else null

    /**
     * 画一行文字，命中片段用强调色。
     *
     * 只有整行放得下才分段画：放不下时要走 `ellipsize`，而它返回的是另一份字符串，
     * 分段下标就失效了。宁可这一行不高亮，也不能把字画到框外面去。
     */
    private fun drawLabel(
        canvas: Canvas,
        label: String,
        range: IntRange?,
        x: Float,
        baseline: Float,
        maxWidth: Float,
    ) {
        if (range == null || range.isEmpty() || textPaint.measureText(label) > maxWidth) {
            val clipped = TextUtils.ellipsize(label, textPaint, maxWidth, TextUtils.TruncateAt.END)
            canvas.drawText(clipped, 0, clipped.length, x, baseline, textPaint)
            return
        }
        val before = label.substring(0, range.first)
        val hit = label.substring(range.first, range.last + 1)
        val after = label.substring(range.last + 1)
        var cursor = x
        if (before.isNotEmpty()) {
            canvas.drawText(before, cursor, baseline, textPaint)
            cursor += textPaint.measureText(before)
        }
        canvas.drawText(hit, cursor, baseline, accentPaint)
        cursor += textPaint.measureText(hit)
        if (after.isNotEmpty()) canvas.drawText(after, cursor, baseline, textPaint)
    }

    /** 右侧的滚动指示条：只在内容超出一屏时出现，告诉用户下面还有。 */
    private fun drawScrollBar(canvas: Canvas) {
        if (maxScrollPx <= 0f || itemRows() <= 0) return
        val barWidth = density * 2.5f
        val trackTop = itemsClipTop() + density * 4f
        val trackHeight = itemRows() * rowHeightPx() - density * 8f
        if (trackHeight <= 0f) return
        val count = itemCount()
        if (count <= 0) return
        val ratio = itemRows().toFloat() / count
        val thumbHeight = max(trackHeight * ratio, density * 20f)
        val progressRatio = if (maxScrollPx > 0f) scrollPx / maxScrollPx else 0f
        val thumbTop = trackTop + (trackHeight - thumbHeight) * progressRatio
        // 有轨道时滚动条让到轨道外侧，两条细线不叠在一起。
        val inset = if (railVisible()) railWidthPx() else 0f
        val x = drawRect.right - inset - density * 4f - barWidth
        canvas.drawRoundRect(
            x,
            thumbTop,
            x + barWidth,
            thumbTop + thumbHeight,
            barWidth / 2f,
            barWidth / 2f,
            scrollBarPaint,
        )
    }

    // ---- 字母轨道（键盘降级） ----

    private fun railVisible(): Boolean = searching && keyboardUnavailable

    private fun railWidthPx(): Float = density * 16f

    private fun railTop(): Float = itemsClipTop() + density * 4f

    private fun railBottom(): Float = itemsClipBottom() - density * 4f

    private fun isOnRail(x: Float): Boolean = x >= drawRect.right - railWidthPx()

    /**
     * 画 A–Z 轨道。
     *
     * 只把真有应用的字母点亮：一列 26 个格里大半是灰的，用户会以为"这个词没有"，
     * 实际是那个字母下面一个应用都没有。点亮的字母可以按住上下滑动连续切换。
     */
    private fun drawRail(canvas: Canvas) {
        val top = railTop()
        val bottom = railBottom()
        if (bottom <= top) return
        val letters = RAIL_LETTERS
        val slot = (bottom - top) / letters.size
        if (slot <= 0f) return
        val available = railAvailable
        val active = session.letter?.uppercaseChar()
        val x = drawRect.right - railWidthPx() / 2f
        for (index in letters.indices) {
            val letter = letters[index]
            val centerY = top + slot * index + slot / 2f
            val baseline = centerY - (railPaint.descent() + railPaint.ascent()) / 2f
            val enabled = letter in available
            val paint = if (letter == active) railActivePaint else railPaint
            val keep = paint.alpha
            paint.alpha = if (enabled) keep else (keep * 0.32f).toInt()
            canvas.drawText(letter.toString(), x, baseline, paint)
            paint.alpha = keep
        }
    }

    private fun updateRail(y: Float) {
        val top = railTop()
        val bottom = railBottom()
        if (bottom <= top) return
        val letters = RAIL_LETTERS
        val slot = (bottom - top) / letters.size
        val index = ((y - top) / slot).toInt().coerceIn(0, letters.size - 1)
        val letter = letters[index].lowercaseChar()
        if (session.letter == letter) return
        session.setLetter(letter)
        refreshHits()
        debug("HYPEROS_SIDEBAR_SEARCH_LETTER_" + letters[index])
    }

    /**
     * 画一个应用图标，**统一裁成圆角**。
     *
     * 自适应图标（adaptive icon）自带系统给的圆角/圆形遮罩，但 `LauncherApps` 也会
     * 返回一批 legacy 方形 PNG——直接贴上去就是方角，和旁边圆角的图标混在一起很割裂。
     * 这里对每个图标都套一次圆角裁剪：自带遮罩的图标被裁掉的是透明角落（无变化），
     * legacy 方图则被真正削掉四个角。
     *
     * 用裁剪而不是给 Paint 挂 BitmapShader：shader 方案每次都要按目标尺寸算局部矩阵，
     * 每屏七个图标就是七次对象分配；裁剪只需复用同一个 Path。
     */
    private fun drawIcon(canvas: Canvas, bitmap: Bitmap, dst: RectF) {
        if (bitmap.isRecycled) return
        srcRect.set(0, 0, bitmap.width, bitmap.height)
        val radius = min(dst.width(), dst.height()) * ICON_CORNER_RATIO
        iconClipPath.reset()
        iconClipPath.addRoundRect(dst, radius, radius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(iconClipPath)
        canvas.drawBitmap(bitmap, srcRect, dst, iconPaint)
        canvas.restoreToCount(save)
    }

    private companion object {
        /** 图标圆角半径占边长的比例；接近系统 adaptive icon 的观感。 */
        const val ICON_CORNER_RATIO = 0.24f

        /** 宽度动画的容差。 */
        const val WIDTH_EPSILON = 0.001f

        /** 虚拟首行占的行数（固定一行，搜索行与输入框是同一个位置）。 */
        const val HEADER_ROWS = 1

        /** 虚拟首行的行号。 */
        const val HEADER = -1

        /** 搜索态横向展开时长（毫秒）。 */
        const val SEARCH_EXPAND_MS = 160L

        /** 光标闪烁周期。 */
        const val CARET_BLINK_MS = 500L

        /** 一次退格事件最多删几个字。 */
        const val MAX_DELETE_PER_EVENT = 32

        /** 轨道的分组格子。 */
        val RAIL_LETTERS: List<Char> = (('A'..'Z').toList() + '#')
    }
}
