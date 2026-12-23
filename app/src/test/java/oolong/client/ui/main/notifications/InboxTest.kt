package oolong.client.ui.main.notifications

import kotlin.test.Test
import kotlin.test.assertEquals

class InboxTest {
    @Test
    fun `an opened count stays hidden until it changes`() {
        val seen = SeenCounts()
        seen.open(InboxEntry.Replies, 3)

        assertEquals(0, seen.shown(InboxEntry.Replies, 3))
        assertEquals(0, seen.shown(InboxEntry.Replies, 3))
        assertEquals(4, seen.shown(InboxEntry.Replies, 4))
        assertEquals(4, seen.shown(InboxEntry.Replies, 4))
    }

    @Test
    fun `a count the server cleared shows again when it rises back`() {
        val seen = SeenCounts()
        seen.open(InboxEntry.Likes, 2)

        assertEquals(0, seen.shown(InboxEntry.Likes, 0))
        assertEquals(2, seen.shown(InboxEntry.Likes, 2))
    }

    @Test
    fun `opening an entry with nothing new hides nothing later`() {
        val seen = SeenCounts()
        seen.open(InboxEntry.Fans, 0)

        assertEquals(1, seen.shown(InboxEntry.Fans, 1))
    }

    @Test
    fun `links name the lists by number, the replies for anything unknown`() {
        assertEquals(NotificationList.Replies, notificationList(0))
        assertEquals(NotificationList.Mentions, notificationList(1))
        assertEquals(NotificationList.Likes, notificationList(2))
        assertEquals(NotificationList.Replies, notificationList(7))
    }
}
