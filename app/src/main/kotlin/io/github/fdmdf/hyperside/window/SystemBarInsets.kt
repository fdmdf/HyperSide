package io.github.fdmdf.hyperside.window

import android.content.Context
import android.content.res.Resources
import io.github.fdmdf.hyperside.gesture.SideBarInsets

/**
 * 读出状态栏 / 导航条占掉的高度，供列表避开它们。
 *
 * 模块跑在 `system_server` 里，没有 Activity、也没有一个"我的窗口"可以问 insets，
 * `WindowMetrics` 在 system 上下文中取到的 display 未必是当前焦点屏。所以这里走
 * 最朴素但最稳的一条：系统的 `dimen` 资源。
 *
 * 三个来源依次降级，任何一步失败都退回 0（等于旧行为，不会把列表挤到屏幕中间）：
 *
 * 1. `status_bar_height` / `navigation_bar_height`（含横屏变体）。
 * 2. 读不到 dimen 时，用固定的 24dp 状态栏估算——总比让第 1 行压在时钟下面好。
 * 3. 手势导航（系统把导航条高度报成 0 或很小）时不做额外内缩。
 */
internal object SystemBarInsets {
    /** 读不到 `status_bar_height` 时的估値（dp）。 */
    private const val FALLBACK_STATUS_BAR_DP = 24f

    fun of(context: Context): SideBarInsets {
        val resources = context.resources
        val density = resources.displayMetrics.density
        val landscape =
            resources.configuration.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val top = statusBarHeightPx(resources, density, landscape)
        val bottom = navigationBarHeightPx(resources, density, landscape)
        return SideBarInsets(top = top, bottom = bottom).sanitized()
    }

    /**
     * 状态栏高度。
     *
     * 全屏应用（视频、游戏）里状态栏是收起的，这时列表其实可以用那块区域；
     * 但判断"当前是否沉浸"需要问 WMS，代价远大于收益。统一按"状态栏存在"处理，
     * 用户在沉浸场景只会看到列表整体低 24dp，不会看到点不到的行。
     */
    private fun statusBarHeightPx(resources: Resources, density: Float, landscape: Boolean): Float {
        val candidates =
            if (landscape) {
                listOf("status_bar_height_landscape", "status_bar_height")
            } else {
                listOf("status_bar_height")
            }
        for (name in candidates) {
            val value = dimensionPx(resources, name, "dimen", "android")
            if (value > 0f) return value
        }
        return density * FALLBACK_STATUS_BAR_DP
    }

    /**
     * 导航条高度：手势导航下系统通常报 0（或只剩一条很窄的指示条），
     * 三键导航则是一个实心条。两种都直接用系统给的值。
     */
    private fun navigationBarHeightPx(
        resources: Resources,
        density: Float,
        landscape: Boolean,
    ): Float {
        val candidates =
            if (landscape) {
                listOf("navigation_bar_height_landscape", "navigation_bar_height")
            } else {
                listOf("navigation_bar_height")
            }
        for (name in candidates) {
            val value = dimensionPx(resources, name, "dimen", "android")
            if (value > 0f) return value
        }
        return 0f
    }

    private fun dimensionPx(
        resources: Resources,
        name: String,
        defType: String,
        defPackage: String,
    ): Float =
        runCatching {
            val id = resources.getIdentifier(name, defType, defPackage)
            if (id == 0) 0f else resources.getDimensionPixelSize(id).toFloat()
        }.getOrDefault(0f)
}
