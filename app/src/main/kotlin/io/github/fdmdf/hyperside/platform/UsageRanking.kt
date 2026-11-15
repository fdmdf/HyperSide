package io.github.fdmdf.hyperside.platform

/**
 * 把两路「使用频率」合成一张名次表。
 *
 * 两路数据不是同一种量纲，不能相加：
 * - 系统统计（`UsageStatsManager`）是近 30 天的前台**毫秒数**，覆盖整机，但可能整份读不到；
 * - 本地记录是本模块里点开过的**次数**，只有本模块看得到的应用，但一定读得到。
 *
 * 因此分两档：有系统数据的先按毫秒排，没有系统数据但有本地记录的接在后面按次数排。
 * 这样在系统统计正常时结果与上一版完全一致，读不到时也不会退化成字母表。
 *
 * 名次允许并列：同毫秒数 / 同次数的应用拿到同一个名次，
 * [SideBarOrder.merge] 用的是稳定排序，于是并列项自然保持传进去的名称顺序。
 */
internal object UsageRanking {
    /**
     * @param systemForegroundMs 包名 → 统计窗口内的前台毫秒数；<= 0 视为没有数据
     * @param launches 包名 → 本地记录的启动次数
     * @param lastUsedMs 包名 → 本地记录的最后使用时间，仅用于同次数时区分先后
     * @return 包名 → 名次（0 最常用）。没有出现在返回值里的，交给调用方按名称排在最后。
     */
    fun rank(
        systemForegroundMs: Map<String, Long>,
        launches: Map<String, Int>,
        lastUsedMs: Map<String, Long> = emptyMap(),
    ): Map<String, Int> {
        val scored = ArrayList<Scored>(systemForegroundMs.size + launches.size)
        for ((key, milliseconds) in systemForegroundMs) {
            if (key.isEmpty() || milliseconds <= 0L) continue
            scored += Scored(key, TIER_SYSTEM, milliseconds, (launches[key] ?: 0).toLong())
        }
        for ((key, count) in launches) {
            if (key.isEmpty() || count <= 0) continue
            // 系统统计里已有这条：以毫秒为准，次数只作同毫秒时的秩序。
            if ((systemForegroundMs[key] ?: 0L) > 0L) continue
            scored += Scored(key, TIER_LOCAL, count.toLong(), lastUsedMs[key] ?: 0L)
        }
        if (scored.isEmpty()) return emptyMap()
        scored.sortWith(
            compareBy<Scored> { it.tier }
                .thenByDescending { it.primary }
                .thenByDescending { it.secondary }
                .thenBy { it.key },
        )
        val rank = HashMap<String, Int>(scored.size)
        var index = -1
        var previous: Scored? = null
        for (item in scored) {
            val prev = previous
            // 同档同数值：并列，共用名次，交给稳定排序保持名称顺序。
            val tie = prev != null && item.tier == prev.tier && item.primary == prev.primary &&
                item.secondary == prev.secondary
            if (!tie) index++
            rank[item.key] = index
            previous = item
        }
        return rank
    }

    private const val TIER_SYSTEM = 0
    private const val TIER_LOCAL = 1

    private data class Scored(
        val key: String,
        val tier: Int,
        val primary: Long,
        val secondary: Long,
    )
}
