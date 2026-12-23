package oolong.client.data.forum

import oolong.core.network.protos.Anti
import oolong.core.network.protos.frsPage.ForumInfo
import oolong.core.network.protos.frsPage.FrsPageResponseData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ForumPostingTest {
    @Test
    fun `the reason posting is refused only counts when posting is`() {
        // The server sends a reason even where posting is allowed
        assertNull(FrsPageResponseData(anti = Anti(ifpost = 1, forbid_flag = 1, forbid_info = "登录后才能发贴哦~")).postingRefused())
        assertEquals("你已被封禁", FrsPageResponseData(anti = Anti(ifpost = 0, forbid_info = "你已被封禁")).postingRefused())
    }

    @Test
    fun `a read-only forum refuses with no reason of its own`() {
        assertEquals("", FrsPageResponseData(forum = ForumInfo(is_readonly = "1"), anti = Anti(ifpost = 1)).postingRefused())
    }
}
