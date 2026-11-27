package oolong.client.local

import oolong.client.arch.Page
import oolong.client.model.Post
import oolong.client.model.StoredThread
import oolong.client.model.ThreadDetail
import oolong.client.model.User
import oolong.client.model.plainText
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
        firstPost: Post? = null,
        savedAt: Long = System.currentTimeMillis(),
    ) {
        val existing = dao.findById(threadId)
        val resolvedTitle = listOfNotNull(
            thread?.title,
            thread?.summary?.abstract,
            firstPost?.content?.plainText,
            thread?.summary?.firstPost?.plainText,
            existing?.title,
        ).firstNotNullOfOrNull { normalizeTitle(it) }.orEmpty()

        val primaryAuthor = thread?.author
        val fallbackAuthor = firstPost?.author
        val resolvedAuthorId = primaryAuthor?.id?.takeIf { it != 0L }
            ?: fallbackAuthor?.id?.takeIf { it != 0L }
            ?: existing?.authorId
            ?: 0L
        val resolvedAuthorName = primaryAuthor?.name?.takeIf { it.isNotBlank() }
            ?: fallbackAuthor?.name?.takeIf { it.isNotBlank() }
            ?: existing?.authorName.orEmpty()
        val resolvedAuthorNameShow = primaryAuthor?.nameShow?.takeIf { it.isNotBlank() }
            ?: fallbackAuthor?.nameShow?.takeIf { it.isNotBlank() }
            ?: existing?.authorNameShow.orEmpty()
        val resolvedAuthorPortrait = primaryAuthor?.portrait?.takeIf { it.isNotBlank() }
            ?: fallbackAuthor?.portrait?.takeIf { it.isNotBlank() }
            ?: existing?.authorPortrait.orEmpty()

        dao.upsert(
            GuestStoredThread(
                threadId = threadId,
                title = resolvedTitle,
                authorId = resolvedAuthorId,
                authorName = resolvedAuthorName,
                authorNameShow = resolvedAuthorNameShow,
                authorPortrait = resolvedAuthorPortrait,
                markPostId = markPostId,
                markFloor = markFloor,
                savedAt = savedAt,
            ),
        )
    }

    suspend fun remove(threadId: Long) {
        dao.deleteById(threadId)
    }

    private fun normalizeTitle(raw: String): String? {
        val collapsed = raw.replace(WhitespaceRegex, " ").trim()
        if (collapsed.isEmpty()) return null
        return collapsed.take(MAX_TITLE_LENGTH)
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
        const val MAX_TITLE_LENGTH = 80
        private val WhitespaceRegex = Regex("\\s+")
    }
}
