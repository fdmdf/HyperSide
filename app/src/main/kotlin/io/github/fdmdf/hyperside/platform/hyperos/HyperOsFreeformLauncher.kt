package io.github.fdmdf.hyperside.platform.hyperos

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.view.WindowManager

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

        val (options, optionsSource) = freeformOptions(targetPackage, atLeft)
        return try {
            context.startActivity(intent, options)
            debug("HYPEROS_LAUNCH_FREEFORM_OK_" + targetPackage + "_LEFT_" + atLeft + "_OPTIONS_" + optionsSource)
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
     * 优先复刻原生侧边栏（安全服务 DockWindowManager → `FreeformUtil`）的做法：反射调用系统
     * `android.util.MiuiMultiWindowUtils.getActivityOptions(...)`，由系统按当前屏幕方向、目标
     * 应用的横竖屏属性与小窗版本算好 launch bounds 和 windowingMode。原生侧边栏正是靠它
     * 在横屏 / 竖屏 / 折叠态下都把小窗摆对位置与大小；自己按屏幕比例手算 bounds 时，
     * 横屏下会得到又宽又扁或方向不符的窗口，窗口还可能落到屏幕外或被系统二次重排。
     *
     * 分三级尝试，与原生分支一一对应：
     * 1. 手机形态 + 自由窗口版本 3：`getActivityOptions(Context, String, boolean, int, int)`，
     *    x 与原生 `getFreeformWindowPositionX` 一致（左侧 26dp；右侧贴边并减去窗口可视宽度），
     *    y 传 `BOUNDS_TOP_UNSET` 交给系统纵向定位；
     * 2. `getActivityOptions(Context, String, boolean)`；
     * 3. `getActivityOptions(Context, String)`；
     * 都不可用时才退回按**当前**显示方向手算的 bounds。
     */
    private fun freeformOptions(packageName: String, atLeft: Boolean): Pair<Bundle, String> {
        nativeFreeformOptions(packageName, atLeft)?.let { (options, source) ->
            return options.toBundle() to source
        }
        debug("HYPEROS_FREEFORM_OPTIONS_MANUAL_" + packageName)
        return manualFreeformOptions(atLeft) to "MANUAL"
    }

    private fun nativeFreeformOptions(
        packageName: String,
        atLeft: Boolean,
    ): Pair<ActivityOptions, String>? {
        val utils =
            runCatching { Class.forName(MIUI_MULTI_WINDOW_UTILS) }
                .onFailure { debug("HYPEROS_FREEFORM_UTILS_MISSING") }
                .getOrNull() ?: return null
        val landscapeApp = isLandscapeApp(packageName)

        if (isPhoneFormFactor() && freeformVersion() == FREEFORM_VERSION_3) {
            val topUnset =
                runCatching { utils.getField("BOUNDS_TOP_UNSET").getInt(null) }.getOrNull()
            if (topUnset == null) {
                debug("HYPEROS_FREEFORM_NATIVE_V3_NO_TOP_UNSET")
            } else {
                val x = newPathX(utils, packageName, landscapeApp, atLeft)
                if (x == null) {
                    debug("HYPEROS_FREEFORM_NATIVE_V3_NO_BOUNDS_" + packageName)
                } else {
                    val options =
                        invokeActivityOptions(
                            utils,
                            arrayOf<Class<*>>(CTX, STR, BOOL, INT, INT),
                            context,
                            packageName,
                            true,
                            x,
                            topUnset,
                        )
                    if (options != null) {
                        debug(
                            "HYPEROS_FREEFORM_NATIVE_V3_OK_" + packageName +
                                "_X" + x + "_LANDSCAPE_APP_" + landscapeApp,
                        )
                        return options to "NATIVE_V3"
                    }
                    debug("HYPEROS_FREEFORM_NATIVE_V3_NULL_" + packageName)
                }
            }
        }

        invokeActivityOptions(
            utils,
            arrayOf<Class<*>>(CTX, STR, BOOL),
            context,
            packageName,
            true,
        )?.let {
            debug("HYPEROS_FREEFORM_NATIVE_V2_OK_" + packageName)
            return it to "NATIVE_V2"
        }
        invokeActivityOptions(
            utils,
            arrayOf<Class<*>>(CTX, STR),
            context,
            packageName,
        )?.let {
            debug("HYPEROS_FREEFORM_NATIVE_V1_OK_" + packageName)
            return it to "NATIVE_V1"
        }
        return null
    }

    private fun invokeActivityOptions(
        utils: Class<*>,
        parameterTypes: Array<Class<*>>,
        vararg args: Any?,
    ): ActivityOptions? =
        runCatching {
            utils.getMethod("getActivityOptions", *parameterTypes).invoke(null, *args) as? ActivityOptions
        }.onFailure {
            debug("HYPEROS_FREEFORM_NATIVE_CALL_FAILED_" + it.javaClass.simpleName)
        }.getOrNull()

    /** 原生 `getFreeformWindowPositionX`：左侧贴边 26dp；右侧要减去窗口可视宽度再贴边。 */
    private fun newPathX(
        utils: Class<*>,
        packageName: String,
        landscapeApp: Boolean,
        atLeft: Boolean,
    ): Int? {
        val margin = (FREEFORM_MARGIN_DP * context.resources.displayMetrics.density).toInt()
        if (atLeft) return margin
        val visualWidth = freeformVisualWidth(utils, packageName, landscapeApp) ?: return null
        val displayWidth = currentDisplayBounds().width()
        return (displayWidth - margin - visualWidth).coerceAtLeast(0)
    }

    /** 原生 `FreeformUtil.k()`：当前方向下该应用小窗的可视宽度。 */
    private fun freeformVisualWidth(
        utils: Class<*>,
        packageName: String,
        landscapeApp: Boolean,
    ): Int? =
        runCatching {
            val customRect =
                utils
                    .getMethod("getCustomFreeformRect", CTX, INT, INT, BOOL, STR)
                    .invoke(null, context, 0, 0, landscapeApp, packageName) as? Rect
                    ?: return null
            val scale =
                utils
                    .getMethod("getOriFreeformScale", CTX, BOOL)
                    .invoke(null, context, landscapeApp) as? Float
                    ?: 1f
            val visual =
                utils
                    .getMethod("getVisualBounds", Rect::class.java, Float::class.javaPrimitiveType)
                    .invoke(null, customRect, scale) as? Rect
                    ?: return null
            visual.width().takeIf { it > 0 }
        }.getOrNull()

    /**
     * 与原生 `FreeformUtil.x(context, pkg)` 一致：目标在强制横屏名单里，或启动 Activity 声明了
     * 未指定 / 横屏方向（0=unspecified、6=sensorLandscape、8=reverseLandscape、11=userLandscape）。
     */
    private fun isLandscapeApp(packageName: String): Boolean {
        val forced =
            runCatching {
                val adapter = Class.forName(MIUI_MULTI_WINDOW_ADAPTER)
                val list = adapter.getField("FORCE_LANDSCAPE_APPLICATION").get(null) as? Collection<*>
                list?.contains(packageName) == true
            }.getOrDefault(false)
        if (forced) return true
        return runCatching {
            val intent =
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setPackage(packageName)
            val orientation =
                context.packageManager.resolveActivity(intent, 0)?.activityInfo?.screenOrientation
                    ?: return@runCatching false
            orientation == 0 || orientation == 6 || orientation == 8 || orientation == 11
        }.getOrDefault(false)
    }

    private fun freeformVersion(): Int? =
        runCatching {
            Class.forName(MIUI_FREE_FORM_MANAGER)
                .getMethod("getMiuiFreeformVersion")
                .invoke(null) as? Int
        }.getOrNull()

    /** 原生 `N1.M()` 的手机形态近似：折叠屏展开态 / 平板最小宽度 ≥ 600dp，走旧版路径。 */
    private fun isPhoneFormFactor(): Boolean =
        context.resources.configuration.smallestScreenWidthDp < PHONE_SMALLEST_WIDTH_DP

    /**
     * 当前显示区域，随横竖屏旋转更新。
     *
     * 不能只信 `resources.displayMetrics`：hook 进程没有 Activity，配置变更后它可能仍是
     * 旧方向的宽高，横屏下拿它算 bounds 会把窗口算出屏幕外。`currentWindowMetrics`
     * 直接取 WindowManager 当前旋转下的显示尺寸。
     */
    private fun currentDisplayBounds(): Rect {
        val metrics = context.resources.displayMetrics
        return runCatching {
            val bounds =
                context.getSystemService(WindowManager::class.java)?.currentWindowMetrics?.bounds
            if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                Rect(bounds)
            } else {
                Rect(0, 0, metrics.widthPixels, metrics.heightPixels)
            }
        }.getOrElse { Rect(0, 0, metrics.widthPixels, metrics.heightPixels) }
    }

    /** 系统工具全部不可用时的兜底：按当前显示方向重新计算比例，不沿用旧方向的尺寸。 */
    private fun manualFreeformOptions(atLeft: Boolean): Bundle {
        val display = currentDisplayBounds()
        val width = display.width()
        val height = display.height()
        val windowWidth = (width * WIDTH_FRACTION).toInt().coerceAtLeast(1)
        val windowHeight = (height * HEIGHT_FRACTION).toInt().coerceAtLeast(1)
        val left =
            ((width - windowWidth) * if (atLeft) LEFT_MARGIN_FRACTION else 1f - LEFT_MARGIN_FRACTION)
                .toInt()
                .coerceIn(0, (width - windowWidth).coerceAtLeast(0))
        val top = (height * TOP_MARGIN_FRACTION).toInt().coerceAtLeast(0)
        val bounds =
            Rect(
                display.left + left,
                display.top + top,
                display.left + left + windowWidth,
                display.top + top + windowHeight,
            )

        // setLaunchWindowingMode / setLaunchBounds 在部分 SDK 上是 @SystemApi（编译期不可见），
        // 但运行时存在；本进程是 system uid，反射调用不会被 hidden-api 拦截。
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
        return Bundle().apply {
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

        const val MIUI_MULTI_WINDOW_UTILS = "android.util.MiuiMultiWindowUtils"
        const val MIUI_MULTI_WINDOW_ADAPTER = "android.util.MiuiMultiWindowAdapter"
        const val MIUI_FREE_FORM_MANAGER = "miui.app.MiuiFreeFormManager"

        /** 原生 HyperOS 3（自由窗口版本 3）新式小窗参数：5 参 getActivityOptions + BOUNDS_TOP_UNSET。 */
        const val FREEFORM_VERSION_3 = 3

        /** 原生 `@dimen/freeform_window_margin_x` = 26dp。 */
        const val FREEFORM_MARGIN_DP = 26f

        /** 最小宽度小于该值视为手机形态（与原生只在手机形态走 5 参重载一致）。 */
        const val PHONE_SMALLEST_WIDTH_DP = 600

        val CTX: Class<*> = Context::class.java
        val STR: Class<*> = String::class.java
        val BOOL: Class<*> = Boolean::class.javaPrimitiveType!!
        val INT: Class<*> = Int::class.javaPrimitiveType!!

        /** 小窗宽度 / 高度占屏幕比例：仅当系统工具全部不可用时作兜底。 */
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
