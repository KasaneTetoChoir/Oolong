package oolong.client.local

import oolong.client.arch.Page
import oolong.client.model.StoredThread
import oolong.client.model.ThreadDetail
import oolong.client.model.User
import javax.inject.Inject
import javax.inject.Singleton

/** Local store for threads saved while signed out (guest mode). */
@Singleton
class LocalThreadStore @Inject constructor(
    private val dao: GuestStoredThreadDao,
) {
    suspend fun page(page: Int, pageSize: Int = DEFAULT_PAGE_SIZE): Page<Int, StoredThread> {
        val offset = page * pageSize
        val entities = dao.page(limit = pageSize + 1, offset = offset)
        val hasMore = entities.size > pageSize
        val items = entities.take(pageSize).map { it.toStoredThread() }
        return Page(
            items = items,
            next = (page + 1).takeIf { hasMore },
        )
    }

    suspend fun markPostId(threadId: Long): Long? = dao.findById(threadId)?.markPostId

    suspend fun save(
        threadId: Long,
        thread: ThreadDetail?,
        markPostId: Long,
        markFloor: Int,
        savedAt: Long = System.currentTimeMillis(),
    ) {
        val existing = dao.findById(threadId)
        dao.upsert(
            GuestStoredThread(
                threadId = threadId,
                title = thread?.title ?: existing?.title.orEmpty(),
                authorId = thread?.author?.id ?: existing?.authorId ?: 0L,
                authorName = thread?.author?.name ?: existing?.authorName.orEmpty(),
                authorNameShow = thread?.author?.nameShow ?: existing?.authorNameShow.orEmpty(),
                authorPortrait = thread?.author?.portrait ?: existing?.authorPortrait.orEmpty(),
                markPostId = markPostId,
                markFloor = markFloor,
                savedAt = savedAt,
            ),
        )
    }

    suspend fun remove(threadId: Long) {
        dao.deleteById(threadId)
    }

    private fun GuestStoredThread.toStoredThread(): StoredThread = StoredThread(
        threadId = threadId,
        title = title,
        author = if (authorId != 0L || authorName.isNotEmpty() || authorNameShow.isNotEmpty()) {
            User(
                id = authorId,
                name = authorName,
                nameShow = authorNameShow,
                portrait = authorPortrait,
            )
        } else {
            null
        },
        deleted = false,
        markPostId = markPostId,
        maxPostId = 0L,
        latestFloor = 0,
        newPostCount = 0,
    )

    companion object {
        const val DEFAULT_PAGE_SIZE = 20
    }
}
