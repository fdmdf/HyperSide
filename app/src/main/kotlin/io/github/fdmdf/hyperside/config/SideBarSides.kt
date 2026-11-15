package io.github.fdmdf.hyperside.config

/**
 * 侧边条显示在哪一侧。
 *
 * 以前侧边条复用了扇形的「触发位置」（leftCornerEnabled / rightCornerEnabled），
 * 结果是"只想在右边留把手，又想在左下角留扇形"这种组合做不到，而且仅扇形时
 * 侧边条的开关语义也跟着扇形的角位走，容易误判。现在拆成独立一项。
 *
 * 注意这里管的是**把手窗口出现在哪边**；扇形仍然只认「触发位置」。
 */
internal enum class SideBarSides(
    val storedValue: Int,
    val left: Boolean,
    val right: Boolean,
) {
    Left(0, left = true, right = false),
    Right(1, left = false, right = true),
    Both(2, left = true, right = true),
    ;

    companion object {
        fun fromStoredValue(value: Int): SideBarSides =
            entries.firstOrNull { it.storedValue == value } ?: ModulePreferences.DEFAULT_SIDEBAR_SIDES
    }
}
