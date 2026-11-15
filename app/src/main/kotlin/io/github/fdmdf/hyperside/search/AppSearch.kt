package io.github.fdmdf.hyperside.search

/**
 * 一条命中。
 *
 * [index] 是它在**原列表**里的下标（侧边条的顺序就是置顶 + 使用频率），
 * 排序只在"档位"这一层动，同档内保持原顺序，所以搜索结果不会打乱用户熟悉的次序。
 *
 * [range] 是名称里被命中的那一段（闭区间），供绘制层做高亮；命中来自拼音时为 null——
 * 拼音和名称不是同一串字符，硬对应只会指错位置。
 */
internal data class SearchHit(
    val index: Int,
    val tier: Int,
    val range: IntRange? = null,
)

/**
 * 侧边条搜索的匹配规则。
 *
 * 三路并行，同一个输入串一起比，不需要用户切模式：
 *
 * | 输入 | 命中 | 档位 |
 * |---|---|---|
 * | `微` | 微信、微博 | 名称完全相等 → 前缀 → 包含 |
 * | `weixin` | 微信 | 全拼前缀 → 全拼包含 |
 * | `wx` | 微信、微信读书 | 首字母前缀 → 首字母包含 |
 *
 * 档位就是优先级：数字越小越靠前。全部是纯函数，不碰 Android，可单测。
 */
internal object AppSearch {
    /** 结果上限：再多也只是一屏一屏翻，没必要把整份目录都排一遍。 */
    const val MAX_RESULTS = 60

    const val TIER_NAME_EXACT = 0
    const val TIER_NAME_PREFIX = 1
    const val TIER_NAME_CONTAINS = 2
    const val TIER_PINYIN_PREFIX = 3
    const val TIER_INITIALS_PREFIX = 4
    const val TIER_LOOSE_CONTAINS = 5

    /**
     * 输入归一：去首尾空白、逐字符小写、剔掉中间的空格。
     *
     * 空格要剔：拼音全拼里没有空格，用户却常按词分开敲（`wei xin`），
     * 不剔就永远匹配不上。
     */
    fun normalize(raw: String): String {
        if (raw.isEmpty()) return ""
        val out = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch.isWhitespace()) continue
            out.append(ch.lowercaseChar())
        }
        return out.toString()
    }

    /**
     * 按一个输入串搜。
     *
     * 返回按「档位 → 原下标」排序的结果；[rawQuery] 归一后为空时返回空表
     * （空查询应该显示完整列表，不该显示"没有匹配"）。
     */
    fun search(
        keys: List<SearchKeys>,
        rawQuery: String,
        limit: Int = MAX_RESULTS,
    ): List<SearchHit> {
        val query = normalize(rawQuery)
        if (query.isEmpty()) return emptyList()
        val hits = ArrayList<SearchHit>(minOf(keys.size, limit))
        for (index in keys.indices) {
            val key = keys[index]
            val tier = tierOf(key, query) ?: continue
            hits.add(
                SearchHit(
                    index = index,
                    tier = tier,
                    range = if (tier <= TIER_NAME_CONTAINS) labelRange(key.name, query) else null,
                ),
            )
        }
        // 显式按 (档位, 原下标) 排：不依赖排序算法的稳定性，跨实现都一致。
        hits.sortWith(compareBy({ it.tier }, { it.index }))
        return if (hits.size > limit) ArrayList(hits.subList(0, limit)) else hits
    }

    /**
     * 首字母轨道用：按分组字母取一组应用。
     *
     * [letter] 为 `#` 时取"首字母不是字母"的那些（纯数字、符号开头）。
     */
    fun searchByLeading(
        keys: List<SearchKeys>,
        letter: Char?,
        limit: Int = MAX_RESULTS,
    ): List<SearchHit> {
        val target = letter?.lowercaseChar() ?: return emptyList()
        val hits = ArrayList<SearchHit>(minOf(keys.size, limit))
        for (index in keys.indices) {
            val leading = keys[index].leading
            val matched = if (target == '#') leading == null else leading == target
            if (matched) hits.add(SearchHit(index = index, tier = 0))
        }
        return if (hits.size > limit) ArrayList(hits.subList(0, limit)) else hits
    }

    /** 轨道上要画的字母：只列出真有应用的，避免 26 个格里大半是死的。 */
    fun leadingLetters(keys: List<SearchKeys>): Set<Char> {
        val out = HashSet<Char>(8)
        for (key in keys) {
            val leading = key.leading
            out.add(if (leading == null) '#' else leading.uppercaseChar())
        }
        return out
    }

    private fun tierOf(key: SearchKeys, query: String): Int? {
        if (key.name == query) return TIER_NAME_EXACT
        if (key.name.startsWith(query)) return TIER_NAME_PREFIX
        if (key.name.contains(query)) return TIER_NAME_CONTAINS
        if (key.pinyin.startsWith(query)) return TIER_PINYIN_PREFIX
        if (key.initials.startsWith(query)) return TIER_INITIALS_PREFIX
        if (key.pinyin.contains(query) || key.initials.contains(query)) return TIER_LOOSE_CONTAINS
        return null
    }

    private fun labelRange(name: String, query: String): IntRange? {
        val start = name.indexOf(query)
        if (start < 0 || query.isEmpty()) return null
        return start until (start + query.length)
    }
}
