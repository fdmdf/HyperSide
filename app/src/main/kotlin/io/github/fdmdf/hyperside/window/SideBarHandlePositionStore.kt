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
 */
internal class SideBarHandlePositionStore(private val context: Context) {
    private val cachedFractions = HashMap<CornerSide, Float>()

    @Volatile
    private var cachedOverride: SideBarSides? = null

    @Volatile
    private var cachedOverrideBase: SideBarSides? = null

    @Volatile
    private var overrideLoaded = false

    fun loadFraction(side: CornerSide): Float {
        cachedFractions[side]?.let { return it }
        val preferences = runCatching { preferences() }.getOrNull()
        val own =
            preferences
                ?.let {
                    runCatching { it.getFloat(keyOf(side), Float.NaN) }
                        .onFailure { error -> Log.w(TAG, "HYPEROS_SIDEBAR_POSITION_READ_FAILED", error) }
                        .getOrNull()
                }
                ?.takeIf { it.isFinite() }
        // 旧键只在"自己这一侧还没存过"时兜底：升级那一版两侧都还没有新键，
        // 于是两边都继承旧值，用户感知不到位置被重置。
        val legacy =
            if (own == null) {
                preferences
                    ?.let {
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
        val sanitized = SideBarSideResolver.migrateFraction(legacy, own)
        cachedFractions[side] = sanitized
        return sanitized
    }

    fun saveFraction(side: CornerSide, fraction: Float) {
        val sanitized = fraction.coerceIn(0f, 1f)
        cachedFractions[side] = sanitized
        runCatching {
            val committed =
                preferences()
                    .edit()
                    .putFloat(keyOf(side), sanitized)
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

    /** 设置页「恢复默认位置」：两侧回默认高度，并回到配置选的那一侧。 */
    fun reset() {
        cachedFractions[CornerSide.Left] = ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION
        cachedFractions[CornerSide.Right] = ModulePreferences.DEFAULT_SIDEBAR_HANDLE_FRACTION
        cachedOverride = null
        cachedOverrideBase = null
        overrideLoaded = true
        runCatching {
            val committed =
                preferences()
                    .edit()
                    .remove(ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_LEFT)
                    .remove(ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_RIGHT)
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

    private fun keyOf(side: CornerSide): String =
        when (side) {
            CornerSide.Left -> ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_LEFT
            CornerSide.Right -> ModulePreferences.KEY_SIDEBAR_HANDLE_FRACTION_RIGHT
        }

    private companion object {
        const val TAG = "HyperSide"
    }
}
