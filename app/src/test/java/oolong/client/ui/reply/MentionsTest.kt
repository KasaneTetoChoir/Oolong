package oolong.client.ui.reply

import oolong.client.model.User
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MentionsTest {
    private fun user(name: String, portrait: String = "tb.1.abc") = User(id = 1, name = name, nameShow = "", portrait = portrait)

    @Test
    fun `an @ being typed is found up to the cursor`() {
        assertEquals(MentionQuery(3, "qi"), mentionQuery("hi @qi", 6))
        assertEquals(MentionQuery(0, ""), mentionQuery("@", 1))
        assertEquals(MentionQuery(1, "名字"), mentionQuery("，@名字", 4))
    }

    @Test
    fun `addresses, spaces and finished mentions are not an @ being typed`() {
        assertNull(mentionQuery("a@b.com", 7))
        assertNull(mentionQuery("@qi ling", 8))
        assertNull(mentionQuery("#(at, tb.1.abc, 名字) ", 19))
        assertNull(mentionQuery("", 0))
    }

    @Test
    fun `a mention is written with the portrait and the shown name`() {
        assertEquals("#(at, tb.1.abc, 名字)", MentionCode.of(user("名字", "tb.1.abc?t=1700000000")))
        assertEquals("#(at, tb.1.abc, 显示)", MentionCode.of(User(id = 1, name = "名字", nameShow = "显示", portrait = "tb.1.abc")))
    }

    @Test
    fun `names that would break the code have no mention`() {
        assertNull(MentionCode.of(user("a,b")))
        assertNull(MentionCode.of(user("a(b)")))
        assertNull(MentionCode.of(user("名字", portrait = "")))
    }

    @Test
    fun `participants are listed once, with their first role, without the viewer`() {
        val lz = User(id = 1, name = "a", nameShow = "", portrait = "p1")
        val other = User(id = 2, name = "b", nameShow = "", portrait = "p2")
        val me = User(id = 3, name = "c", nameShow = "", portrait = "p3")
        val listed = participants(sequenceOf(lz to "楼主", other to "2 楼", lz to "3 楼", me to "4 楼"), viewerId = 3)
        assertEquals(listOf(MentionCandidate(lz, "楼主"), MentionCandidate(other, "2 楼")), listed)
    }
}
