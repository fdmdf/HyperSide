package io.github.fdmdf.hyperside

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import io.github.fdmdf.hyperside.hook.HyperOsSystemInstaller
import io.github.fdmdf.hyperside.hook.ProcessConfiguration

/**
 * libxposed API 102 入口（HyperOS 版）。
 *
 * 作用域只有 system（system_server）：
 * - 手势采集用 AOSP 的 `InputManager.monitorGestureInput`，pilfer 之后事件仍留在本进程；
 * - 浮层是 system_server 里直接 addView 的窗口；
 * - 小窗启动由本进程以 uid 1000 调 `startActivity` 完成。
 *
 * 因此不再需要 SystemUI / 侧边栏进程的作用域，装得越少，开机风险越小。
 */
class ModuleMain : XposedModule() {
    private var processName: String? = null
    private var configuration: ProcessConfiguration? = null
    private var hooksInstalled = false

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        processName = param.processName
        if (!param.isSystemServer) {
            log(Log.DEBUG, TAG, "MODULE_SKIPPED_UNEXPECTED_PROCESS_" + LogTag.of(param.processName))
            detach()
            return
        }

        val properties = getFrameworkProperties()
        if (properties and XposedInterface.PROP_CAP_REMOTE == 0L) {
            log(Log.WARN, TAG, "MODULE_CONFIG_REMOTE_UNAVAILABLE")
            detach()
            return
        }
        if (properties and XposedInterface.PROP_CAP_SYSTEM == 0L) {
            log(Log.WARN, TAG, "MODULE_SYSTEM_CAPABILITY_UNAVAILABLE")
            detach()
            return
        }

        io.github.fdmdf.hyperside.log.ModuleLog.attach { priority, code, throwable ->
            log(priority, TAG, code, throwable)
        }
        log(Log.INFO, TAG, "MODULE_LOG_ATTACHED_" + LogTag.of(param.processName))

        try {
            val processConfiguration =
                ProcessConfiguration(
                    log = { priority, code, throwable -> log(priority, TAG, code, throwable) },
                )
            processConfiguration.start(
                getRemotePreferences(io.github.fdmdf.hyperside.config.ModulePreferences.GROUP),
            )
            configuration = processConfiguration
        } catch (exception: UnsupportedOperationException) {
            disableForConfigurationFailure("MODULE_CONFIG_UNSUPPORTED", exception)
        } catch (exception: SecurityException) {
            disableForConfigurationFailure("MODULE_CONFIG_ACCESS_DENIED", exception)
        } catch (exception: IllegalStateException) {
            disableForConfigurationFailure("MODULE_CONFIG_NOT_READY", exception)
        } catch (exception: RuntimeException) {
            disableForConfigurationFailure("MODULE_CONFIG_FAILURE", exception)
        }
        configuration?.snapshot?.let { settings ->
            log(
                Log.INFO,
                TAG,
                "MODULE_CONFIG_READY_" + LogTag.of(processName) +
                    "_en" + settings.enabled +
                    "_L" + settings.leftCornerEnabled +
                    "_R" + settings.rightCornerEnabled +
                    "_range" + settings.cornerTriggerRangeDp +
                    "_hit" + settings.radialHitRangeDp +
                    "_icon" + settings.radialIconSizeDp +
                    "_keep" + settings.radialKeepOpen +
                    "_pins" + settings.pinnedTargets.size +
                    "_bl" + settings.blacklistPackages.size +
                    "_vlog" + settings.verboseLogEnabled,
            )
        }
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        val settings = configuration ?: return
        if (hooksInstalled) return
        hooksInstalled = true
        HyperOsSystemInstaller(this, settings).install(param.classLoader)
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        log(Log.WARN, TAG, "HOT_RELOAD_REJECTED_RESTART_REQUIRED")
        return false
    }

    private fun disableForConfigurationFailure(code: String, exception: RuntimeException) {
        configuration = null
        log(Log.ERROR, TAG, code, exception)
        detach()
    }

    private companion object {
        const val TAG = "HyperSide"
    }

    /** 进程名转成日志里可安全拼接的短标记。 */
    private object LogTag {
        fun of(name: String?): String =
            (name ?: "unknown").replace(':', '_').replace('.', '_')
    }
}
