package io.github.fdmdf.hyperside.config

/**
 * 呼出方式。
 *
 * - [Fan]：上游的底角斜滑 → 扇形；
 * - [SideBar]：屏幕侧边常驻一条细把手，按住往内拖 → 贴边竖排列表；
 * - [Both]：两条路都开。
 *
 * 两种方式共用同一份应用目录（固定项，最多 6 个），选择结果也走同一条启动路径。
 */
internal enum class TriggerMode(val storedValue: Int) {
    Fan(0),
    SideBar(1),
    Both(2),
    ;

    val fanActive: Boolean
        get() = this != SideBar

    val sideBarActive: Boolean
        get() = this != Fan

    companion object {
        fun fromStoredValue(value: Int): TriggerMode =
            entries.firstOrNull { it.storedValue == value } ?: ModulePreferences.DEFAULT_TRIGGER_MODE
    }
}
