package io.github.fdmdf.hyperside.search

import java.text.Normalizer

/**
 * 一个应用名在搜索里用到的三路键。
 *
 * 侧边条的搜索要同时认「名称」「拼音全拼」「拼音首字母」：
 * `微` / `weixin` / `wx` 都应该找到微信。三路共用同一份 [label]，
 * 但比较时各有各的字符串，所以在这里一次性折好、缓存起来，
 * 输入时只做内存比较，不再碰转写器。
 *
 * [name] 是**逐字符小写**后的名称，长度与 [label] 严格一致——命中位置要拿来
 * 画高亮，若用 `String.lowercase()`，某些字符（如 `İ`）折完会变长，
 * 下标就和原串对不上了。
 */
internal data class SearchKeys(
    val label: String,
    val name: String,
    /** 全拼（小写、无分隔），例如「微信」→ `weixin`；转写不可用时为空串。 */
    val pinyin: String,
    /** 首字母（小写），例如「微信」→ `wx`。 */
    val initials: String,
) {
    /**
     * 首字母轨道的分组字母（小写）。
     *
     * 中文取拼音首个字母，英文取名称首字母；两者都拿不到（纯数字、符号开头）时返回 null，
     * 归到轨道的 `#` 组。
     */
    val leading: Char?
        get() {
            pinyin.firstOrNull()?.let { if (it in 'a'..'z') return it }
            val first = name.firstOrNull() ?: return null
            val lower = first.lowercaseChar()
            return if (lower in 'a'..'z') lower else null
        }

    companion object {
        /** 不接转写器时的默认实现：只有名称可用，拼音两路静默失效。 */
        val NAME_ONLY: (String) -> String = { "" }

        /**
         * 折出三路键。
         *
         * [latin] 负责把名称转成「空格分隔的拉丁音节」（如 `wēi xìn`），
         * 由 `PinyinTransliterator` 提供；单测里传一个假实现即可，
         * 这样拼音逻辑本身不依赖 Android 的 ICU。
         */
        fun of(label: String, latin: (String) -> String = NAME_ONLY): SearchKeys {
            val syllables = syllablesOf(latin(label))
            return SearchKeys(
                label = label,
                name = foldName(label),
                pinyin = syllables.joinToString(separator = ""),
                initials = syllables.mapNotNull { it.firstOrNull() }.joinToString(separator = ""),
            )
        }

        /**
         * 名称折叠：逐字符小写，**保持长度不变**（见类注释）。
         */
        private fun foldName(label: String): String {
            if (label.isEmpty()) return ""
            val out = StringBuilder(label.length)
            for (ch in label) out.append(ch.lowercaseChar())
            return out.toString()
        }

        /**
         * 把转写结果切成音节。
         *
         * `Han-Latin` 会在每个汉字之间插空格（`wēi xìn`），英文单词本来就有空格，
         * 两者都能靠"按非字母数字切分"得到正确音节。
         *
         * 先做一次 NFD 把声调拆成**组合字符**再丢掉，而不是让它们充当分隔符：
         * `wēi` 里那个声调符号夹在 `e` 和 `i` 之间，若按"非字母即分隔"处理，
         * 音节会被切成 `we` + `i`，首字母就变成 `wi`——搜 `wx` 永远搜不到微信。
         * 同步做 ASCII 化，也覆盖了不同 ROM 上 ICU 数据版本不一致、转写器没带上
         * `Latin-ASCII` 的情况。
         */
        private fun syllablesOf(latin: String): List<String> {
            if (latin.isEmpty()) return emptyList()
            val plain = stripMarks(latin)
            val out = ArrayList<String>(8)
            val current = StringBuilder(16)
            for (raw in plain) {
                val ch = raw.lowercaseChar()
                if (ch in 'a'..'z' || ch in '0'..'9') {
                    current.append(ch)
                } else if (current.isNotEmpty()) {
                    out.add(current.toString())
                    current.setLength(0)
                }
            }
            if (current.isNotEmpty()) out.add(current.toString())
            return out
        }

        /** NFD 之后剔掉组合用的声调符号，留下纯拉丁字符。 */
        private fun stripMarks(text: String): String {
            val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
            val out = StringBuilder(decomposed.length)
            for (ch in decomposed) {
                if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
                out.append(ch)
            }
            return out.toString()
        }
    }
}
