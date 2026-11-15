package io.github.fdmdf.hyperside.platform

/**
 * 侧边条条目的排序规则。
 *
 * 侧边条不再是"只显示用户置顶的那几条"：置顶项按用户排的顺序放在最前面，
 * 其余应用按使用频率补齐。这样只置顶 3 个应用的人，也能在列表里翻到整机应用，
 * 而不必先把 12 个格子填满。
 *
 * 单独抽成纯函数是为了能测：目录本身要碰 PackageManager / 图标，
 * 但"先置顶、再按频率、去重、截断"这段顺序逻辑不该依赖 Android。
 */
internal object SideBarOrder {
    /**
     * @param pinnedKeys 用户置顶的应用（顺序即展示顺序）
     * @param allKeys 全部可启动应用，已按名称排好序（同频率时按它稳定排序）
     * @param rank 包名 → 使用频率名次（0 最常用）；没有记录的排到最后
     * @param limit 总条数上限
     */
    fun merge(
        pinnedKeys: List<String>,
        allKeys: List<String>,
        rank: Map<String, Int>,
        limit: Int,
    ): List<String> {
        if (limit <= 0) return emptyList()
        val seen = HashSet<String>(pinnedKeys.size + allKeys.size)
        val ordered = ArrayList<String>(minOf(pinnedKeys.size + allKeys.size, limit))
        for (key in pinnedKeys) {
            if (key.isEmpty() || !seen.add(key)) continue
            ordered += key
            if (ordered.size >= limit) return ordered
        }
        val rest = ArrayList<String>(allKeys.size)
        for (key in allKeys) {
            if (key.isEmpty() || !seen.add(key)) continue
            rest += key
        }
        // 稳定排序：同一频率段（含"从未使用"）保持传进来的名称顺序。
        rest.sortWith(compareBy { rank[it] ?: Int.MAX_VALUE })
        for (key in rest) {
            ordered += key
            if (ordered.size >= limit) break
        }
        return ordered
    }
}
