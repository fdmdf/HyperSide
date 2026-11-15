package io.github.fdmdf.hyperside.search

import android.icu.text.Transliterator

/**
 * 汉字 → 拼音，用系统自带的 ICU 转写器。
 *
 * 为什么不用第三方拼音库：那一套要么塞一张几百 KB 的字典进包，要么按常用字表硬编码，
 * 都会让这个模块的体积和内存白涨一截。`android.icu.text.Transliterator` 是框架自带的，
 * 离线、零依赖，`minSdk 35` 上一定有。
 *
 * 输出是**空格分隔的带调音节**（`wēi xìn`），切音节与去声调由 [SearchKeys] 负责——
 * 只有它知道首字母需要按音节取，这里保持"原样输出"这一个职责。
 *
 * 任何一步失败（个别 ROM 精简了 ICU 数据）都返回空串：拼音两路静默失效，
 * 名称匹配照常工作，搜索不会因为转写不可用而整个坏掉。
 */
internal object PinyinTransliterator {
    private const val ID = "Han-Latin; Latin-ASCII"

    private val holder: Lazy<Transliterator?> = lazy {
        runCatching { Transliterator.getInstance(ID) }.getOrNull()
    }

    fun latin(text: String): String {
        if (text.isEmpty()) return ""
        val transliterator = holder.value ?: return ""
        return runCatching { transliterator.transliterate(text) }.getOrDefault("")
    }

    /** 转写器是否可用；诊断日志用。 */
    fun available(): Boolean = holder.value != null
}

/**
 * 名称 → 三路键的进程内缓存。
 *
 * 侧边条目录最多几百项，每次进搜索都重新转写一遍是几十毫秒的主线程开销。
 * 这里按**名称**缓存：同一个应用在侧边条、扇形、更多面板里是同一份键，
 * 换一份目录也不用重算。
 *
 * 目录在后台线程构建时顺手调一次 [warm]，真正进搜索时这里只剩 map 查表。
 */
internal object AppSearchIndex {
    private const val MAX_ENTRIES = 900

    /** 访问序 LRU：装得下整机应用还有富余，超了淘汰最久没用的。 */
    private val cache =
        object : LinkedHashMap<String, SearchKeys>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SearchKeys>?): Boolean =
                size > MAX_ENTRIES
        }

    /** 转写器不可用时只折名称；这时拼音两路天然为空，不需要额外分支。 */
    @Synchronized
    fun keys(label: String): SearchKeys =
        cache.getOrPut(label) { SearchKeys.of(label, PinyinTransliterator::latin) }

    @Synchronized
    fun keys(labels: List<String>): List<SearchKeys> = labels.map { keys(it) }

    /** 后台线程预热：目录构建完之后调一次，主线程进搜索时就不会有转写开销。 */
    fun warm(labels: List<String>) {
        if (labels.isEmpty()) return
        keys(labels)
    }
}
