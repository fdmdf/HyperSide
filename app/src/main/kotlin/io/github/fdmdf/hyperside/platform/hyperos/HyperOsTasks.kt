package io.github.fdmdf.hyperside.platform.hyperos

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * system_server 内的任务查询与前置。
 *
 * 只读取 AOSP 的任务树结构（`RootWindowContainer → DisplayContent → DisplayArea → Task`），
 * 不碰任何厂商扩展：HyperOS 沿用同一套 WindowContainer 层级，字段名也一致。
 *
 * 所有反射失败一律"当作查不到"，调用方退回默认行为（直接启动），绝不抛给系统。
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
internal class HyperOsTasks(
    private val atms: Any,
    private val logger: (Int, String, Throwable?) -> Unit = { _, _, _ -> },
) {
    /** 该包此刻是否有可见任务（全屏或小窗都算）。 */
    fun hasVisibleTask(packageName: String): Boolean =
        tasks().any { packageOf(it) == packageName && isVisible(it) }

    /**
     * 当前存在的自由浮窗任务，按 taskId 升序（越靠前越旧）。
     *
     * 判定用的是任务自身的 windowingMode：HyperOS 的「小窗」在任务树里就是
     * `WINDOWING_MODE_FREEFORM`，不区分是模块拉起的还是用户从最近任务开的。
     */
    fun freeformTasks(): List<Any> =
        tasks()
            .filter { windowingMode(it) == WINDOWING_MODE_FREEFORM }
            .sortedWith { a, b -> taskIdOf(a).compareTo(taskIdOf(b)) }

    /** 任务 id：方法名在各版本间不一致，方法 + 字段逐个试，取到为止。 */
    fun taskIdOf(task: Any): Int {
        for (name in listOf("taskId", "getTaskId")) {
            runCatching {
                (findMethod(task.javaClass, name, 0).invoke(task) as? Int)?.let { return it }
            }
        }
        for (name in listOf("taskId", "mTaskId")) {
            runCatching { (readField(task, name) as? Int)?.let { return it } }
        }
        return 0
    }

    /** 关闭一个任务；失败只返回 false，不抛。 */
    fun removeTask(task: Any): Boolean {
        val id = taskIdOf(task)
        if (id <= 0) return false
        return try {
            findMethod(atms.javaClass, "removeTask", 1).invoke(atms, id)
            true
        } catch (exception: ReflectiveOperationException) {
            logger(android.util.Log.WARN, "HYPEROS_TASK_REMOVE_FAILED", exception)
            false
        } catch (exception: RuntimeException) {
            logger(android.util.Log.WARN, "HYPEROS_TASK_REMOVE_FAILED", exception)
            false
        }
    }

    private fun windowingMode(task: Any): Int {
        runCatching {
            (findMethod(task.javaClass, "getWindowingMode", 0).invoke(task) as? Int)?.let { return it }
        }
        // 老容器上 getWindowingMode 可能只在配置里：直接读 WindowConfiguration。
        val configuration = readField(task, "mWindowConfiguration") ?: return 0
        return runCatching {
            (findMethod(configuration.javaClass, "getWindowingMode", 0).invoke(configuration) as? Int)
                ?: 0
        }.getOrDefault(0)
    }

    /** 把该包第一个可见任务提到前台；没有可见任务返回 false。 */
    fun bringToFront(packageName: String): Boolean {
        val task = tasks().firstOrNull { packageOf(it) == packageName && isVisible(it) } ?: return false
        return try {
            val moveToFront = findMethod(task.javaClass, "moveToFront", 1)
            val globalLock = findMethod(atms.javaClass, "getGlobalLock", 0).invoke(atms)
            val action = Runnable { moveToFront.invoke(task, FRONT_REASON) }
            if (globalLock != null) {
                synchronized(globalLock) { action.run() }
            } else {
                action.run()
            }
            true
        } catch (exception: ReflectiveOperationException) {
            logger(android.util.Log.WARN, "HYPEROS_TASK_FRONT_FAILED", exception)
            false
        } catch (exception: RuntimeException) {
            logger(android.util.Log.WARN, "HYPEROS_TASK_FRONT_FAILED", exception)
            false
        }
    }

    /** 焦点显示下的全部任务；结构异常时返回空列表。 */
    private fun tasks(): List<Any> {
        val root = readField(atms, "mRootWindowContainer") ?: return emptyList()
        val display = runCatching {
            findMethod(root.javaClass, "getTopFocusedDisplayContent", 0).invoke(root)
        }.getOrNull() ?: return emptyList()
        val out = ArrayList<Any>(8)
        collect(display, out, 0)
        return out
    }

    /**
     * 容器树里收集 Task。实际层级有 8 层左右
     * （ROOT → DisplayContent → 若干 DisplayArea → TaskDisplayArea → Task）。
     * 只沿 DisplayArea / DisplayContent 下钻，跳过窗口节点，避免把每个子窗口都走一遍。
     */
    private fun collect(container: Any, out: MutableList<Any>, depth: Int) {
        if (depth > MAX_DEPTH) return
        val self = runCatching { findMethod(container.javaClass, "asTask", 0).invoke(container) }.getOrNull()
        if (self != null) {
            out.add(self)
            return
        }
        val typeName = container.javaClass.name
        if (!typeName.contains("DisplayArea") &&
            !typeName.contains("DisplayContent") &&
            !typeName.contains("RootWindowContainer")
        ) {
            return
        }
        val count = runCatching {
            findMethod(container.javaClass, "getChildCount", 0).invoke(container) as? Int
        }.getOrNull() ?: 0
        if (count <= 0) return
        val childAt = findMethod(container.javaClass, "getChildAt", 1)
        for (index in 0 until count) {
            val child = runCatching { childAt.invoke(container, index) }.getOrNull() ?: continue
            collect(child, out, depth + 1)
        }
    }

    private fun isVisible(task: Any): Boolean =
        runCatching {
            findMethod(task.javaClass, "isVisible", 0).invoke(task) as? Boolean ?: false
        }.getOrDefault(false)

    private fun packageOf(task: Any): String? {
        runCatching {
            val intent = findMethod(task.javaClass, "getBaseIntent", 0).invoke(task) as? Intent
            intent?.component?.packageName
        }.getOrNull()?.let { return it }
        runCatching {
            (findMethod(task.javaClass, "getRealActivity", 0).invoke(task) as? ComponentName)?.packageName
        }.getOrNull()?.let { return it }
        for (name in listOf("topRunningActivity", "getRootActivity", "getTopNonFinishingActivity")) {
            runCatching {
                val activity = findMethod(task.javaClass, name, 0).invoke(task) ?: return@runCatching null
                readField(activity, "packageName") as? String
            }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun findMethod(type: Class<*>, name: String, parameterCount: Int): Method {
        var current: Class<*>? = type
        while (current != null) {
            for (method in current.declaredMethods) {
                if (method.name == name && method.parameterCount == parameterCount) {
                    method.isAccessible = true
                    return method
                }
            }
            current = current.superclass
        }
        throw NoSuchMethodException(type.name + "#" + name)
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
        const val MAX_DEPTH = 12
        const val FRONT_REASON = "flymefreeformFanFront"
        /** AOSP 的自由浮窗模式值。 */
        const val WINDOWING_MODE_FREEFORM = 5
    }
}
