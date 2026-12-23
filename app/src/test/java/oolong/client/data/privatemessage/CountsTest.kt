package oolong.client.data.privatemessage

import oolong.client.model.UnreadCounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CountsTest {
    @Test
    fun `a counters message gives the inbox's counts`() {
        val json = """{"fans":1,"replyme":2,"atme":3,"zan":4,"feed":0,"gift":0,"ueg":[],"absmsg":[],"godfeed":1}"""
        assertEquals(UnreadCounts(replies = 2, mentions = 3, likes = 4, fans = 1), parseCounts(json))
    }

    @Test
    fun `missing counts are none, and what is not JSON gives nothing`() {
        assertEquals(UnreadCounts(replies = 5), parseCounts("""{"replyme":5}"""))
        assertNull(parseCounts("not json"))
    }

    @Test
    fun `a read receipt gives the id read up to`() {
        assertEquals(385521543663L, readReceipt("""{"eventId":22001,"eventParam":{"groupId":113689889,"readMsgId":385521543663}}"""))
        assertNull(readReceipt("""{"eventId":22001}"""))
    }
}
