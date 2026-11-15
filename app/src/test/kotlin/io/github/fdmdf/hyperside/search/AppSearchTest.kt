package io.github.fdmdf.hyperside.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 三路匹配（名称 / 全拼 / 首字母）。
 *
 * 这套规则决定"用户敲了字之后列表里剩下谁、谁排第一"，设备上很难逐条核对，
 * 所以把档位、顺序、高亮区间三件事都在这里钉死。
 */
class AppSearchTest {
    /** 假转写器：代替 ICU，输出"空格分隔的带调音节"，正好覆盖切音节与去声调两条分支。 */
    private val latin =
        mapOf(
            "微信" to "wēi xìn",
            "微信读书" to "wēi xìn dú shū",
            "微博" to "wēi bó",
            "微店" to "wēi diàn",
            "网易云音乐" to "wǎng yì yún yīn yuè",
            "金山微盘" to "jīn shān wēi pán",
            "12306" to "12306",
            "Google Maps" to "Google Maps",
        )

    private fun keys(vararg labels: String): List<SearchKeys> =
        labels.map { SearchKeys.of(it) { text -> latin[text].orEmpty() } }

    @Test
    fun foldsSyllablesIntoPinyinAndInitials() {
        val key = SearchKeys.of("微信") { "wēi xìn" }
        assertEquals("weixin", key.pinyin)
        assertEquals("wx", key.initials)
        assertEquals('w', key.leading)
    }

    @Test
    fun keepsNameLengthWhenLowercasing() {
        // 高亮区间用的是折叠后字符串的下标，长度必须与原串一致。
        val key = SearchKeys.of("WeChat")
        assertEquals("wechat", key.name)
        assertEquals("WeChat".length, key.name.length)
    }

    @Test
    fun nameMatchOutranksPinyinAndInitials() {
        val result = AppSearch.search(keys("微店", "微信"), "微")
        assertEquals(listOf(0, 1), result.map { it.index })
        assertEquals(AppSearch.TIER_NAME_PREFIX, result[0].tier)
    }

    @Test
    fun exactNameComesFirstThenPrefix() {
        val result = AppSearch.search(keys("微信读书", "微信"), "微信")
        assertEquals(listOf(1, 0), result.map { it.index })
        assertEquals(AppSearch.TIER_NAME_EXACT, result[0].tier)
        assertEquals(AppSearch.TIER_NAME_PREFIX, result[1].tier)
    }

    @Test
    fun pinyinPrefixFindsChineseNames() {
        val result = AppSearch.search(keys("微信", "微博", "网易云音乐"), "weixin")
        assertEquals(listOf(0), result.map { it.index })
        assertEquals(AppSearch.TIER_PINYIN_PREFIX, result[0].tier)
        // 拼音命中没有可高亮的名称片段。
        assertNull(result[0].range)
    }

    @Test
    fun initialsFindByFirstLetters() {
        val result = AppSearch.search(keys("微信", "微博", "微信读书"), "wx")
        assertEquals(listOf(0, 2), result.map { it.index })
        assertEquals(AppSearch.TIER_INITIALS_PREFIX, result[0].tier)
    }

    @Test
    fun initialsRankBelowPinyinPrefix() {
        // `wei` 既是全拼前缀，也是"微信/微博"的首字母 `w` 前缀——后者必须排后面。
        val result = AppSearch.search(keys("微博", "微信"), "wei")
        assertEquals(listOf(0, 1), result.map { it.index })
        assertTrue(result.all { it.tier == AppSearch.TIER_PINYIN_PREFIX })
    }

    @Test
    fun ignoresCaseAndSpaces() {
        val mixed = AppSearch.search(keys("微信"), " WeI XIn ")
        assertEquals(listOf(0), mixed.map { it.index })
    }

    @Test
    fun reportsHighlightedRangeInOriginalLabel() {
        val result = AppSearch.search(keys("金山微盘"), "微")
        assertEquals(2..2, result[0].range)
    }

    @Test
    fun emptyQueryReturnsNothing() {
        assertTrue(AppSearch.search(keys("微信"), "").isEmpty())
        assertTrue(AppSearch.search(keys("微信"), "   ").isEmpty())
    }

    @Test
    fun respectsResultLimit() {
        val result = AppSearch.search(keys("微店", "微信", "微博"), "微", limit = 2)
        assertEquals(2, result.size)
    }

    @Test
    fun keepsOriginalOrderInsideSameTier() {
        val result = AppSearch.search(keys("微店", "微博", "微信"), "微")
        assertEquals(listOf(0, 1, 2), result.map { it.index })
    }

    @Test
    fun leadingGroupsByFirstLetter() {
        val all = keys("微信", "微博", "网易云音乐", "12306")
        assertEquals(listOf(0, 1, 2), AppSearch.searchByLeading(all, 'w').map { it.index })
        assertEquals(listOf(3), AppSearch.searchByLeading(all, '#').map { it.index })
        assertTrue(AppSearch.searchByLeading(all, 'z').isEmpty())
    }

    @Test
    fun leadingLettersOnlyContainUsedOnes() {
        val all = keys("微信", "12306")
        assertEquals(setOf('W', '#'), AppSearch.leadingLetters(all))
    }

    @Test
    fun digitsSortIntoHashGroup() {
        val key = SearchKeys.of("12306")
        assertNull(key.leading)
    }

    @Test
    fun typelessKeysStillMatchByName() {
        // 转写不可用（pinyin/initials 为空）时，名称匹配照常工作，拼音两路静默失效——
        // 不能因为拼音缺失就让整个搜索变成"没有匹配"。
        val plain = listOf(SearchKeys.of("微信"), SearchKeys.of("支付宝"))
        assertEquals(listOf(0), AppSearch.search(plain, "微").map { it.index })
        assertTrue(AppSearch.search(plain, "wx").isEmpty())
    }
}
