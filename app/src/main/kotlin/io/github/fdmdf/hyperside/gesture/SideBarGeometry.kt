package io.github.fdmdf.hyperside.gesture

import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.config.ModuleSettingsSnapshot
import kotlin.math.floor
import kotlin.math.min

/**
 * 侧边条的可调几何。
 *
 * 行高、列表宽度、贴边距离、一屏行数都做成了设置项，绘制层与手势状态机必须用同一份取值，
 * 否则用户调了行高之后，高亮行和真正启动的应用就会错位。这里把七项参数收成一个值对象，
 * 由 [SideBarStyle.of] 从设置快照生成，再传给 [SideBarGeometry] 的每个算式。
 */
internal data class SideBarStyle(
    val rowHeightDp: Float = ModulePreferences.SIDEBAR_ROW_HEIGHT_DP,
    val panelWidthDp: Float = ModulePreferences.SIDEBAR_PANEL_WIDTH_DP,
    val panelPaddingDp: Float = ModulePreferences.SIDEBAR_PANEL_PADDING_DP,
    val panelMarginDp: Float = ModulePreferences.SIDEBAR_PANEL_MARGIN_DP,
    /** 把手与列表离屏幕边缘的内缩；0 = 紧贴边缘。 */
    val edgeOffsetDp: Float = ModulePreferences.DEFAULT_SIDEBAR_EDGE_OFFSET_DP.toFloat(),
    val maxVisibleRows: Int = ModulePreferences.SIDEBAR_MAX_VISIBLE_ROWS,
    /** 面板背景不透明度 0–1；0 时只画图标与文字。 */
    val panelAlpha: Float = ModulePreferences.SIDEBAR_PANEL_ALPHA / 100f,
    /** 整条侧边栏（图标 + 文字 + 面板）的不透明度 0–1。 */
    val contentAlpha: Float = ModulePreferences.SIDEBAR_CONTENT_ALPHA / 100f,
    /** 抬手保护（毫秒）：拉出后短于它就抬手不启动；0 = 关闭。 */
    val settleMs: Int = ModulePreferences.SIDEBAR_SETTLE_MS,
) {
    companion object {
        fun of(settings: ModuleSettingsSnapshot): SideBarStyle =
            SideBarStyle(
                rowHeightDp =
                    ModulePreferences
                        .coerceSidebarRowHeightDp(settings.sidebarRowHeightDp)
                        .toFloat(),
                panelWidthDp =
                    ModulePreferences
                        .coerceSidebarPanelWidthDp(settings.sidebarPanelWidthDp)
                        .toFloat(),
                edgeOffsetDp = settings.sidebarEdgeOffsetDp.toFloat(),
                maxVisibleRows =
                    ModulePreferences.coerceSidebarMaxVisibleRows(settings.sidebarMaxVisibleRows),
                panelAlpha =
                    ModulePreferences.coerceSidebarPanelAlpha(settings.sidebarPanelAlpha) / 100f,
                contentAlpha =
                    ModulePreferences.coerceSidebarContentAlpha(settings.sidebarContentAlpha) /
                        100f,
                settleMs = ModulePreferences.coerceSidebarSettleMs(settings.sidebarSettleMs),
            )
    }
}

/**
 * 系统占位在屏幕坐标系里的厚度（像素）。
 *
 * 列表窗口是全屏的（`MATCH_PARENT` + `LAYOUT_IN_SCREEN` + `LAYOUT_NO_LIMITS`），
 * 所以屏幕坐标里也包含了状态栏、导航条那几条被系统占掉的区域。把列表贴到 y=8dp
 * 的画布上，前两行就会压在状态栏底下——看得见、点不到。横屏/刘海机型的左右同理。
 *
 * 这几个值由 `SystemBarInsets` 从系统资源读出来；读不到时是 0，这不改变旧行为。
 */
internal data class SideBarInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
) {
    /** 非有限值、负值一律按 0 处理，避免把 NaN 带进 `coerceIn` 抛出异常。 */
    fun sanitized(): SideBarInsets =
        SideBarInsets(
            left = sanitize(left),
            top = sanitize(top),
            right = sanitize(right),
            bottom = sanitize(bottom),
        )

    private fun sanitize(value: Float): Float =
        if (value.isFinite()) value.coerceAtLeast(0f) else 0f

    companion object {
        val None = SideBarInsets()
    }
}

/**
 * 侧边条竖排列表的几何。
 *
 * 状态机与绘制层必须用同一套算式：手指 Y 落在第几行，是按列表实际位置算的，
 * 不是按"滑了多少像素"猜的。若两边各写一份，列表贴到屏幕上下边被夹住之后，
 * 高亮行和真正选中的应用就会错位。
 *
 * 这一版多了滚动：条目可能比一屏（[SideBarStyle.maxVisibleRows] 行）多，
 * 于是"第几行"必须同时考虑列表顶边与滚动偏移。带 [strict] 的判定用于提交：
 * 手指不在内容区（列表外、内边距上、两行之间露出的一角）时返回 null，
 * 上层据此放弃启动——这正是"触点不在应用上就不要打开"的落点。
 */
internal object SideBarGeometry {
    fun rowHeightPx(density: Float, style: SideBarStyle = SideBarStyle()): Float =
        safeDensity(density) * style.rowHeightDp

    fun contentPaddingPx(density: Float, style: SideBarStyle = SideBarStyle()): Float =
        safeDensity(density) * style.panelPaddingDp

    fun panelMarginPx(density: Float, style: SideBarStyle = SideBarStyle()): Float =
        safeDensity(density) * style.panelMarginDp

    /** 贴边距离换算成像素：把手窗口的 x 偏移与列表的左右内缩共用它。 */
    fun edgeOffsetPx(density: Float, style: SideBarStyle = SideBarStyle()): Float =
        safeDensity(density) * style.edgeOffsetDp.coerceAtLeast(0f)

    /** 把手窗口宽度（像素）：可触摸区，比可见细条宽得多。 */
    fun handleWidthPx(density: Float): Float =
        safeDensity(density) * ModulePreferences.SIDEBAR_HANDLE_TOUCH_WIDTH_DP

    /**
     * 把手窗口左上角的横坐标（像素，从屏幕左边缘算起）。
     *
     * 两侧一律按"离屏幕左边缘多远"算绝对位置，**不用** `Gravity.RIGHT` + 负 x 的写法：
     * `Gravity.apply` 对 RIGHT 引力是 `right = container.right - xAdj`，也就是 x 越大越往
     * 屏幕里挪，负值反而是往屏幕外推。旧代码给右侧传了 `x = -offset`，贴边距离一旦不是 0
     * （32dp 宽的窗口，位移超过约 14dp 就把那条 3dp 的可见细条挤出屏幕），右侧把手就整个
     * 消失了，左侧因为 `x = +offset` 恰好是往内，所以看着正常。
     *
     * 结果统一夹在 [0, 屏幕宽 - 窗口宽]，任何设置下都保证把手至少有一部分留在屏幕内。
     */
    fun handleLeftPx(
        screenWidthPx: Int,
        handleWidthPx: Int,
        edgeOffsetPx: Int,
        atLeft: Boolean,
    ): Int {
        val width = handleWidthPx.coerceAtLeast(1)
        val maxLeft = (screenWidthPx - width).coerceAtLeast(0)
        // 贴边距离本身也不能超过行程，否则右把手会算出负数。
        val offset = edgeOffsetPx.coerceIn(0, maxLeft)
        return if (atLeft) offset else (maxLeft - offset).coerceIn(0, maxLeft)
    }

    /**
     * 返回手势条可触摸区的顶边（像素）：`0.4 × 屏高 − 25dp`。
     *
     * `GestureStubView#updateTouchRegion()` 把 `mGestureTouchHeight` 设成屏高的 60%，
     * 再减掉底部 25dp 的导航条，于是可触摸矩形从这条线一直到底部。
     */
    fun gestureZoneTopPx(screenHeightPx: Int, density: Float): Float =
        screenHeightPx * GESTURE_ZONE_TOP_RATIO - safeDensity(density) * GESTURE_ZONE_INSET_DP

    /**
     * 让**整个把手窗口**停在返回手势区之上时，位置比例的上限。
     *
     * 只有窗口类型被系统降级（拿不到层 29）时才用得上：[windowHeightPx] 必须完全
     * 落在 [gestureZoneTopPx] 之上，所以 `top + height ≤ gestureTop`。
     */
    fun maxFractionAboveGestureZone(
        screenHeightPx: Int,
        density: Float,
        windowHeightPx: Int,
    ): Float {
        val travel = (screenHeightPx - windowHeightPx).coerceAtLeast(1).toFloat()
        val top = gestureZoneTopPx(screenHeightPx, density) - windowHeightPx
        return (top / travel).coerceIn(0f, 1f)
    }

    /** 列表宽度。 */
    fun panelWidthPx(density: Float, style: SideBarStyle = SideBarStyle()): Float =
        safeDensity(density) * style.panelWidthDp

    /**
     * 搜索态的面板宽度。
     *
     * 输入框要放宽一点才装得下一串拼音加提示文字，但也不能一味变宽：
     * 两头都设了上限，取 `min(面板宽 × 1.5, 屏宽 × 62%)`。
     *
     * - 跟「面板宽度」设置联动：用户把列表调窄，搜索态同比例收窄，不会突然变成一个巨框；
     * - 1.5 倍：148dp 的默认面板 → 222dp，恰好放得下一行 `搜索应用` 加放大镜；
     * - 62% 屏宽：再宽就会盖掉大半个屏幕，搜索是辅助动作，不该霸屏；
     * - 最后 `coerceAtLeast(列表宽)`：屏宽很窄的极端情况下也不会比列表更窄。
     */
    fun searchPanelWidthPx(
        density: Float,
        style: SideBarStyle = SideBarStyle(),
        displayWidth: Float,
    ): Float {
        val base = panelWidthPx(density, style)
        if (!displayWidth.isFinite() || displayWidth <= 0f) return base
        val limit = displayWidth * SEARCH_PANEL_WIDTH_RATIO
        return min(base * SEARCH_PANEL_WIDTH_FACTOR, limit).coerceAtLeast(base)
    }

    /** 一屏显示几行：受屏幕可用高度与行数上限双重约束。 */
    fun visibleRows(
        itemCount: Int,
        displayHeight: Float,
        density: Float,
        style: SideBarStyle = SideBarStyle(),
        insets: SideBarInsets = SideBarInsets.None,
    ): Int {
        if (itemCount <= 0) return 0
        val d = safeDensity(density)
        val bars = insets.sanitized()
        val usable =
            displayHeight - bars.top - bars.bottom -
                2f * panelMarginPx(d, style) - 2f * contentPaddingPx(d, style)
        val byScreen =
            if (!usable.isFinite() || usable <= 0f) {
                1
            } else {
                floor(usable / rowHeightPx(d, style)).toInt().coerceAtLeast(1)
            }
        return min(itemCount, min(byScreen, style.maxVisibleRows))
    }

    fun panelHeightPx(
        visibleRows: Int,
        density: Float,
        style: SideBarStyle = SideBarStyle(),
    ): Float {
        if (visibleRows <= 0) return 0f
        return 2f * contentPaddingPx(density, style) + visibleRows * rowHeightPx(density, style)
    }

    /**
     * 列表顶边：以手势起点为中心，整体夹在**可用区**内。
     *
     * 可用区 = 屏幕减去状态栏与导航条。以前只夹屏幕边缘，所以从屏幕上方 1/4 处拉出时，
     * 列表顶边会停在 8dp，前一两行正好被状态栏盖住——看得见却点不到，用户只会觉得
     * "点了没反应"。（刘海屏、挖孔屏上更明显。）
     */
    fun panelTop(
        anchorY: Float,
        panelHeight: Float,
        displayHeight: Float,
        density: Float,
        style: SideBarStyle = SideBarStyle(),
        insets: SideBarInsets = SideBarInsets.None,
    ): Float {
        if (panelHeight <= 0f) return 0f
        val bars = insets.sanitized()
        val margin = panelMarginPx(density, style)
        val minTop = margin + bars.top
        val maxTop =
            (displayHeight - bars.bottom - margin - panelHeight)
                .coerceAtLeast(minTop)
        val desired = if (anchorY.isFinite()) anchorY - panelHeight / 2f else minTop
        return desired.coerceAtLeast(minTop).coerceAtMost(maxTop)
    }

    /**
     * 列表左边：贴着触发那一侧，并躲开横屏/刘海机型的侧边占位。
     *
     * 与把手一样按"离屏幕左边缘多远"算绝对坐标，不用 `Gravity.END` + 负偏移——
     * 那套写法在右侧会把面板推出屏幕（见 [handleLeftPx]）。
     */
    fun panelLeft(
        atLeft: Boolean,
        displayWidth: Float,
        panelWidth: Float,
        density: Float,
        style: SideBarStyle = SideBarStyle(),
        insets: SideBarInsets = SideBarInsets.None,
    ): Float {
        val bars = insets.sanitized()
        val inset = panelMarginPx(density, style) + edgeOffsetPx(density, style)
        return if (atLeft) {
            (inset + bars.left).coerceAtMost((displayWidth - panelWidth).coerceAtLeast(0f))
        } else {
            (displayWidth - inset - panelWidth - bars.right)
                .coerceAtLeast(bars.left)
        }
    }

    /** 可滚动的总距离；条目不足一屏时为 0。 */
    fun maxScrollPx(
        itemCount: Int,
        visibleRows: Int,
        density: Float,
        style: SideBarStyle = SideBarStyle(),
    ): Float {
        val hidden = itemCount - visibleRows
        return if (hidden <= 0) 0f else hidden * rowHeightPx(density, style)
    }

    /**
     * 列表展开时的初始滚动位置：让手指起点附近那几行出现在可视区中间。
     *
     * 起手点常常贴近屏幕边缘，若总是从第 1 行开始，拉出来的列表和手指位置对不上，
     * 用户得先盲拖一段才找到高亮行。
     */
    fun initialScrollPx(
        anchorY: Float,
        panelTop: Float,
        itemCount: Int,
        visibleRows: Int,
        density: Float,
        style: SideBarStyle = SideBarStyle(),
    ): Float {
        if (itemCount <= visibleRows || visibleRows <= 0) return 0f
        val d = safeDensity(density)
        val rowHeight = rowHeightPx(d, style)
        val raw = floor((anchorY - panelTop - contentPaddingPx(d, style)) / rowHeight).toInt()
        val index = raw.coerceIn(0, itemCount - 1)
        val first = (index - visibleRows / 2).coerceAtLeast(0)
        val maxScroll = maxScrollPx(itemCount, visibleRows, d, style)
        return (first * rowHeight).coerceIn(0f, maxScroll)
    }

    /**
     * 手指 Y 落在第几行。
     *
     * [strict] 为 true 时只认真正压在某一行的内容区：越过内容上下边界、
     * 落在列表外的空白里都算"没选中"，返回 null。
     */
    fun rowIndexAt(
        y: Float,
        panelTop: Float,
        itemCount: Int,
        visibleRows: Int,
        scrollPx: Float,
        density: Float,
        strict: Boolean = false,
        style: SideBarStyle = SideBarStyle(),
    ): Int? {
        if (itemCount <= 0 || visibleRows <= 0) return null
        val d = safeDensity(density)
        val rowHeight = rowHeightPx(d, style)
        if (rowHeight <= 0f) return null
        val contentTop = panelTop + contentPaddingPx(d, style)
        val contentBottom = contentTop + visibleRows * rowHeight
        if (strict && (y < contentTop || y >= contentBottom)) return null
        val offset = (y - contentTop + scrollPx) / rowHeight
        val raw = floor(offset).toInt()
        if (strict) {
            val first = firstVisibleIndex(scrollPx, itemCount, visibleRows, d, style)
            val last = (first + visibleRows - 1).coerceAtMost(itemCount - 1)
            return raw.coerceIn(first, last)
        }
        return raw.coerceIn(0, itemCount - 1)
    }

    /** 当前第一行是哪一条（滚动偏移按行取整）。 */
    fun firstVisibleIndex(
        scrollPx: Float,
        itemCount: Int,
        visibleRows: Int,
        density: Float,
        style: SideBarStyle = SideBarStyle(),
    ): Int {
        val rowHeight = rowHeightPx(density, style)
        if (rowHeight <= 0f) return 0
        val maxFirst = (itemCount - visibleRows).coerceAtLeast(0)
        return floor(scrollPx / rowHeight).toInt().coerceIn(0, maxFirst)
    }

    /** 第 [index] 行的顶边；已计入滚动偏移，供绘制使用。 */
    fun rowTop(
        index: Int,
        panelTop: Float,
        scrollPx: Float,
        density: Float,
        style: SideBarStyle = SideBarStyle(),
    ): Float {
        val d = safeDensity(density)
        return panelTop + contentPaddingPx(d, style) + index * rowHeightPx(d, style) - scrollPx
    }

    /**
     * 列表是否已经"展开到位"——决定松手是启动还是留屏。
     *
     * 列表没有进入动画，画出即到位，所以这里只剩一条时间窗：拉出后短于
     * [settleMs] 就抬手，算"蹭一下"，只留屏；超过它才认为用户看清了列表。
     * [settleMs] 为 0 表示关掉抬手保护，一画出就允许启动。
     */
    fun isSettled(elapsedMs: Long, settleMs: Int): Boolean =
        elapsedMs >= settleMs.coerceAtLeast(0)

    /**
     * 整条侧边栏的最终不透明度：**只由设置决定**。
     *
     * [fade] 只为极少数需要整体淡出的场合留一个乘数（1 = 完整显示）。呼出过程不参与——
     * 早先这里是 `呼出动画进度 × 设置值`，于是"手指还按着"是一个固定偏淡的值，
     * 松手后窗口重新布局才补回设置值，用户看到的就是松手瞬间整条跳一下。
     * 现在透明度在任何时刻都等于设置页里那两个滑条；呼出与收回只改位置
     * （见 [io.github.fdmdf.hyperside.window.SideBarRevealMotion]）。
     */
    fun contentTint(contentAlpha: Float, fade: Float = 1f): Float =
        contentAlpha.coerceIn(0f, 1f) * fade.coerceIn(0f, 1f)

    private fun safeDensity(density: Float): Float =
        density.takeIf { it.isFinite() && it > 0f } ?: 1f

    /**
     * 返回手势条触摸区在屏高的 40% 处开始（`GestureStubView` 的
     * `mGestureTouchHeight = 屏高 × 0.6`，再减掉底部 25dp 的导航条）。
     */
    private const val GESTURE_ZONE_TOP_RATIO = 0.4f
    private const val GESTURE_ZONE_INSET_DP = 25f

    /** 搜索态宽度 = 列表宽 × 1.5，且不超过屏宽的 62%（见 [searchPanelWidthPx]）。 */
    private const val SEARCH_PANEL_WIDTH_FACTOR = 1.5f
    private const val SEARCH_PANEL_WIDTH_RATIO = 0.62f
}
