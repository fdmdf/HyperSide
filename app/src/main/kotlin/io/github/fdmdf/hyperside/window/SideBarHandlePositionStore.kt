package io.github.fdmdf.hyperside.window

import android.content.Context
import android.util.Log
import io.github.fdmdf.hyperside.config.ModulePreferences
import io.github.fdmdf.hyperside.config.SideBarSides
import io.github.fdmdf.hyperside.gesture.CornerSide

/**
 * 把手纵向位置与"当前落在哪一侧"的本地存储。
 *
 * 为什么不放进模块配置（remote preferences）：这份状态是用户在屏幕上"拖"出来的，
 * 写入方是 system_server 里的 hook 进程，而模块配置只有设置应用写得进去——
 * hook 拿到的 SharedPreferences 是只读的（LSPosed 的远端文件归应用 uid，
 * system_server 没有写权限）。
 *
 * 因此它单独落到 system_server 自己的文件里：唯一写入方是拖动，唯一读取方是这里的
 * `load*`，设置页只负责下发「恢复默认位置」。好处是拖动后立刻生效、重启仍在，
 * 坏处是它不属于配置同步的一部分——这一点在设置文案里写清楚了。
 *
 * **左右各一份**（3.5.27）：3.5.26 及以前只有一个 `handle_fraction`，两侧共用。
 * 于是"把右手边拖到 60%，锁屏再解锁，左手边也跑到 60%"——锁屏会把把手窗口全摘掉，
 * 解锁重建时两边读的是同一个值。现在左右分键，旧键只用于迁移。
 *
 * **横竖屏各一份**（4.0.1）：把手纵向比例只在"屏幕高度"这一个尺度上有意义，竖屏
 * 2400px 与横屏 1080px 差一倍多，共用一份比例会让横竖切换时把手跳到不想要的高度。
 * 现在方向也参与分键，竖屏/横屏各自独立记忆，切换方向读各自那份，互不覆盖。
 */
internal class SideBarHandlePositionStore(private val context: Context) {
    /** 缓存键 = 方向感知的存储键；方向切换后 key 不同，自然读到另一份。 */
    private val cachedFractions = HashMap<String, Float>()

    @Volatile
    private var cachedOverride: SideBarSides? = null

    @Volatile
    private var cachedOverrideBase: SideBarSides? = null

    @Volatile
    private var overrideLoaded = false

    fun loadFraction(side: CornerSide): Float {
        val key = keyOf(side)
        cachedFractions[key]?.let { return it }
        val preferences = runCatching { preferences() }.getOrNull()
        val read = { name: String, fallback: Float ->
            preferences
                ?.let {
                    runCatching { it.getFloat(name, fallback) }
                        .onFailure { error -> Log.w(TAG, "HYPEROS_SIDEBAR_POSITION_READ_FAILED", error) }
                        .getOrNull()
                }
                ?.takeIf { it.isFinite() }
        }
        // 迁移链：当前方向键 → 左右不分方向的旧键 → 3.5.26 及以前的全局单键 → 默认值。
        // 层层兜底保证升级/降级后位置都不会被无谓重置。
        val own = read(key, Float.NaN)
        val sideLegacy = if (own == null) read(legacySideKeyOf(side), Float.NaN) else null
        val legacy =
            if (own == null && sideLegacy == null) {
                preferences?.let {
                    runCatching {
                        it.getFloat(
                            ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION,
                            ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION,
                        )
                    }.getOrNull()
                }
            } else {
                null
            }
        val sanitized = SideBarSideResolver.migrateFraction(legacy, own ?: sideLegacy)
        cachedFractions[key] = sanitized
        return sanitized
    }

    fun saveFraction(side: CornerSide, fraction: Float) {
        val sanitized = fraction.coerceIn(0f, 1f)
        val key = keyOf(side)
        cachedFractions[key] = sanitized
        runCatching {
            val committed =
                preferences()
                    .edit()
                    .putFloat(key, sanitized)
                    .commit()
            if (!committed) Log.w(TAG, "HYPEROS_SIDEBAR_POSITION_WRITE_REJECTED", null)
        }.onFailure { Log.w(TAG, "HYPEROS_SIDEBAR_POSITION_WRITE_FAILED", it) }
    }

    /** 拖动换边留下的覆盖；null = 没有覆盖，按配置走。 */
    fun loadOverride(): SideBarSides? {
        ensureOverrideLoaded()
        return cachedOverride
    }

    /** 设覆盖时配置是哪一侧；用来判断"用户在设置页改过没有"。 */
    fun loadOverrideBase(): SideBarSides? {
        ensureOverrideLoaded()
        return cachedOverrideBase
    }

    fun saveOverride(side: SideBarSides, base: SideBarSides) {
        if (side == SideBarSides.Both) return
        cachedOverride = side
        cachedOverrideBase = base
        overrideLoaded = true
        runCatching {
            val committed =
                preferences()
                    .edit()
                    .putInt(ModulePreferences.KEY_SIDEBAR_SIDE_OVERRIDE, side.storedValue)
                    .putInt(ModulePreferences.KEY_SIDEBAR_SIDE_OVERRIDE_BASE, base.storedValue)
                    .commit()
            if (!committed) Log.w(TAG, "HYPEROS_SIDEBAR_SIDE_WRITE_REJECTED", null)
        }.onFailure { Log.w(TAG, "HYPEROS_SIDEBAR_SIDE_WRITE_FAILED", it) }
    }

    fun clearOverride() {
        cachedOverride = null
        cachedOverrideBase = null
        overrideLoaded = true
        runCatching {
            preferences()
                .edit()
                .remove(ModulePreferences.KEY_SIDEBAR_SIDE_OVERRIDE)
                .remove(ModulePreferences.KEY_SIDEBAR_SIDE_OVERRIDE_BASE)
                .commit()
        }.onFailure { Log.w(TAG, "HYPEROS_SIDEBAR_SIDE_CLEAR_FAILED", it) }
    }

    /** 设置页「恢复默认位置」：两侧、两个方向全部回默认高度，并回到配置选的那一侧。 */
    fun reset() {
        cachedFractions.clear()
        cachedOverride = null
        cachedOverrideBase = null
        overrideLoaded = true
        runCatching {
            val committed =
                preferences()
                    .edit()
                    .remove(ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION)
                    .remove(ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_LEFT)
                    .remove(ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_RIGHT)
                    .remove(ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_LEFT_PORTRAIT)
                    .remove(ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_LEFT_LANDSCAPE)
                    .remove(ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_RIGHT_PORTRAIT)
                    .remove(ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_RIGHT_LANDSCAPE)
                    .remove(ModulePreferences.KEY_SIDEBAR_SIDE_OVERRIDE)
                    .remove(ModulePreferences.KEY_SIDEBAR_SIDE_OVERRIDE_BASE)
                    .commit()
            if (!committed) Log.w(TAG, "HYPEROS_SIDEBAR_POSITION_RESET_REJECTED", null)
        }.onFailure { Log.w(TAG, "HYPEROS_SIDEBAR_POSITION_RESET_FAILED", it) }
    }

    private fun ensureOverrideLoaded() {
        if (overrideLoaded) return
        overrideLoaded = true
        val preferences = runCatching { preferences() }.getOrNull() ?: return
        cachedOverride =
            runCatching {
                if (!preferences.contains(ModulePreferences.KEY_SIDEBAR_SIDE_OVERRIDE)) return@runCatching null
                SideBarSides
                    .fromStoredValue(preferences.getInt(ModulePreferences.KEY_SIDEBAR_SIDE_OVERRIDE, 2))
                    .takeIf { it != SideBarSides.Both }
            }.getOrElse {
                Log.w(TAG, "HYPEROS_SIDEBAR_SIDE_READ_FAILED", it)
                null
            }
        cachedOverrideBase =
            runCatching {
                if (!preferences.contains(ModulePreferences.KEY_SIDEBAR_SIDE_OVERRIDE_BASE)) {
                    return@runCatching null
                }
                SideBarSides.fromStoredValue(
                    preferences.getInt(ModulePreferences.KEY_SIDEBAR_SIDE_OVERRIDE_BASE, 2),
                )
            }.getOrElse { null }
    }

    private fun preferences() =
        context.getSharedPreferences(ModulePreferences.SIDEBAR_HANDLE_STORE, Context.MODE_PRIVATE)

    /** 当前方向下的存储键：竖屏与横屏各写各的槽位。 */
    private fun keyOf(side: CornerSide): String =
        if (isLandscape()) {
            when (side) {
                CornerSide.Left -> ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_LEFT_LANDSCAPE
                CornerSide.Right -> ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_RIGHT_LANDSCAPE
            }
        } else {
            when (side) {
                CornerSide.Left -> ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_LEFT_PORTRAIT
                CornerSide.Right -> ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_RIGHT_PORTRAIT
            }
        }

    /** 左右分键、但不分方向的旧键，仅用于升级迁移读取。 */
    private fun legacySideKeyOf(side: CornerSide): String =
        when (side) {
            CornerSide.Left -> ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_LEFT
            CornerSide.Right -> ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_RIGHT
        }

    /** 与把手定位（[HyperOsSideBarController]）保持一致：用 displayMetrics 宽高比判断方向。 */
    private fun isLandscape(): Boolean {
        val metrics = context.resources.displayMetrics
        return metrics.widthPixels > metrics.heightPixels
    }

    private companion object {
        const val TAG = "HyperSide"
    }
}
