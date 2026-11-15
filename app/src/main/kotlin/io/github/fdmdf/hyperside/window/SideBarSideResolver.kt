package io.github.fdmdf.hyperside.window

import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.config.SideBarSides
import io.github.fdmdf.hyperside.gesture.CornerSide

/**
 * 侧边条"落在哪一侧"的纯逻辑：本地覆盖怎么解析、松手落哪边、x 怎么夹。
 *
 * 为什么需要"覆盖"这一层：把手可以被拖动换边，但**模块配置只有设置应用写得进去**
 * （hook 进程拿到的远端偏好是只读的），所以拖动结果只能落在 system_server 自己的文件里，
 * 再叠在配置之上生效——和把手纵向位置完全同一套理由，见 [SideBarHandlePositionStore]。
 *
 * 解析规则只有四条，任何一条都不会让"用户在设置页改了却毫无反应"：
 *
 * | 条件 | 结果 |
 * |---|---|
 * | 没有覆盖 | 用配置 |
 * | 配置与覆盖时记下的基准不同（用户在设置页改过） | 用配置，覆盖作废 |
 * | 配置恰好等于覆盖（设置页已经跟上了） | 用覆盖，覆盖作废（此时它是冗余的） |
 * | 其余 | 用覆盖 |
 *
 * 三条清空路径合起来保证了：覆盖只在"用户亲手拖过、且配置没再表态"的窗口里存在。
 */
internal object SideBarSideResolver {
    /** 解析结果。[keepOverride] 为 false 时调用方应把本地覆盖清掉。 */
    data class Resolution(val sides: SideBarSides, val keepOverride: Boolean)

    fun resolve(
        configured: SideBarSides,
        override: SideBarSides?,
        base: SideBarSides?,
    ): Resolution {
        if (override == null || override == SideBarSides.Both) {
            return Resolution(configured, keepOverride = false)
        }
        if (base != null && configured != base) {
            return Resolution(configured, keepOverride = false)
        }
        if (configured == override) {
            return Resolution(configured, keepOverride = false)
        }
        return Resolution(override, keepOverride = true)
    }

    /** 只留一侧时返回那一侧；两侧都留返回 null（此时禁止横向换边）。 */
    fun singleSide(sides: SideBarSides): CornerSide? =
        when (sides) {
            SideBarSides.Left -> CornerSide.Left
            SideBarSides.Right -> CornerSide.Right
            SideBarSides.Both -> null
        }

    /**
     * 松手后落在哪一侧：看把手窗口**中心**在屏幕中线的哪一边。
     *
     * 用中心而不是左右边界：窗口宽 32dp，左右边界给的答案会差 32dp，
     * 贴边时两种算法一致，拖到中间才分岔——而那时候用户看的就是整只把手在哪半边。
     */
    fun snapSide(handleLeftPx: Int, handleWidthPx: Int, screenWidthPx: Int): CornerSide {
        val center = handleLeftPx + handleWidthPx / 2f
        return if (center <= screenWidthPx / 2f) CornerSide.Left else CornerSide.Right
    }

    /** 拖动中的横坐标夹取：把手窗口必须至少有一半留在屏幕内。 */
    fun clampHandleLeft(desiredPx: Int, screenWidthPx: Int, handleWidthPx: Int): Int =
        desiredPx.coerceIn(0, (screenWidthPx - handleWidthPx).coerceAtLeast(0))

    /**
     * 把手纵向比例的迁移与兜底。
     *
     * 3.5.26 及以前只有一份 `handle_fraction`，左右共用：调完右边、锁屏再解锁，
     * 左边会跑到右边那个高度（两边读到的是同一个值）。现在按侧各存一份，
     * 首次读不到自己的键时退回旧值，升级后位置不会跳。
     */
    fun migrateFraction(legacy: Float?, own: Float?): Float {
        val raw = own ?: legacy ?: ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION
        return if (raw.isFinite()) raw.coerceIn(0f, 1f) else ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION
    }
}
