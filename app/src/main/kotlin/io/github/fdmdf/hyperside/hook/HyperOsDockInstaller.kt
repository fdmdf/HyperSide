package io.github.fdmdf.hyperside.hook

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.fdmdf.hyperside.platform.hyperos.HyperOsFreeformCoordinator
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 安全中心（`com.miui.securitycenter.remote`）侧的安装器。
 *
 * 锚点 hook `com.miui.securitycenter.Application#onCreate()`：这是安全中心包级
 * Application，在**每个进程**启动时都会被实例化并调用。remote 进程是开机常驻
 * 进程（BootReceiver + 大量常驻 service 都在这里），onCreate 开机必触发，窗口系统
 * 也就绪，适合取应用 Context 并在同一进程挂我们自己的侧边条把手/面板。
 *
 * 与 system_server 版（[HyperOsSystemInstaller]）的差别：
 * - Context 取 Service 的 `applicationContext`，不再走 `ActivityThread.getSystemContext()`；
 * - 扇形呼出依赖的 `InputManager.monitorGestureInput` 在本进程不可用，`SystemServerGestureMonitor`
 *   会静默失败，扇形自动停用，侧边条不受影响；
 * - `atms` 拿不到 system_server 内的 ATMS 实例，退回 `IActivityTaskManager` 的 Binder 代理，
 *   任务树读取会静默降级（已有窗口前置 / 数量上限关任务失效），核心功能不受影响。
 *
 * 找不到锚点就只记一条日志、不安装任何 hook——宁可模块不生效，也不能拖垮进程。
 */
@SuppressLint("PrivateApi")
internal class HyperOsDockInstaller(
    private val module: XposedModule,
    private val configuration: ProcessConfiguration,
) {
    private val bound = AtomicBoolean(false)

    fun install(classLoader: ClassLoader) {
        io.github.fdmdf.hyperside.log.ModuleLog.attach { priority, code, throwable ->
            module.log(priority, TAG, code, throwable)
        }
        // 锚点：Application#onCreate —— 进程启动必被调用，类名在 manifest 里固定、未混淆。
        // 在 remote 进程里这是唯一可靠的启动锚点（DockWindowManagerService 跑在 :ui 进程，
        // 不随 remote 启动，这里 hook 不到）。
        val anchor =
            ANCHORS.firstNotNullOfOrNull { (className, methodName) ->
                runCatching {
                    val clazz = classLoader.loadClass(className)
                    clazz.declaredMethods.firstOrNull {
                        it.name == methodName && it.parameterCount == 0 && !it.isBridge
                    }
                }.getOrNull()
            }
        if (anchor == null) {
            module.log(Log.WARN, TAG, "HYPEROS_DOCK_ANCHOR_UNAVAILABLE", null)
            return
        }
        anchor.isAccessible = true
        try {
            module
                .hook(anchor)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("hyperside.dock.process_ready")
                .intercept { chain ->
                    val result = chain.proceed()
                    val host = chain.thisObject as? Context
                    if (host != null && bound.compareAndSet(false, true)) {
                        val context = host.applicationContext ?: host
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
                                        atms = activityTaskManager(),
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
                    result
                }
            io.github.fdmdf.hyperside.log.ModuleLog.info(
                "HYPEROS_DOCK_ANCHOR_HOOKED_" + anchor.declaringClass.name + "#" + anchor.name,
            )
        } catch (throwable: Throwable) {
            module.log(Log.WARN, TAG, "HYPEROS_DOCK_ANCHOR_HOOK_FAILED", throwable)
        }
    }

    /** app 进程拿不到 ATMS 实例，退而求其次拿 `IActivityTaskManager` 的 Binder 代理。 */
    private fun activityTaskManager(): Any =
        runCatching {
            val cls = Class.forName("android.app.ActivityTaskManager")
            cls.getMethod("getService").invoke(null)
        }.getOrNull() ?: Any()

    private companion object {
        const val TAG = "HyperSide"
        const val START_DELAY_MS = 2_000L

        /** 安全中心 Application；类名在 manifest 里固定，每个进程启动必被实例化。 */
        const val SECURITY_APP = "com.miui.securitycenter.Application"

        /** 锚点：只 hook Application#onCreate（remote 进程唯一可靠的启动锚点）。 */
        val ANCHORS =
            listOf(
                SECURITY_APP to "onCreate",
            )
    }
}
