package io.github.fdmdf.hyperside.platform

/**
 * 模块自己记的「点开过几次」。
 *
 * 为什么要有这一份：侧边条的排序本来只看 `UsageStatsManager`，可它并非在任何环境下都
 * 读得到——统计被安全中心接管、`OP_GET_USAGE_STATS` 被关掉、或者刚开机还没攒够数据，
 * `queryUsageStats` 都会返回空表。空表不会抛异常，于是排序**静默退化成按名称**，
 * 用户看到的就是"根本没按频率排，从 A 到 Z"。
 *
 * 这份记录不依赖任何权限：侧边条 / 扇形 / 更多面板里真正点开一次就加一。
 * 它在系统统计可用时只作同分时的次序依据，不可用时就是唯一依据——最差情况下
 * 也是"你先点过的排在前面"，而不是字母表。
 *
 * 存储格式刻意做成纯文本：一行一条 `包名,次数,最后使用时间`，编码解码都不碰 Android 类，
 * 单元测试可以直接跑。
 */
internal object UsageHistory {
    /** 一条记录：累计次数 + 最后一次使用时间（毫秒）。 */
    data class Entry(val count: Int, val lastUsedMs: Long)

    /**
     * 上限。侧边条最多列 300 项，这里留 200 条足够覆盖"真正会用的应用"，
     * 又不至于把偏好文件写成一个几百行的怪物（每次点开都要重写一遍）。
     */
    const val MAX_ENTRIES = 200

    /** 单次计数上限：防止某天出现异常调用把次数刷成天文数字，排序仍是它第一。 */
    const val MAX_COUNT = 9_999

    private const val SEPARATOR = '\n'
    private const val FIELD = ','

    /** 按「次数多的在前、同次数最近用过的在前」排序后再写，读的时候就不必再排。 */
    fun encode(entries: Map<String, Entry>): String =
        entries.entries
            .asSequence()
            .filter { it.key.isNotEmpty() && it.value.count > 0 }
            .sortedWith(
                compareByDescending<Map.Entry<String, Entry>> { it.value.count }
                    .thenByDescending { it.value.lastUsedMs }
                    .thenBy { it.key },
            )
            .take(MAX_ENTRIES)
            .joinToString(SEPARATOR.toString()) { (key, value) ->
                key + FIELD + value.count + FIELD + value.lastUsedMs
            }

    /** 坏行直接丢：宁可少一条记录，也不能让整个排序因为一行脏数据失效。 */
    fun decode(raw: String?): Map<String, Entry> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val result = HashMap<String, Entry>()
        for (line in raw.split(SEPARATOR)) {
            if (line.isEmpty()) continue
            val fields = line.split(FIELD)
            if (fields.size != 3) continue
            val key = fields[0]
            if (key.isEmpty()) continue
            val count = fields[1].toIntOrNull() ?: continue
            val lastUsedMs = fields[2].toLongOrNull() ?: continue
            if (count <= 0) continue
            val existing = result[key]
            // 同一包名出现两次：取次数大的，时间取新的。
            result[key] =
                if (existing == null) {
                    Entry(count.coerceAtMost(MAX_COUNT), lastUsedMs)
                } else {
                    Entry(
                        maxOf(existing.count, count).coerceAtMost(MAX_COUNT),
                        maxOf(existing.lastUsedMs, lastUsedMs),
                    )
                }
        }
        return result
    }

    /**
     * 记一次使用。
     *
     * 超过 [MAX_ENTRIES] 时淘汰"次数最少、且最久没用"的那几条——只装得下 200 条时，
     * 留着的应该是用户真正常用的，而不是先来后到。
     */
    fun record(
        current: Map<String, Entry>,
        packageName: String,
        nowMs: Long,
    ): Map<String, Entry> {
        val key = packageName.trim()
        if (key.isEmpty()) return current
        val previous = current[key]
        val updated = HashMap<String, Entry>(current.size + 1)
        updated.putAll(current)
        updated[key] =
            Entry(
                count = ((previous?.count ?: 0) + 1).coerceAtMost(MAX_COUNT),
                lastUsedMs = nowMs,
            )
        if (updated.size <= MAX_ENTRIES) return updated
        val kept =
            updated.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Entry>> { it.value.count }
                        .thenByDescending { it.value.lastUsedMs },
                )
                .take(MAX_ENTRIES)
        return kept.associate { it.key to it.value }
    }
}
