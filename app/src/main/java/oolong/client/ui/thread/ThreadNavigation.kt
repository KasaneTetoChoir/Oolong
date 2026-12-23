package oolong.client.ui.thread

import oolong.client.data.thread.ThreadQuery
import oolong.client.data.thread.ThreadSort
import oolong.client.model.ThreadSummary
import oolong.client.model.threadId
import oolong.client.navigation.Navigator
import oolong.client.navigation.ThreadKey

/**
 * Opens [thread]. The page shows what the list knows about it until its first page loads, as the
 * list keeps the thread in the app's cache.
 */
fun Navigator.navigateToThread(thread: ThreadSummary, key: ThreadKey = thread.key()) {
    navigate(key)
}

/** Where opening [this] thread from a list goes. */
fun ThreadSummary.key() = ThreadKey(threadId, forum.id)

/**
 * What the page opened at this key asks for: in its own order if it has one, otherwise in
 * [defaultSort], or from the oldest floor when it opens at a floor.
 */
fun ThreadKey.query(defaultSort: ThreadSort = ThreadSort.OldestFirst) = ThreadQuery(
    threadId = threadId,
    sort = sortType?.let { sort -> ThreadSort.entries.firstOrNull { it.value == sort } }
        // A saved copy has no server's pick
        ?: defaultSort.takeIf { postId == 0L && !(offline && it == ThreadSort.Hottest) }
        ?: ThreadSort.OldestFirst,
    seeLz = seeLz,
    forumId = forumId,
    fromStore = from == ThreadPageFrom.FROM_STORE,
    offline = offline,
)
