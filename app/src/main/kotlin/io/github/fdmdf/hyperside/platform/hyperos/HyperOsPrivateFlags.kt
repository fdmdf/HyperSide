package io.github.fdmdf.hyperside.platform.hyperos

import android.view.WindowManager

/**
 * HyperOS 给 `WindowManager.LayoutParams` 加的三个私有位。
 *
 * 这三个字段 `android.jar` 里都没有，只能反射；而它们**恰好是原生侧边栏把手
 * 与普通悬浮窗的全部差别**。3.5.11 只把 `type` 换成 2026，层号对上了却仍然被
 * 返回手势抢，原因就在这里：MIUI 的输入派发在 native 侧还会看 `miuiFlags`。
 *
 * 三个位的取值逐个来自 HyperOS 3.0.307 的实物反编译：
 *
 * | 位 | 值 | 出处 |
 * |---|---|---|
 * | `miuiFlags \|= MIUI_FLAG_PENETRATE_WINDOW` | 32 | `framework.jar` → `WindowManager$LayoutParams.MIUI_FLAG_PENETRATE_WINDOW` |
 * | `extraFlags` | 1792 | 手机管家 `com.miui.gamebooster.utils.M1.H()`，原样赋值 |
 * | `privateFlags \|= PRIVATE_FLAG_TRUSTED_OVERLAY` | 536870912 | `A4.H.a()` → `setTrustedOverlay()` |
 *
 * 原生把手（`com.miui.dock.sidebar.q#f0()`）在 `type = 2026` 分支里依次调用
 * `N0.d(lp)`（写 `miuiFlags |= 32`）与 `H.a(lp)`（`setTrustedOverlay()`），
 * 模板 `y0()` 里再调 `M1.H(lp)` 写 `extraFlags = 1792`。
 *
 * `miuiFlags` 在 WMS 的 Java 侧只有一处消费者（`WindowState#getInputMiuiFlags()`），
 * 值直接进 `InputWindowInfo` 交给 InputDispatcher——也就是说它**只影响输入派发**，
 * 不是窗口外观，这正是"位置对不对"与"触摸归谁"能分开的原因。
 */
internal object HyperOsPrivateFlags {
    /** `MIUI_FLAG_PENETRATE_WINDOW`：允许窗口在系统手势区里接收触摸。 */
    private const val MIUI_FLAG_PENETRATE_WINDOW = 32

    /** 原生把手模板 `y0()` 里的常量，语义未公开，原样照抄。 */
    private const val EXTRA_FLAGS_HANDLE = 1792

    /**
     * 把三个私有位逐项对齐到原生把手。
     *
     * 全部用 try/catch 单独兜住：任何一个位拿不到都不影响窗口本身，
     * 返回值只用于日志，方便事后判断"到底哪一位没设上"。
     */
    fun alignHandle(params: WindowManager.LayoutParams): String {
        val applied = StringBuilder()
        if (orIntField(params, "miuiFlags", MIUI_FLAG_PENETRATE_WINDOW)) applied.append('m')
        if (writeIntField(params, "extraFlags", EXTRA_FLAGS_HANDLE)) applied.append('e')
        if (callSetTrustedOverlay(params)) applied.append('t')
        return if (applied.isEmpty()) "none" else applied.toString()
    }

    /**
     * 只打「可信覆盖层」这一位，不动 `miuiFlags` / `extraFlags`。
     *
     * 这两个位是把手专用的（穿透手势区 + 原生模板的 1792），用到面板类窗口上会把
     * 系统手势一并放进来。但 `PRIVATE_FLAG_TRUSTED_OVERLAY` 必须给**所有**模块窗口打，
     * 原因与外观无关，只关乎输入派发：
     *
     * 没有这一位的全屏悬浮窗，在 InputDispatcher 眼里是"盖在下层上面"的，
     * 下层应用收到的 `MotionEvent` 会带 `FLAG_WINDOW_IS_OBSCURED`。开了 tapjacking
     * 防护的应用（`setFilterTouchesWhenObscured(true)`，GitHub 这类涉及私有数据的
     * 客户端普遍启用）见到这个标记就**整条事件流丢弃**：界面显示正常，点哪儿都没反应。
     *
     * 打上之后系统把该窗口视为"可信、不算遮挡"，下层不会再收到遮挡标记；
     * 它不改变命中顺序，也不改变 `touchableRegion`，所以不影响窗口自己的点击。
     */
    fun markTrustedOverlay(params: WindowManager.LayoutParams): Boolean =
        callSetTrustedOverlay(params)

    /** 读回三个位的实际值，用于落窗后的自检日志。 */
    fun describe(params: WindowManager.LayoutParams): String {
        val miui = readIntField(params, "miuiFlags")
        val extra = readIntField(params, "extraFlags")
        val priv = readIntField(params, "privateFlags")
        return "miui=$miui,extra=$extra,trusted=" + ((priv and 0x20000000) != 0)
    }

    private fun readIntField(params: WindowManager.LayoutParams, name: String): Int =
        runCatching { params.javaClass.getField(name).getInt(params) }.getOrDefault(-1)

    private fun writeIntField(
        params: WindowManager.LayoutParams,
        name: String,
        value: Int,
    ): Boolean =
        runCatching {
            params.javaClass.getField(name).setInt(params, value)
            true
        }.getOrDefault(false)

    private fun orIntField(
        params: WindowManager.LayoutParams,
        name: String,
        mask: Int,
    ): Boolean =
        runCatching {
            val field = params.javaClass.getField(name)
            field.setInt(params, field.getInt(params) or mask)
            true
        }.getOrDefault(false)

    /**
     * 走方法而不是直接写 `privateFlags`：`setTrustedOverlay()` 内部还会调
     * `nativeSetTrustedOverlay()`，只改 Java 字段的话 native 侧拿不到这个身份。
     */
    private fun callSetTrustedOverlay(params: WindowManager.LayoutParams): Boolean =
        runCatching {
            params.javaClass.getMethod("setTrustedOverlay").invoke(params)
            true
        }.getOrDefault(false)
}
