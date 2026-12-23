package oolong.client.data.history

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import oolong.client.arch.ApplicationScope
import oolong.client.data.history.Incognito
import oolong.client.database.HistoryDao
import oolong.client.database.HistoryEntity
import oolong.client.model.Post
import oolong.client.model.PostContent
import oolong.client.model.ThreadDetail
import oolong.client.model.ThreadHistoryInfoBean
import oolong.client.util.StringUtil
import javax.inject.Inject

/** Where the user was in a thread: at post [postId], floor [floor], among its author's floors alone if [seeLz]. */
data class ReadPlace(val postId: Long, val floor: Int, val seeLz: Boolean)

/** The browsing history of threads, which remembers where in a thread the user was. */
fun interface ThreadHistory {
    /**
     * Remembers a visit to [thread], read up to [readUpTo], [inOrder] if oldest first; [firstPost]
     * gives it a picture if it has one, and [replies] is how many replies the user knows of. A visit that goes no further than the first floors leaves
     * the place of one that did.
     */
    fun save(thread: ThreadDetail, seeLz: Boolean, readUpTo: Post?, inOrder: Boolean, firstPost: Post?, replies: Int)

    /** Where reading thread [threadId] in order last stopped, if past the first floors and history is kept now. */
    suspend fun place(threadId: Long): ReadPlace? = null
}

class DatabaseThreadHistory @Inject constructor(
    private val dao: HistoryDao,
    private val owner: HistoryOwner,
    @ApplicationScope private val scope: CoroutineScope,
) : ThreadHistory {
    override fun save(thread: ThreadDetail, seeLz: Boolean, readUpTo: Post?, inOrder: Boolean, firstPost: Post?, replies: Int) {
        if (!Incognito.recording) return
        val uid = owner.uid.value
        val now = System.currentTimeMillis()
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // Glanced at again from the top, or in another order, it is still to be read on from there
            val kept = if (inOrder && (readUpTo?.floor ?: 0) > FirstFloors) null else storedPlace(uid, thread.id)
            val entry = HistoryEntity(
                owner = uid,
                type = HistoryEntity.TYPE_THREAD,
                data = thread.id.toString(),
                title = thread.title,
                extras = Json.encodeToString(
                    ThreadHistoryInfoBean(
                        isSeeLz = kept?.seeLz ?: seeLz,
                        pid = (kept?.postId ?: readUpTo?.id)?.toString(),
                        forumName = thread.forum.name,
                        floor = (kept?.floor ?: readUpTo?.floor)?.toString(),
                        thumbnail = thumbnail(thread, firstPost),
                        forumAvatar = thread.forum.avatar.ifEmpty { null },
                        inOrder = kept != null || inOrder,
                    ),
                ),
                avatar = StringUtil.getAvatarUrl(thread.author.portrait),
                username = thread.author.nameShow,
                replies = replies,
            )
            dao.visit(entry, now)
        }
    }

    override suspend fun place(threadId: Long): ReadPlace? =
        if (Incognito.recording) storedPlace(owner.uid.value, threadId) else null

    private suspend fun storedPlace(uid: String, threadId: Long): ReadPlace? {
        val extras = dao.find(uid, HistoryEntity.TYPE_THREAD, threadId.toString())?.threadExtras()?.takeIf { it.inOrder } ?: return null
        val postId = extras.pid?.toLongOrNull() ?: return null
        val floor = extras.floor?.toIntOrNull()?.takeIf { it > FirstFloors } ?: return null
        return ReadPlace(postId, floor, extras.isSeeLz)
    }

    private companion object {
        /** How many floors in a thread is only just begun, and has no place worth going back to. */
        const val FirstFloors = 10
    }
}

/** The thread's first picture, not a sticker, or its video's cover; null when it has neither. */
private fun thumbnail(thread: ThreadDetail, firstPost: Post?): String? =
    thread.summary.images.firstOrNull()?.small?.ifEmpty { null }
        ?: firstPost?.content?.firstNotNullOfOrNull { content ->
            (content as? PostContent.Image)?.takeUnless { it.sticker }?.urls?.lastOrNull { it.isNotEmpty() }
        }
        ?: thread.summary.video?.cover?.ifEmpty { null }
