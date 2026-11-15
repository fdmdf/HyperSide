package io.github.fdmdf.hyperside.window

import io.github.fdmdf.hyperside.search.AppSearch
import io.github.fdmdf.hyperside.search.SearchHit
import io.github.fdmdf.hyperside.search.SearchKeys

/**
 * 侧边条搜索的文本状态。
 *
 * 只装"用户敲了什么"，不碰绘制、不碰窗口——这样查询编辑、候选串、字母轨道
 * 这些容易出错的边界都能在单测里盯住，View 那边只剩下画画。
 *
 * 三份状态各有来源：
 * - [query]：已上屏的文字（输入法 commit 进来的）；
 * - [composing]：输入法**还没确定**的候选串（拼音串），一样参与过滤，
 *   于是中文输入到一半就能看到结果在动，而不是等上屏才跳；
 * - [letter]：键盘弹不出来时，右侧 A–Z 轨道选中的分组字母。
 *
 * 三者互斥地影响结果：有 [letter] 时按字母分组取，否则按 [query] + [composing] 匹配。
 */
internal class SideBarSearchSession {
    var query: String = ""
        private set

    var composing: String = ""
        private set

    var letter: Char? = null
        private set

    /** 输入框是否已经有内容（决定显示占位提示还是实际文字）。 */
    val isActive: Boolean
        get() = query.isNotEmpty() || composing.isNotEmpty() || letter != null

    /**
     * 实际参与过滤的串：已上屏文字 + 候选串。
     *
     * 输入法把拼音放在 [composing] 里，用户看到的是 `weixin`，匹配也应该按它来，
     * 否则中文输入过程中列表一直不动，直到上屏才跳一次。
     */
    fun filterText(): String = query + composing

    /** 输入框要显示的文字：字母轨道模式下换成"首字母 X"。 */
    fun displayText(): String {
        letter?.let { return "首字母 " + it.uppercaseChar() }
        return filterText()
    }

    /** 候选串在显示文字里的末尾长度：绘制层用它给候选段加下划线。 */
    val composingLength: Int
        get() = if (letter != null) 0 else composing.length

    fun setQuery(value: String) {
        query = clamp(value)
        composing = ""
        letter = null
    }

    /** 输入法上屏：接到已上屏文字后面。 */
    fun append(text: String) {
        if (text.isEmpty()) return
        query = clamp(query + text)
        composing = ""
        letter = null
    }

    fun setComposing(text: String) {
        composing = clamp(text)
        letter = null
    }

    /** 硬件退格。返回是否真的删掉了字符（没有可删的就不要重排列表）。 */
    fun backspace(): Boolean {
        if (letter != null) {
            letter = null
            return true
        }
        if (composing.isNotEmpty()) {
            // 输入法通常自己会重设候选串，这里兜住不发的机型。
            composing = composing.dropLast(1)
            return true
        }
        if (query.isEmpty()) return false
        query = query.dropLast(1)
        return true
    }

    /** 轨道选中某个字母；清掉文字，两种输入不混着用。 */
    fun setLetter(value: Char?) {
        letter = value
        query = ""
        composing = ""
    }

    fun reset() {
        query = ""
        composing = ""
        letter = null
    }

    /**
     * 当前结果。查询为空且没有选中字母时返回空表——那代表"显示完整列表"，
     * 不该画成"没有匹配"。
     */
    fun hits(keys: List<SearchKeys>): List<SearchHit> {
        letter?.let { return AppSearch.searchByLeading(keys, it) }
        return AppSearch.search(keys, filterText())
    }

    private fun clamp(value: String): String =
        if (value.length <= MAX_LENGTH) value else value.substring(0, MAX_LENGTH)

    private companion object {
        /** 查询上限：再长也没有意义，只是白占内存与绘制时间。 */
        const val MAX_LENGTH = 32
    }
}
