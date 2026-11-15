package io.github.fdmdf.hyperside.platform

import io.github.fdmdf.hyperside.platform.UsageRanking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 两路使用数据的合并规则。
 *
 * 关键约束只有两条：
 * 1. 系统统计可用时，名次完全由它决定（与上一版行为一致，不因新增本地记录而改变手感）；
 * 2. 系统统计整体读不到时，本地记录接管，排序不能退化成名称。
 */
class UsageRankingTest {
    @Test
    fun systemForegroundTimeDecidesOrderWhenAvailable() {
        val rank =
            UsageRanking.rank(
                systemForegroundMs = mapOf("com.short" to 1_000L, "com.long" to 90_000L),
                launches = mapOf("com.short" to 30),
            )
        assertEquals(0, rank["com.long"])
        assertEquals(1, rank["com.short"])
    }

    @Test
    fun localHistoryTakesOverWhenSystemStatsAreEmpty() {
        val rank =
            UsageRanking.rank(
                systemForegroundMs = emptyMap(),
                launches = mapOf("com.a" to 2, "com.b" to 9, "com.c" to 5),
            )
        assertEquals(0, rank["com.b"])
        assertEquals(1, rank["com.c"])
        assertEquals(2, rank["com.a"])
    }

    @Test
    fun localOnlyPackagesGoAfterSystemRankedOnes() {
        val rank =
            UsageRanking.rank(
                systemForegroundMs = mapOf("com.system" to 10L),
                launches = mapOf("com.local" to 99),
            )
        assertEquals(0, rank["com.system"])
        assertEquals(1, rank["com.local"])
    }

    @Test
    fun equalValuesShareRankSoNameOrderSurvivesStableSort() {
        val rank =
            UsageRanking.rank(
                systemForegroundMs = mapOf("com.a" to 5_000L, "com.b" to 5_000L),
                launches = emptyMap(),
            )
        // 并列拿同一个名次：SideBarOrder 是稳定排序，并列项会保持传进去的名称顺序。
        assertEquals(0, rank["com.a"])
        assertEquals(0, rank["com.b"])
    }

    @Test
    fun zeroOrNegativeSamplesAreIgnored() {
        val rank =
            UsageRanking.rank(
                systemForegroundMs = mapOf("com.zero" to 0L, "com.real" to 1L),
                launches = mapOf("com.none" to 0, "com.picked" to 1),
            )
        assertEquals(setOf("com.real", "com.picked"), rank.keys)
        assertEquals(0, rank["com.real"])
        assertEquals(1, rank["com.picked"])
    }

    @Test
    fun emptyInputsProduceEmptyRank() {
        assertTrue(UsageRanking.rank(emptyMap(), emptyMap()).isEmpty())
    }

    @Test
    fun lastUsedBreaksCountTiesInLocalTier() {
        val rank =
            UsageRanking.rank(
                systemForegroundMs = emptyMap(),
                launches = mapOf("com.older" to 4, "com.newer" to 4),
                lastUsedMs = mapOf("com.older" to 100L, "com.newer" to 900L),
            )
        assertEquals(0, rank["com.newer"])
        assertEquals(1, rank["com.older"])
    }
}
