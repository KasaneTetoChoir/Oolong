package oolong.client.data.store

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import oolong.client.arch.IoDispatcher
import oolong.client.arch.Page
import oolong.client.local.LocalThreadStore
import oolong.client.model.StoredThread
import oolong.client.model.User
import oolong.core.network.identity.SessionProvider
import oolong.core.network.thread.ThreadRemoteDataSource
import oolong.core.network.thread.ThreadStoreResponse
import javax.inject.Inject

/** The threads the user stored to read later. */
class ThreadStoreRepository @Inject constructor(
    private val remote: ThreadRemoteDataSource,
    @IoDispatcher private val io: CoroutineDispatcher,
    private val sessionProvider: SessionProvider? = null,
    private val localThreads: LocalThreadStore? = null,
) {
    private val isGuest: Boolean
        get() = sessionProvider != null && sessionProvider.currentSession() == null && localThreads != null

    /** A page (from 0) of the stored threads; the list ends at the first empty page. */
    suspend fun page(page: Int): Page<Int, StoredThread> = withContext(io) {
        if (isGuest) return@withContext localThreads!!.page(page)
        val threads = remote.threadStore(page).storeThread.mapNotNull { it.toStoredThread() }
        Page(threads, next = (page + 1).takeIf { threads.isNotEmpty() })
    }

    suspend fun remove(threadId: Long) = withContext(io) {
        if (isGuest) {
            localThreads!!.remove(threadId)
            return@withContext
        }
        remote.removeStore(threadId, forumId = null)
    }
}

private fun ThreadStoreResponse.StoredThread.toStoredThread(): StoredThread? {
    val id = threadId.toLongOrNull() ?: return null
    return StoredThread(
        threadId = id,
        title = title,
        author = author.lzUid?.toLongOrNull()?.let { uid ->
            User(id = uid, name = author.name.orEmpty(), nameShow = author.nameShow.orEmpty(), portrait = author.userPortrait.orEmpty())
        },
        deleted = isDeleted == "1",
        markPostId = markPid.toLongOrNull() ?: 0,
        maxPostId = maxPid.toLongOrNull() ?: 0,
        latestFloor = postNo.toIntOrNull() ?: 0,
        newPostCount = count.toIntOrNull() ?: 0,
    )
}
