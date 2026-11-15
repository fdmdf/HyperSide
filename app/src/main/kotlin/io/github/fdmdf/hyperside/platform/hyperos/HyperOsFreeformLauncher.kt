package io.github.fdmdf.hyperside.platform.hyperos

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Process
import android.util.Log

/**
 * 以 HyperOS 小窗（自由窗口）方式启动应用。
 *
 * 与 ColorOS 版的差别：
 * - ColorOS 走 `OplusZoomWindowManager.startZoomWindow` + 私有 `extra_window_mode=100`；
 * - HyperOS 走标准 `WINDOWING_MODE_FREEFORM`（值 5）。HyperOS 的
 *   `MiuiFreeFormManagerService` 监听的就是 windowingMode=FREEFORM 的任务，
 *   shell 下 `am start --windowingMode 5` 能直接拉起小窗，system_server（uid 1000）
 *   具备同样的 START_ANY_ACTIVITY 能力，因此从本进程直接 startActivity 即可。
 *
 * 坐标参数用 [ActivityOptions.setLaunchBounds] 给出，HyperOS 会按这个矩形摆放；
 * 若系统坚持用自己的默认尺寸，也只是落点/大小不同，不影响"以小窗打开"本身。
 *
 * 失败链：freeform 启动抛异常 → 退回普通启动（至少应用能开），并把原因写进日志。
 * 绝不因为小窗参数失败就吞掉这次点击。
 */
@SuppressLint("PrivateApi")
internal class HyperOsFreeformLauncher(
    private val context: Context,
    /** 命中「禁用浮窗」的包一律全屏启动。 */
    private val isBlocked: (String) -> Boolean = { false },
    private val logger: (Int, String, Throwable?) -> Unit = { _, _, _ -> },
) {
    fun launch(
        requested: ComponentName,
        atLeft: Boolean = true,
        forceNewTask: Boolean = false,
    ): HyperOsLaunchResult {
        var component = requested
        if (unavailableReason(component) != null) {
            val fallback = enabledLauncherComponent(requested.packageName)
            if (fallback != null) {
                debug("HYPEROS_LAUNCH_ALIAS_SWITCHED_" + requested.className + "_TO_" + fallback.className)
                component = fallback
            }
        }
        val targetPackage = component.packageName
        val resolved = unavailableReason(component)
        val intent =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .apply {
                    if (forceNewTask) addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                    // 组件失效（别名被禁用、类名过期）时交给系统按包名解析当前入口。
                    if (resolved == null) setComponent(component) else setPackage(targetPackage)
                }

        if (isBlocked(targetPackage)) {
            debug("HYPEROS_LAUNCH_FULLSCREEN_EXCLUDED_" + targetPackage)
            return startPlain(intent)
        }

        val options = freeformOptions(atLeft)
        return try {
            context.startActivity(intent, options)
            debug("HYPEROS_LAUNCH_FREEFORM_OK_" + targetPackage + "_LEFT_" + atLeft)
            HyperOsLaunchResult.Started
        } catch (exception: SecurityException) {
            logger(Log.WARN, "HYPEROS_FREEFORM_SECURITY_REJECTED_" + targetPackage, exception)
            startPlain(intent)
        } catch (exception: RuntimeException) {
            logger(Log.WARN, "HYPEROS_FREEFORM_START_FAILED_" + targetPackage, exception)
            startPlain(intent)
        }
    }

    /**
     * 小窗启动参数。
     *
     * 关键只有一项：`setLaunchWindowingMode(WINDOWING_MODE_FREEFORM)`。
     * bounds 决定初始大小与左右落点；HyperOS 允许应用自己给，系统不接受时会退回默认值。
     */
    private fun freeformOptions(atLeft: Boolean): android.os.Bundle {
        val metrics = context.resources.displayMetrics
        val width = (metrics.widthPixels * WIDTH_FRACTION).toInt().coerceAtLeast(1)
        val height = (metrics.heightPixels * HEIGHT_FRACTION).toInt().coerceAtLeast(1)
        val left =
            ((metrics.widthPixels - width) * if (atLeft) LEFT_MARGIN_FRACTION else 1f - LEFT_MARGIN_FRACTION)
                .toInt()
                .coerceIn(0, (metrics.widthPixels - width).coerceAtLeast(0))
        val top = (metrics.heightPixels * TOP_MARGIN_FRACTION).toInt().coerceAtLeast(0)
        val bounds = Rect(left, top, left + width, top + height)

        // setLaunchWindowingMode / setLaunchBounds 在部分 SDK 上是 @SystemApi（编译期不可见），
        // 但运行时存在；本进程是 system_server，反射调用不会被 hidden-api 拦截。
        runCatching {
            val options = ActivityOptions.makeBasic()
            options.javaClass
                .getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType)
                .invoke(options, WINDOWING_MODE_FREEFORM)
            options.javaClass
                .getMethod("setLaunchBounds", Rect::class.java)
                .invoke(options, bounds)
            return options.toBundle()
        }.onFailure { debug("HYPEROS_FREEFORM_OPTIONS_REFLECTION_FAILED") }

        // 兜底：ActivityOptions 解析的就是这两个 key，手写 Bundle 同样能被 ActivityStarter 接受。
        return android.os.Bundle().apply {
            putInt(KEY_WINDOWING_MODE, WINDOWING_MODE_FREEFORM)
            putParcelable(KEY_LAUNCH_BOUNDS, bounds)
        }
    }

    private fun startPlain(intent: Intent): HyperOsLaunchResult =
        try {
            context.startActivity(intent)
            debug("HYPEROS_LAUNCH_FULLSCREEN_OK_" + intent.component?.packageName)
            HyperOsLaunchResult.Started
        } catch (exception: SecurityException) {
            HyperOsLaunchResult.Failed("HYPEROS_LAUNCH_SECURITY_REJECTED", exception)
        } catch (exception: RuntimeException) {
            HyperOsLaunchResult.Failed("HYPEROS_LAUNCH_START_FAILED", exception)
        }

    /** 组件当前是否可用；null 表示可用。 */
    private fun unavailableReason(component: ComponentName): String? =
        try {
            val info = context.packageManager
                .getActivityInfo(component, PackageManager.ComponentInfoFlags.of(0))
            when {
                !info.applicationInfo.enabled -> "APP_DISABLED"
                !info.enabled -> "ACTIVITY_DISABLED"
                else -> null
            }
        } catch (_: PackageManager.NameNotFoundException) {
            "NOT_FOUND"
        } catch (_: RuntimeException) {
            "QUERY_FAILED"
        }

    /** 图标包类应用会把启动入口换成 activity-alias，这里取当前真正可用的那个。 */
    private fun enabledLauncherComponent(packageName: String): ComponentName? {
        context.packageManager.getLaunchIntentForPackage(packageName)?.component?.let { resolved ->
            if (unavailableReason(resolved) == null) return resolved
        }
        val launcherApps = context.getSystemService(LauncherApps::class.java) ?: return null
        return try {
            launcherApps
                .getActivityList(packageName, Process.myUserHandle())
                .firstOrNull()
                ?.componentName
                ?.takeIf { unavailableReason(it) == null }
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun debug(code: String) {
        io.github.fdmdf.hyperside.log.ModuleLog.debug(TAG) { code }
    }

    private companion object {
        const val TAG = "HyperSide"
        const val WINDOWING_MODE_FREEFORM = 5
        const val KEY_WINDOWING_MODE = "android.activity.windowingMode"
        const val KEY_LAUNCH_BOUNDS = "android.activity.launchBounds"

        /** 小窗宽度 / 高度占屏幕比例：接近 HyperOS 原生小窗的默认观感。 */
        const val WIDTH_FRACTION = 0.86f
        const val HEIGHT_FRACTION = 0.62f
        const val TOP_MARGIN_FRACTION = 0.18f

        /** 贴边比例：从左下角呼出靠左，从右下角呼出靠右。 */
        const val LEFT_MARGIN_FRACTION = 0.06f
    }
}

internal sealed interface HyperOsLaunchResult {
    data object Started : HyperOsLaunchResult
    data class Failed(val diagnosticCode: String, val cause: Throwable) : HyperOsLaunchResult
}
