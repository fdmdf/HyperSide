package io.github.fdmdf.hyperside

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import io.github.fdmdf.hyperside.hook.HyperOsDockInstaller
import io.github.fdmdf.hyperside.hook.ProcessConfiguration

/**
 * libxposed API 102 入口（HyperOS 版）。
 *
 * 注入点从 system_server 换成安全中心（`com.miui.securitycenter`）的开机常驻
 * 进程 `com.miui.securitycenter.remote`。该进程承载 BootReceiver（BOOT_COMPLETED）
 * 与大量常驻 service/provider，开机即被拉起、持续存活；包级 `sharedUserId =
 * android.uid.system`（uid 1000）使它能挂 type 2026 系统窗口，侧边条把手/面板
 * 可以在这里直接 addView。
 *
 * 此前误选了 `:ui` 子进程：它只承载 DockWindowManagerService 等非自启组件，
 * 开机不会被拉起，导致锚点永不触发、侧边条不显示。
 *
 * 代价：扇形呼出依赖的 `InputManager.monitorGestureInput` 是 system_server 独有，
 * 在本进程不可用，扇形会自动停用，仅保留侧边条。
 */
class ModuleMain : XposedModule() {
    private var processName: String? = null
    private var configuration: ProcessConfiguration? = null
    private var hooksInstalled = false

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        processName = param.processName
        // 只在开机常驻的 remote 进程工作；主进程、:ui、bootaware 等其它进程一律 detach。
        if (param.processName != TARGET_PROCESS) {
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
        // 不再要求 PROP_CAP_SYSTEM：作用域已从 System Framework 换成安全中心，
        // 本进程不是 system_server，没有也不需要有这个能力。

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

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        if (param.packageName != TARGET_PACKAGE) return
        val settings = configuration ?: return
        if (hooksInstalled) return
        hooksInstalled = true
        HyperOsDockInstaller(this, settings).install(param.defaultClassLoader)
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

        /** 注入目标包：小米安全中心（原生侧边栏所在包）。 */
        const val TARGET_PACKAGE = "com.miui.securitycenter"

        /** 注入目标进程：安全中心的开机常驻后台进程（BootReceiver 所在）。 */
        const val TARGET_PROCESS = "com.miui.securitycenter.remote"
    }

    /** 进程名转成日志里可安全拼接的短标记。 */
    private object LogTag {
        fun of(name: String?): String =
            (name ?: "unknown").replace(':', '_').replace('.', '_')
    }
}
