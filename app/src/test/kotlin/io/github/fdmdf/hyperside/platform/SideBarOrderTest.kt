package io.github.fdmdf.hyperside.platform

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 侧边条列表的组成规则：置顶在前、其余按使用频率补齐。
 *
 * 这是"只置顶三个也能翻到整机应用"的落点，顺序错了用户就得在一堆应用里找自己常用的。
 */
class SideBarOrderTest {
    @Test
    fun pinnedComeFirstInUserOrderAndAreNotDuplicated() {
        val result =
            SideBarOrder.merge(
                pinnedKeys = listOf("com.b", "com.a"),
                allKeys = listOf("com.a", "com.b", "com.c"),
                rank = mapOf("com.a" to 0, "com.b" to 1),
                limit = 10,
            )
        assertEquals(listOf("com.b", "com.a", "com.c"), result)
    }

    @Test
    fun restAreOrderedByUsageRankAndKeepNameOrderForTies() {
        val result =
            SideBarOrder.merge(
                pinnedKeys = emptyList(),
                allKeys = listOf("com.z", "com.y", "com.x", "com.w"),
                rank = mapOf("com.x" to 0, "com.w" to 1),
                limit = 10,
            )
        // x、w 有名次，按名次；z、y 没有记录，保持传进来的名称顺序。
        assertEquals(listOf("com.x", "com.w", "com.z", "com.y"), result)
    }

    @Test
    fun limitTruncatesAfterPinnedAndBlankKeysAreIgnored() {
        val result =
            SideBarOrder.merge(
                pinnedKeys = listOf("com.p", "", "com.q"),
                allKeys = listOf("com.a", "com.b", "com.c"),
                rank = emptyMap(),
                limit = 3,
            )
        assertEquals(listOf("com.p", "com.q", "com.a"), result)
        assertEquals(emptyList<String>(), SideBarOrder.merge(listOf("a"), listOf("b"), emptyMap(), 0))
    }
}
