package oolong.client.local

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import oolong.client.model.FollowedForum
import javax.inject.Inject
import javax.inject.Singleton

/** Local store for forums followed while signed out (guest mode). */
@Singleton
class LocalForumStore @Inject constructor(
    private val dao: GuestFollowedForumDao,
) {
    fun observeAll(): Flow<List<FollowedForum>> = dao.observeAll().map { entities ->
        entities.map { entity ->
            FollowedForum(
                id = entity.forumId,
                name = entity.name,
                avatar = entity.avatar,
                level = 0,
                signedIn = false,
            )
        }
    }

    suspend fun isFollowed(forumId: Long, forumName: String? = null): Boolean {
        if (forumId != 0L && dao.findById(forumId) != null) return true
        if (!forumName.isNullOrEmpty() && dao.findByName(forumName) != null) return true
        return false
    }

    suspend fun findById(forumId: Long): GuestFollowedForum? = dao.findById(forumId)

    suspend fun findByName(name: String): GuestFollowedForum? = dao.findByName(name)

    suspend fun follow(
        forumId: Long,
        name: String,
        avatar: String,
        addedAt: Long = System.currentTimeMillis(),
    ) {
        val existing = dao.findById(forumId)
        val resolvedAvatar = avatar.ifBlank { existing?.avatar.orEmpty() }
        dao.upsert(
            GuestFollowedForum(
                forumId = forumId,
                name = name,
                avatar = resolvedAvatar,
                addedAt = addedAt,
            ),
        )
    }

    suspend fun unfollow(forumId: Long) {
        dao.deleteById(forumId)
    }
}
