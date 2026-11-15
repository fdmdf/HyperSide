package io.github.fdmdf.hyperside.window

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.gesture.CornerSide
import io.github.fdmdf.hyperside.gesture.SideBarGeometry
import io.github.fdmdf.hyperside.platform.hyperos.HyperOsPrivateFlags
import kotlin.math.abs

/**
 * 屏幕侧边那条常驻的细把手。
 *
 * 它本身就是一个可触摸的窗口（只有 [ModulePreferences.SIDEBAR_HANDLE_TOUCH_WIDTH_DP] 宽），
 * 因此：
 * - 不需要 [android.hardware.input.InputManager] 那条手势监视链路，system 里也不用抢流；
 * - 窗口之外的一切触摸照常落到下层应用，不存在"吃掉半屏"的问题；
 * - 触摸一旦落在把手上，后续 MOVE 即使移出窗口范围仍会继续送到这里，
 *   所以拉出列表、上下滑选都能在同一个窗口里完成。
 *
 * 位置由「屏幕顶边算起的偏移」决定（[layoutParams] 的 fraction），默认放在屏幕上段、
 * 返回手势区之上；
 * 长按把手后上下拖动即可调整，拖动状态由 [setDragging] 驱动视觉反馈。
 *
 * **显示效果**：把手压在任意界面之上——纯白设置页、全黑视频、花色壁纸、灰色表格。
 * 只用一种颜色时总有一半场景彻底看不见（白底白条 / 黑底黑条），所以这里固定画两层：
 * 一道**不透明内核** + 一圈**反色描边**。两者同色系冲突时，反色那一层负责勾轮廓；
 * 背景正好相反时，内核自己就够。这是在没有取色能力（悬浮窗读不到下层像素）的前提下，
 * 唯一能保证"任何背景都看得见"的做法。
 *
 * 不在这块区域内消费触摸时返回 false，让事件继续下发给真正的应用。
 */
@SuppressLint("ViewConstructor")
internal class SideBarHandleView(
    context: Context,
    initialSide: CornerSide,
    private val onTouch: (MotionEvent) -> Boolean,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density * RING_WIDTH_DP
        }
    private val dragPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gripPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density * 1.2f
            strokeCap = Paint.Cap.ROUND
        }
    private var pressed = false
    private var dragging = false
    private var dimAnimator: ValueAnimator? = null

    /**
     * 把手当前贴在哪一侧。
     *
     * 可变是 3.5.27 才有的：只留一侧时，长按后可以把把手横向拖到另一侧，
     * 窗口本身不重建（重建会闪一下），只翻这个值 + 改 `params.x`。
     * 触摸回调也因此**不能捕获构造时的 side**，要现读 [side]。
     */
    private var side: CornerSide = initialSide

    /**
     * 是否处于"脱离边缘"的悬浮态（拖动换边途中）。
     *
     * 悬浮态下把手画在窗口正中，而不是贴着窗口的某一侧——视觉上就是"它被拿起来了"，
     * 落位后再贴回目标边缘。窗口只有 32dp 宽，这个差别很小但足够看出来。
     */
    private var floating = false

    internal fun side(): CornerSide = side

    internal fun setSide(next: CornerSide) {
        if (side == next) return
        side = next
        invalidate()
    }

    internal fun setFloating(value: Boolean) {
        if (floating == value) return
        floating = value
        invalidate()
    }

    /**
     * 被列表接管的程度：0 = 平时，1 = 列表已经完全拉出。
     *
     * 列表窗口的层比把手低（层 11 vs 层 29），拉出后面板会从把手**下面**滑过去。
     * 这层淡出把把手让给列表：列表完全展开时只剩一道很淡的轮廓，不再有
     * "一条竖线压在面板边上"的观感；收回时它又跟着返回，仍然是那只可拉的把手。
     */
    private var revealDim = 0f

    /**
     * 当前是否深色模式。
     *
     * 每次绘制现读，不在构造时定死：这个窗口常驻一整天，用户很可能在我们还挂着的时候
     * 切了深色模式（或者按日落自动切换）。旧的 `val night` 只在构造时算一次，切完主题
     * 把手还是旧配色，浅色壁纸配浅色细条就是"看不见"。
     */
    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // 主题切换时系统不一定给我们重绘，主动补一帧，让新配色立刻生效。
        invalidate()
    }

    /** 长按进入拖动后：把手加粗变长、身后垫一层浅色底，明确告诉用户"现在可以拖"。 */
    fun setDragging(value: Boolean) {
        if (dragging == value) return
        dragging = value
        invalidate()
    }

    fun isDragging(): Boolean = dragging

    /** 列表跟手展开的进度 0–1，用来把把手自身淡下去（见 [revealDim]）。 */
    fun setRevealDim(value: Float) {
        val next = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f
        if (next == revealDim) return
        revealDim = next
        invalidate()
    }

    /**
     * 与面板同节奏地把把手淡入 / 淡出。
     *
     * 面板的开关是"两态 + 190ms"，把手如果瞬间跳到目标浓度，面板还在滑、把手已经没了，
     * 边缘会闪一下。这里用同一个时长走一段减速，两者看起来是一起动的。
     */
    fun animateRevealDim(target: Float, durationMs: Long = DIM_ANIM_MS) {
        val next = if (target.isFinite()) target.coerceIn(0f, 1f) else 0f
        if (abs(next - revealDim) < 0.001f) return
        dimAnimator?.cancel()
        val scale = SystemMotion.durationScale()
        if (!SystemMotion.animationsRunning(scale)) {
            setRevealDim(next)
            return
        }
        dimAnimator =
            ValueAnimator.ofFloat(revealDim, next).apply {
                duration = SystemMotion.scaledMillis(durationMs, scale).coerceAtLeast(1).toLong()
                interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener { setRevealDim(it.animatedValue as Float) }
                start()
            }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val handled = onTouch(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = handled
                if (handled) invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressed = false
                invalidate()
            }
        }
        return handled
    }

    override fun onDraw(canvas: Canvas) {
        val night = isNightMode()
        // 列表展开时整只把手（含反色描边）一起变淡，收回到 20%：不是消失，
        // 而是"让位"——面板边缘还在，用户仍看得出这里能再拉一次。
        val presence = 1f - revealDim * 0.8f
        val barWidth =
            density *
                ModulePreferences.SIDEBAR_HANDLE_BAR_WIDTH_DP *
                when {
                    dragging -> 2.6f
                    pressed -> 1.8f
                    else -> 1f
                }
        val barHeight =
            height *
                when {
                    dragging -> 0.92f
                    pressed -> 0.72f
                    else -> 0.62f
                }
        val top = (height - barHeight) / 2f
        // 2dp 而不是 0：留出的这一指宽正好给反色描边，贴边侧不会被窗口边界裁掉。
        val margin = density * 2f
        val left =
            when {
                // 悬浮（拖动换边中）：画在窗口正中，表示"这只把手已经不贴边了"。
                floating -> (width - barWidth) / 2f
                side == CornerSide.Left -> margin
                else -> width - margin - barWidth
            }
        val right = left + barWidth
        val radius = barWidth / 2f
        val bottom = top + barHeight

        /*
         * 配色永远是"一深一浅"两层：
         * - 深色模式下内核取浅色、描边取深色；
         * - 浅色模式下反过来。
         * 这样白底靠内核、黑底靠描边，谁也不会整条消失。内核保留一点透明度
         * （0.95）是为了让它看起来是浮层而不是贴纸，但已足够挡住背后的内容。
         */
        val coreColor = if (night) 0xE6EDEDF0.toInt() else 0xE61B1B1F.toInt()
        val ringColor = if (night) 0x66000000 else 0x66FFFFFF
        val dragColor = if (night) 0x24FFFFFF else 0x12000000
        val gripColor = if (night) 0x8C000000.toInt() else 0x8CFFFFFF.toInt()

        if (dragging) {
            // 拖动中的底板：比把手外扩一圈，告诉用户"整条窗口都在跟着走"。
            dragPaint.color = dragColor
            canvas.drawRoundRect(
                0f,
                top - density * 10f,
                width.toFloat(),
                bottom + density * 10f,
                radius * 6f,
                radius * 6f,
                dragPaint,
            )
        }

        // 反色描边：与内核同一个矩形，画在中心线上，一半在里一半在外。
        ringPaint.color = ringColor
        ringPaint.alpha = (ringPaint.alpha * presence).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, ringPaint)

        paint.color = coreColor
        paint.alpha = (paint.alpha * presence).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint)

        // 抓握纹：只在变粗之后画得下（3dp 的细条上画三道横线只会糊成一团）。
        if (pressed || dragging) {
            gripPaint.color = gripColor
            gripPaint.alpha = (gripPaint.alpha * presence).toInt().coerceIn(0, 255)
            val tickHalf = barWidth * 0.28f
            val centerX = left + barWidth / 2f
            val centerY = top + barHeight / 2f
            val gap = density * 3.2f
            for (i in -1..1) {
                val y = centerY + gap * i
                canvas.drawLine(centerX - tickHalf, y, centerX + tickHalf, y, gripPaint)
            }
        }
    }

    companion object {
        /** 反色描边的线宽（dp）：细到不喧哗，又足够在纯色背景上勾出边。 */
        const val RING_WIDTH_DP = 1.2f

        /** 把手淡入 / 淡出的时长：与面板那条 190ms 的开关动画同节奏。 */
        const val DIM_ANIM_MS = 190L

        /**
         * 把手窗口参数，**逐字段对齐 HyperOS 原生侧边栏把手**
         * （`com.miui.dock.sidebar.q#f0()` + 模板 `y0()`，取自 OS3.0.307 实物）。
         *
         * 原生那份是这么来的：
         *
         * ```java
         * LayoutParams lp = new LayoutParams();
         * lp.copyFrom(TEMPLATE);                 // format=TRANSLUCENT, flags=328488
         * lp.type = 2026;                        // TYPE_NAVIGATION_BAR_PANEL → 层 29
         * lp.gravity = (left ? LEFT : RIGHT) | TOP;
         * lp.x = 0;                              // 紧贴屏幕边缘，不留缝
         * lp.y = o0();                           // 纵向位置
         * lp.width  = 32dp;                      // sidebar_width_vertical
         * lp.height = 112dp;                     // sidebar_height_vertical
         * N0.d(lp);                              // miuiFlags |= MIUI_FLAG_PENETRATE_WINDOW
         * H.a(lp);                               // setTrustedOverlay()
         * ```
         *
         * 模板 `y0()` 里另有 `layoutInDisplayCutoutMode = ALWAYS`、
         * `extraFlags = 1792`、`flags = 328488`（NOT_FOCUSABLE | NOT_TOUCH_MODAL |
         * LAYOUT_IN_SCREEN | LAYOUT_NO_LIMITS | LAYOUT_INSET_DECOR | WATCH_OUTSIDE_TOUCH）。
         *
         * 三处与"手感"无关、却决定触摸归属的差异，之前全被漏掉：
         *
         * 1. `x = 0`（贴死边缘）是原生的写法，也是 3.5.12 的做法；但**不是**必须。
         *    层号 29 已经保证 WMS 自上而下派发时先命中把手，`x` 只决定那块矩形在哪。
         *    3.5.12 为了让"边缘那一下"必须落在把手上，把 `x` 钉死成 0，代价是设置里的
         *    「贴边距离」彻底失效——用户看到的是"调了没反应"。这一版恢复 `x` 的真实偏移：
         *    贴边距离 0 时与原生完全一致；调大后把手（连同触摸区）整体内缩，
         *    边缘那一条缝重新归 `GestureStub`，这正是该设置本来的语义。
         * 2. `miuiFlags |= 32`（`MIUI_FLAG_PENETRATE_WINDOW`）。WMS 侧只有
         *    `WindowState#getInputMiuiFlags()` 读它，值直接进 `InputWindowInfo`——
         *    这是**唯一作用在输入派发上**的私有位，也是层号之外的第二道闸。
         * 3. `setTrustedOverlay()`（`privateFlags |= 536870912`）。原生每次都设，
         *    不设的 overlay 在 MIUI 里会被降权处理。
         *
         * 横向定位仍用 `TOP | LEFT` + 绝对 x，而不是 `Gravity.END`：`Gravity.apply`
         * 对 RIGHT/END 是 `right = container.right - xAdj`，x 越大越往屏幕里挪，
         * 负值会把手把推出屏幕（右侧把手曾因此整条消失）。START 会跟随布局方向，
         * RTL 下等价于 RIGHT，同一个坑会再踩一次。
         */
        fun layoutParams(
            context: Context,
            type: Int,
            side: CornerSide,
            fraction: Float = ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION,
            heightDp: Int = ModulePreferences.SIDEBAR_HANDLE_HEIGHT_DP,
            edgeOffsetDp: Int = ModulePreferences.DEFAULT_SIDEBAR_EDGE_OFFSET_DP,
        ): WindowManager.LayoutParams {
            val metrics = context.resources.displayMetrics
            val density = metrics.density
            val width =
                (density * ModulePreferences.SIDEBAR_HANDLE_TOUCH_WIDTH_DP).toInt().coerceAtLeast(1)
            val height =
                (density * heightDp.coerceAtLeast(1)).toInt().coerceAtLeast(1)
            val offsetPx =
                (density * ModulePreferences.coerceSidebarEdgeOffsetDp(edgeOffsetDp)).toInt()
            return WindowManager.LayoutParams(
                width,
                height,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x =
                    SideBarGeometry.handleLeftPx(
                        screenWidthPx = metrics.widthPixels,
                        handleWidthPx = width,
                        edgeOffsetPx = offsetPx,
                        atLeft = side == CornerSide.Left,
                    )
                y = topPxFor(fraction, metrics.heightPixels, height)
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                // 原生模板 `y0()` 没有调 setFitInsetsTypes：那会额外置上
                // PRIVATE_FLAG_FIT_INSETS_CONTROLLED(268435456)，而原生窗口没有这一位。
                // 这里一个字段都不多加，避免再次出现"看着一样、实际差一位"。
                title = HANDLE_WINDOW_TITLE
                HyperOsPrivateFlags.alignHandle(this)
            }
        }

        /**
         * 窗口标题。原生用业务名（`FloatAssistantView` 等），我们用固定值：
         * WMS 里同标题不会合并窗口，但要能一眼认出来。
         */
        const val HANDLE_WINDOW_TITLE = "HyperSideSideBarHandle"

        /** 把手可移动的纵向行程（像素）。 */
        fun travelPx(context: Context, handleHeightPx: Int): Float {
            val screenHeight = context.resources.displayMetrics.heightPixels.toFloat()
            return (screenHeight - handleHeightPx).coerceAtLeast(1f)
        }

        /** 相对位置换算成窗口偏移，并夹在屏幕内。 */
        fun topPxFor(fraction: Float, screenHeightPx: Int, handleHeightPx: Int): Int {
            val travel = (screenHeightPx - handleHeightPx).coerceAtLeast(1).toFloat()
            return (fraction.coerceIn(0f, 1f) * travel).toInt()
        }

        /** 窗口偏移换算回相对位置，写盘用的就是它。 */
        fun fractionFor(topPx: Float, screenHeightPx: Int, handleHeightPx: Int): Float {
            val travel = (screenHeightPx - handleHeightPx).coerceAtLeast(1).toFloat()
            return (topPx / travel).coerceIn(0f, 1f)
        }
    }
}
