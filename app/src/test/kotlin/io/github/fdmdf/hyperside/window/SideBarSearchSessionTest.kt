package io.github.fdmdf.hyperside.window

import io.github.fdmdf.hyperside.search.SearchKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 搜索输入状态：上屏、候选串、退格、字母轨道。
 *
 * 这里的每一条都对应一个真实动作（敲字、选词、退格、按字母跳），
 * 边界错了用户看到的就是"字打不上去"或"删不掉"，装配到真机上很难查。
 */
class SideBarSearchSessionTest {
    private val keys =
        listOf(
            SearchKeys.of("微信") { "wēi xìn" },
            SearchKeys.of("微博") { "wēi bó" },
            SearchKeys.of("支付宝") { "zhī fù bǎo" },
        )

    @Test
    fun commitTextAppendsToQuery() {
        val session = SideBarSearchSession()
        session.append("微")
        session.append("信")
        assertEquals("微信", session.query)
        assertTrue(session.isActive)
    }

    @Test
    fun composingTextTakesPartInFiltering() {
        val session = SideBarSearchSession()
        session.setComposing("weixin")
        assertEquals("weixin", session.filterText())
        assertEquals(listOf(0), session.hits(keys).map { it.index })
    }

    @Test
    fun committingComposingReplacesIt() {
        val session = SideBarSearchSession()
        session.setComposing("wei")
        session.append("微")
        assertEquals("微", session.query)
        // 上屏后候选串必须清空，否则过滤串里会留着"微wei"这种拼不上的东西。
        assertEquals("微", session.filterText())
        assertEquals(0, session.composingLength)
        session.setComposing("xin")
        assertEquals("微xin", session.filterText())
        assertEquals(3, session.composingLength)
    }

    @Test
    fun backspaceDropsLastCharacter() {
        val session = SideBarSearchSession()
        session.append("微信")
        assertTrue(session.backspace())
        assertEquals("微", session.query)
    }

    @Test
    fun backspaceOnEmptyQueryDoesNothing() {
        val session = SideBarSearchSession()
        assertFalse(session.backspace())
        assertEquals("", session.query)
    }

    @Test
    fun backspaceDropsComposingBeforeQuery() {
        val session = SideBarSearchSession()
        session.append("微")
        session.setComposing("xin")
        assertTrue(session.backspace())
        assertEquals("xi", session.composing)
        assertEquals("微", session.query)
    }

    @Test
    fun queryIsClampedToReasonableLength() {
        val session = SideBarSearchSession()
        repeat(40) { session.append("a") }
        assertEquals(32, session.query.length)
    }

    @Test
    fun letterModeClearsTypedQuery() {
        val session = SideBarSearchSession()
        session.append("微")
        session.setLetter('w')
        assertEquals("", session.query)
        assertEquals("首字母 W", session.displayText())
        assertEquals(listOf(0, 1), session.hits(keys).map { it.index })
    }

    @Test
    fun backspaceLeavesLetterMode() {
        val session = SideBarSearchSession()
        session.setLetter('w')
        assertTrue(session.backspace())
        assertNull(session.letter)
        assertFalse(session.isActive)
    }

    @Test
    fun emptyQueryYieldsNoHits() {
        val session = SideBarSearchSession()
        assertFalse(session.isActive)
        assertTrue(session.hits(keys).isEmpty())
    }
}
