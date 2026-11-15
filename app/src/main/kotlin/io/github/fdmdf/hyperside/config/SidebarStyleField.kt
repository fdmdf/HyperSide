package io.github.fdmdf.hyperside.config

/**
 * 侧边条的可调项。
 *
 * 设置页有一组同类滑条，只是取值区间、单位和落盘字段不同；用一个枚举把"改的是哪一项"
 * 传出去，比在页面、导航、仓库之间铺七对回调好维护，也不会漏接其中一条。
 */
internal enum class SidebarStyleField {
    /** 贴边距离：把手与列表离屏幕边缘的内缩。 */
    EdgeOffset,

    /** 把手长度（也是触摸区高度）。 */
    HandleLength,

    /** 长按多久进入"挪把手"模式。 */
    HandleHold,

    /**
     * 拉出判定线：累计内拖位移越过它整条展开，落回它当场收回。
     *
     * 与原生 `com.miui.dock.sidebar` 的 `Math.abs(dx / 66dp) > 0.5f` 是同一个量。
     */
    InwardThreshold,

    /** 列表行高。 */
    RowHeight,

    /** 列表宽度。 */
    PanelWidth,

    /** 一屏最多几行。 */
    MaxVisibleRows,

    /** 列表背景不透明度（0–100）。 */
    PanelAlpha,

    /** 整条侧边栏的不透明度（10–100）。 */
    ContentAlpha,

    /** 启动延时：拉出后短于该时长就松手则不启动（0 = 松手即启动）。 */
    SettleMs,

    /** 面板弹出 / 收起的时长。 */
    AnimMs,

    /** 列表图标直径，与扇形的图标大小独立。 */
    IconSize,
}
