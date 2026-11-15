package io.github.fdmdf.hyperside.platform

import io.github.fdmdf.hyperside.platform.UsageHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本地使用记录的编解码与淘汰规则。
 *
 * 这份记录是"系统统计读不到时"的唯一排序依据，编码一旦有偏差，
 * 表现是排序莫名其妙地回退到名称——很难从现象反推，所以边界要在这里钉住。
 */
class UsageHistoryTest {
    @Test
    fun encodeThenDecodeKeepsEveryField() {
        val entries =
            mapOf(
                "com.a" to UsageHistory.Entry(count = 3, lastUsedMs = 1_000L),
                "com.b" to UsageHistory.Entry(count = 17, lastUsedMs = 2_000L),
            )
        assertEquals(entries, UsageHistory.decode(UsageHistory.encode(entries)))
    }

    @Test
    fun encodeOrdersByCountThenRecency() {
        val raw =
            UsageHistory.encode(
                mapOf(
                    "com.old" to UsageHistory.Entry(count = 2, lastUsedMs = 5_000L),
                    "com.hot" to UsageHistory.Entry(count = 9, lastUsedMs = 1_000L),
                    "com.new" to UsageHistory.Entry(count = 2, lastUsedMs = 9_000L),
                ),
            )
        assertEquals(listOf("com.hot", "com.new", "com.old"), raw.lines().map { it.substringBefore(',') })
    }

    @Test
    fun recordIncrementsAndStampsTime() {
        val first = UsageHistory.record(emptyMap(), "com.a", 100L)
        val second = UsageHistory.record(first, "com.a", 200L)
        assertEquals(UsageHistory.Entry(count = 2, lastUsedMs = 200L), second["com.a"])
    }

    @Test
    fun recordIgnoresBlankPackageName() {
        val entries = mapOf("com.a" to UsageHistory.Entry(count = 1, lastUsedMs = 1L))
        assertEquals(entries, UsageHistory.record(entries, "  ", 500L))
        assertEquals(entries, UsageHistory.record(entries, "", 500L))
    }

    @Test
    fun recordTrimsLeastUsedEntriesBeyondCapacity() {
        var entries = emptyMap<String, UsageHistory.Entry>()
        // 先把一条刷成常客，再灌满其余名额。
        repeat(5) { index -> entries = UsageHistory.record(entries, "com.keep", index.toLong()) }
        for (index in 0 until UsageHistory.MAX_ENTRIES) {
            entries = UsageHistory.record(entries, "com.fill" + index, 1_000L + index)
        }
        assertEquals(UsageHistory.MAX_ENTRIES, entries.size)
        assertTrue(entries.containsKey("com.keep"))
        // 最后进来的那条次数只有 1，被淘汰的应该是最早的几条"只点过一次"的记录。
        assertTrue(entries.containsKey("com.fill" + (UsageHistory.MAX_ENTRIES - 1)))
        assertEquals(false, entries.containsKey("com.fill0"))
    }

    @Test
    fun decodeDropsMalformedLinesInsteadOfFailing() {
        val raw = "com.a,3,1000\nbroken-line\ncom.b,x,2000\ncom.c,4,not-a-time\n,5,3000\ncom.d,0,4000"
        val decoded = UsageHistory.decode(raw)
        assertEquals(setOf("com.a"), decoded.keys)
        assertEquals(UsageHistory.Entry(count = 3, lastUsedMs = 1_000L), decoded["com.a"])
    }

    @Test
    fun decodeMergesDuplicatePackages() {
        val decoded = UsageHistory.decode("com.a,2,1000\ncom.a,5,900")
        assertEquals(UsageHistory.Entry(count = 5, lastUsedMs = 1_000L), decoded["com.a"])
    }

    @Test
    fun decodeHandlesEmptyAndNull() {
        assertTrue(UsageHistory.decode(null).isEmpty())
        assertTrue(UsageHistory.decode("").isEmpty())
    }
}
