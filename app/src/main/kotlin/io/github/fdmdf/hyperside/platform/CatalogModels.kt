package io.github.fdmdf.hyperside.platform

import android.graphics.Bitmap
import io.github.fdmdf.hyperside.config.ModuleSettingsSnapshot
import io.github.fdmdf.hyperside.config.PinnedTarget

/**
 * 扇形里的一格。与 ROM 无关：图标已经烤成 Bitmap，绘制层不再碰 Drawable。
 *
 * 从 ColorOS 平台层上移到这里，HyperOS 目录与小窗流程共用同一份契约。
 */
internal data class RadialEntry(
    val target: PinnedTarget,
    val label: String,
    val icon: Bitmap,
    val badge: Bitmap? = null,
    val badgeLeftOffsetFraction: Float = 0f,
)

/**
 * 扇形、侧边条与「更多」面板的目录快照。
 *
 * [radialApps] 是扇形要显示的条目（最多 6 个，第 7 格留给「更多」）；
 * [sidebarApps] 是侧边条的条目（置顶项在前，其余按使用频率，上限 300 项）；
 * [panelApps] 是「更多」面板的全部应用，由 LauncherApps 枚举、按名称排序。
 * 面板由模块自己绘制，不再依赖 ColorOS 智能侧边栏，因此这份列表必须一次算全。
 *
 * [builtAtMs] 是构建时刻（`uptimeMillis`）。使用频率会随时间变化，快照不能一直用下去：
 * 侧边条下次打开时若发现它已经太旧，会顺手重算一次（见 `USAGE_RANK_TTL_MS`）。
 */
internal data class AppCatalogSnapshot(
    val radialApps: List<RadialEntry> = emptyList(),
    val sidebarApps: List<RadialEntry> = emptyList(),
    val panelApps: List<RadialEntry> = emptyList(),
    val settings: ModuleSettingsSnapshot = ModuleSettingsSnapshot(),
    val builtAtMs: Long = 0L,
) {
    /**
     * 目录是否需要重算：比对会改变条目内容或顺序的项。
     *
     * 排序方式也算——关掉「按使用频率排序」之后顺序应当立刻变成名称序，
     * 只比置顶项的话要等下次冷启动才生效。
     */
    fun matches(settings: ModuleSettingsSnapshot): Boolean =
        this.settings.pinsSaved == settings.pinsSaved &&
            this.settings.pinnedTargets == settings.pinnedTargets &&
            this.settings.sidebarUsageSort == settings.sidebarUsageSort
}
