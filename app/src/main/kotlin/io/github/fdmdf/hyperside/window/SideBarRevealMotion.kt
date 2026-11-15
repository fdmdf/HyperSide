package io.github.fdmdf.hyperside.window

import kotlin.math.abs

/**
 * 侧边条「开 / 关」的判定与位移算式。
 *
 * **3.5.23 起完全按 HyperOS 原生侧边栏重写**。原生那一套的源码链路（`MIUISecurityCenter`
 * / `OS3.0.307.0.WNCCNXM`，`com.miui.dock.sidebar`）是这样的：
 *
 * ```java
 * // h#onTouch, ACTION_MOVE
 * float dx = rawX - downX;                 // 从按下点起算的**累计**位移
 * h.k(dx);                                 // → a#i(view, dx)
 *
 * // a#i
 * boolean toPanel = a.e(view, dx);         // 目标态
 * if (a.g != toPanel) {                    // a.g = 当前目标态
 *     a.k(view, toPanel, translateX, scale, null);   // 整段 morph，190ms 级
 * }
 * a.g = toPanel;
 *
 * // a#e —— 唯一的判定式
 * Math.abs(dx / view.n(R.dimen.sidebar_line_anim_threshold)) > 0.5f;
 * ```
 *
 * `sidebar_line_anim_threshold = 66dp`，所以那条线是 **33dp**。
 *
 * 三个必须照抄的性质：
 *
 * 1. **只有一条线，双向**。越过 33dp 就展开，落回 33dp 以内就收回，
 *    两者共用同一个阈值 —— 没有"已经开了就锁定"的概念。
 * 2. **判定发生在 MOVE 里，逐帧重算**。用的是累计位移而不是增量，所以手指往回拉会让
 *    |dx| 变小、目标态翻回"关"，面板**不用等抬手**就开始收回。
 * 3. **速度完全不参与**。原生的 `VelocityTracker` 只喂给 `translateX`/`scale` 的
 *    缓动，开关方向从来不看速度。这也解释了为什么"甩得再快也不会缩回去"——
 *    因为压根没有"甩"这个判据可以出错，更没有"拉到 92% 才留下"这种要求。
 *
 * 竖屏下原生连"跟手预演"都没有：`a#i` 里那段 `translateX`/`scale` 只在
 * `M1.M(context)`（横屏 / 平板）分支里调 `a#j`，竖屏一律不画。所以 33dp 之前屏幕上是
 * 完全静止的，越过那一刻整条弹出。这里一致。
 *
 * 全部是纯函数，不碰 Android API，边界由 `SideBarRevealMotionTest` 钉住。
 */
internal object SideBarRevealMotion {
    /**
     * 判定线（dp）。
     *
     * 直接取自原生：`sidebar_line_anim_threshold = 66dp`，判定是它的 `0.5` 倍。
     */
    const val NATIVE_THRESHOLD_DP = 33f

    /**
     * 越过判定线后整段弹出 / 收回的时长（毫秒）。
     *
     * 原生走 miuix folme，`AnimConfig.setEase(-2, {0.9, 0.34})` 这一类参数，
     * 视频逐帧量得 0.17–0.21s。取同一量级的中值，手感与原生对齐。
     */
    const val NATIVE_ANIM_MS = 190L

    /**
     * 面板是否应该处于展开态。
     *
     * 语义等同原生 `a#e`：只问"当前累计位移有没有越过 33dp"，不问方向、不问速度、
     * 不问历史。同一个手势里可以反复翻转 —— 这正是"不松手往回拉也会关"的来源。
     *
     * @param inwardPx 从按下点起算的内拖距离（像素，向内为正；向外为负，取绝对值）。
     */
    fun panelOpenReached(
        inwardPx: Float,
        density: Float,
        thresholdDp: Float = NATIVE_THRESHOLD_DP,
    ): Boolean {
        if (!inwardPx.isFinite()) return false
        val d = if (density.isFinite() && density > 0f) density else 1f
        val threshold =
            if (thresholdDp.isFinite() && thresholdDp > 0f) thresholdDp else NATIVE_THRESHOLD_DP
        return abs(inwardPx) >= d * threshold
    }

    /**
     * 面板横向偏移（像素）：进度 0 时整条藏在屏幕外，1 时就是最终位置。
     *
     * 藏起来的距离是「列表宽 + 它离屏幕边缘的空隙」而不是固定 20dp——只有这样才能让
     * 最后一段滑动看起来是"整条滑进来"，而不是"从边缘挤出来"。
     *
     * @param insetPx 面板离触发那一侧屏幕边缘的距离。
     */
    fun slidePx(progress: Float, panelWidthPx: Float, insetPx: Float, atLeft: Boolean): Float {
        val value = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        val width = if (panelWidthPx.isFinite()) panelWidthPx.coerceAtLeast(0f) else 0f
        val inset = if (insetPx.isFinite()) insetPx.coerceAtLeast(0f) else 0f
        val hidden = (width + inset) * (1f - value)
        return if (atLeft) -hidden else hidden
    }

    /** 是否已经在最终位置（差一个像素以内都算）。 */
    fun isFullyOpen(progress: Float): Boolean =
        progress.isFinite() && progress >= 1f - FULL_OPEN_EPSILON

    /** 进度差小于它就当作"已经完全展开/收起"，不再补一段几乎看不见的动画。 */
    const val FULL_OPEN_EPSILON = 0.001f
}
