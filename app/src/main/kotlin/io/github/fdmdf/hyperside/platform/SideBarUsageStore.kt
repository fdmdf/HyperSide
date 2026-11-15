package io.github.fdmdf.hyperside.platform

import android.content.Context
import android.util.Log
import io.github.fdmdf.hyperside.config.ModulePreferences
import java.util.concurrent.Executors

/**
 * [UsageHistory] 的落盘实现，跑在 system_server 里。
 *
 * 为什么不复用模块配置：那份 SharedPreferences 归设置应用 uid 所有，hook 侧只能读
 * （见 `SideBarHandlePositionStore` 的说明）。这里要写，所以单独开一个 system_server
 * 自己的文件。
 *
 * 写盘放到单线程队列里：调用点是主线程（启动应用之后），而 system_server 的主线程
 * 一旦卡在文件 IO 上就是整机掉帧甚至 ANR。次数这类数据晚几百毫秒落地没有任何影响。
 */
internal class SideBarUsageStore(private val context: Context) {
    private val worker =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, THREAD_NAME).apply { isDaemon = true }
        }

    private val lock = Any()

    @Volatile
    private var cached: Map<String, UsageHistory.Entry>? = null

    /** 读。调用方是目录构建线程，不阻塞主线程。 */
    fun entries(): Map<String, UsageHistory.Entry> {
        cached?.let { return it }
        val loaded =
            runCatching { UsageHistory.decode(readRaw()) }
                .onFailure { Log.w(TAG, "HYPEROS_USAGE_HISTORY_READ_FAILED", it) }
                .getOrDefault(emptyMap())
        synchronized(lock) {
            cached?.let { return it }
            cached = loaded
            return loaded
        }
    }

    /** 记一次启动。包名为空直接忽略（少数入口拿不到包名，不该记成一条脏数据）。 */
    fun record(packageName: String) {
        val key = packageName.trim()
        if (key.isEmpty()) return
        worker.execute {
            try {
                val now = System.currentTimeMillis()
                val updated = UsageHistory.record(snapshot(), key, now)
                writeRaw(UsageHistory.encode(updated))
                synchronized(lock) { cached = updated }
            } catch (exception: RuntimeException) {
                Log.w(TAG, "HYPEROS_USAGE_HISTORY_WRITE_FAILED", exception)
            }
        }
    }

    /**
     * 清空全部记录：设置页「清除使用记录」用，之后排序回落到系统统计 + 名称。
     *
     * 缓存**同步**置空再排队落盘：调用方紧接着会重建目录，若等异步写完成再失效缓存，
     * 那次重建读到的还是旧名次，用户点了"清除"却看不到任何变化。
     */
    fun clear() {
        synchronized(lock) { cached = emptyMap() }
        worker.execute {
            try {
                writeRaw("")
            } catch (exception: RuntimeException) {
                Log.w(TAG, "HYPEROS_USAGE_HISTORY_CLEAR_FAILED", exception)
            }
        }
    }

    private fun snapshot(): Map<String, UsageHistory.Entry> =
        cached ?: runCatching { UsageHistory.decode(readRaw()) }.getOrDefault(emptyMap())

    private fun readRaw(): String? =
        context.getSharedPreferences(ModulePreferences.SIDEBAR_USAGE_STORE, Context.MODE_PRIVATE)
            .getString(ModulePreferences.KEY_SIDEBAR_USAGE_HISTORY, null)

    private fun writeRaw(value: String) {
        val committed =
            context.getSharedPreferences(ModulePreferences.SIDEBAR_USAGE_STORE, Context.MODE_PRIVATE)
                .edit()
                .putString(ModulePreferences.KEY_SIDEBAR_USAGE_HISTORY, value)
                .commit()
        if (!committed) Log.w(TAG, "HYPEROS_USAGE_HISTORY_WRITE_REJECTED", null)
    }

    private companion object {
        const val TAG = "HyperSide"
        const val THREAD_NAME = "HyperSideUsage"
    }
}
