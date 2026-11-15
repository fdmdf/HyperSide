package io.github.fdmdf.hyperside.platform.hyperos

import android.util.Log

/**
 * 小窗数量上限。
 *
 * ColorOS 版走 `OplusZoomWindowManager` 的准入判定，HyperOS 没有对应接口，
 * 因此这里换成一个纯任务树的做法：每次模块自己拉起一个小窗后，数一遍任务树里的
 * 自由浮窗任务，超出上限就从最老的开始关。
 *
 * 三条硬约束：
 * 1. **只由模块自己的启动触发**，不挂系统入口，避免和系统自身的多窗策略打架；
 * 2. **永远保留最新那个任务**，即刚拉起的窗口不会被自己关掉；
 * 3. 任何反射失败都只当作"数不出来"，直接放弃本次限制，绝不影响系统。
 */
internal class HyperOsWindowLimit(
    private val tasks: HyperOsTasks,
    private val logger: (Int, String, Throwable?) -> Unit,
) {
    /**
     * 把自由浮窗数量压到 [maxCount] 以内。
     *
     * @return 实际关掉的窗口数；0 表示没超限或读不到任务树。
     */
    fun enforce(maxCount: Int): Int {
        if (maxCount <= 0) return 0
        val freeform = runCatching { tasks.freeformTasks() }.getOrElse {
            logger(Log.WARN, "HYPEROS_WINDOW_LIMIT_ENUM_FAILED", it)
            return 0
        }
        val excess = freeform.size - maxCount
        if (excess <= 0) return 0
        var closed = 0
        // dropLast(1)：最新的大概率就是刚拉起来的那个，不动它。
        for (task in freeform.dropLast(1)) {
            if (closed >= excess) break
            if (tasks.removeTask(task)) closed++
        }
        return closed
    }
}
