package io.github.fdmdf.hyperside.hook

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.fdmdf.hyperside.platform.hyperos.HyperOsFreeformCoordinator
import java.lang.reflect.Field
import java.util.concurrent.atomic.AtomicBoolean

/**
 * HyperOS（system_server）侧的安装器。
 *
 * 锚点优先 `ActivityTaskManagerService#systemReady()`：AOSP 类，HyperOS 未改名，
 * 调用时 WMS / 输入系统都已就绪，适合取系统 Context 并挂手势。
 * 老/新版本若换了方法名，再退到 `onSystemReady()` / `ActivityManagerService#systemReady(Runnable)`。
 *
 * 找不到锚点就只记一条日志、不安装任何 hook——宁可模块不生效，也不能拖垮开机。
 */
@SuppressLint("PrivateApi")
internal class HyperOsSystemInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val bound = AtomicBoolean(false)

    fun install(classLoader: ClassLoader) {
        io.github.fdmdf.hyperside.log.ModuleLog.attach { priority, code, throwable ->
            module.log(priority, TAG, code, throwable)
        }
        val anchor =
            ANCHORS.firstNotNullOfOrNull { (className, methodName) ->
                runCatching {
                    val clazz = classLoader.loadClass(className)
                    clazz.declaredMethods.firstOrNull { it.name == methodName && !it.isBridge }
                }.getOrNull()
            }
        if (anchor == null) {
            module.log(Log.WARN, TAG, "HYPEROS_ANCHOR_UNAVAILABLE", null)
            return
        }
        anchor.isAccessible = true
        try {
            module
                .hook(anchor)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("flymefreeform.hyperos.system_ready")
                .intercept { chain ->
                    val result = chain.proceed()
                    val host = chain.thisObject
                    if (host != null && bound.compareAndSet(false, true)) {
                        val context = systemContextOf(host, classLoader)
                        if (context == null) {
                            module.log(Log.WARN, TAG, "HYPEROS_SYSTEM_CONTEXT_UNAVAILABLE", null)
                        } else {
                            // 等 WMS / 输入系统完成最后一轮初始化，再挂窗口与 monitor。
                            Handler(Looper.getMainLooper()).postDelayed(
                                {
                                    runCatching {
                                        HyperOsFreeformCoordinator(
                                            context = context,
                                            classLoader = classLoader,
                                            configuration = configuration,
                                            environmentState =
                                                ModuleEnvironmentState(configuration) { code, exception ->
                                                    module.log(Log.WARN, TAG, code, exception)
                                                },
                                            atms =
                                                readField(host, "mAtms")
                                                    ?: readField(host, "mActivityTaskManager")
                                                    ?: host,
                                            logger = { priority, code, throwable ->
                                                module.log(priority, TAG, code, throwable)
                                            },
                                        ).start()
                                    }.onFailure { throwable ->
                                        module.log(Log.ERROR, TAG, "HYPEROS_COORDINATOR_START_FAILED", throwable)
                                    }
                                },
                                START_DELAY_MS,
                            )
                        }
                    }
                    result
                }
            io.github.fdmdf.hyperside.log.ModuleLog.info(
                "HYPEROS_ANCHOR_HOOKED_" + anchor.declaringClass.name + "#" + anchor.name,
            )
        } catch (throwable: Throwable) {
            module.log(Log.WARN, TAG, "HYPEROS_ANCHOR_HOOK_FAILED", throwable)
        }
    }

    /**
     * 取系统 Context：
     * 1. ATMS 的 `mContext`；
     * 2. 钩到 AMS 时，用 `ActivityThread.currentActivityThread().getSystemContext()`。
     */
    private fun systemContextOf(host: Any, classLoader: ClassLoader): Context? {
        (readField(host, "mContext") as? Context)?.let { return it }
        (readField(host, "mService")?.let { readField(it, "mContext") } as? Context)?.let { return it }
        return runCatching {
            val activityThread = classLoader.loadClass("android.app.ActivityThread")
            val current = activityThread.getMethod("currentActivityThread").invoke(null) ?: return@runCatching null
            val method = activityThread.getMethod("getSystemContext")
            method.invoke(current) as? Context
        }.getOrNull()
    }

    private fun readField(instance: Any, name: String): Any? {
        var current: Class<*>? = instance.javaClass
        while (current != null) {
            try {
                val field: Field = current.getDeclaredField(name)
                field.isAccessible = true
                return field.get(instance)
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return null
    }

    private companion object {
        const val TAG = "HyperSide"
        const val START_DELAY_MS = 5_000L

        /** 锚点候选，按优先级排列。 */
        val ANCHORS =
            listOf(
                "com.android.server.wm.ActivityTaskManagerService" to "systemReady",
                "com.android.server.wm.ActivityTaskManagerService" to "onSystemReady",
                "com.android.server.am.ActivityManagerService" to "systemReady",
            )
    }
}
