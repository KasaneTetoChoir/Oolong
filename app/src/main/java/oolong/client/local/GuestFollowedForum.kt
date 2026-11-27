package oolong.client.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "guest_followed_forums")
data class GuestFollowedForum(
    @PrimaryKey val forumId: Long,
    val name: String,
    val avatar: String,
    val addedAt: Long,
)

@Dao
interface GuestFollowedForumDao {
    @Query("SELECT * FROM guest_followed_forums ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<GuestFollowedForum>>

    @Query("SELECT * FROM guest_followed_forums WHERE forumId = :forumId LIMIT 1")
    suspend fun findById(forumId: Long): GuestFollowedForum?

    @Query("SELECT * FROM guest_followed_forums WHERE name = :name LIMIT 1")
    suspend fun findByName(name: String): GuestFollowedForum?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(forum: GuestFollowedForum)

    @Query("DELETE FROM guest_followed_forums WHERE forumId = :forumId")
    suspend fun deleteById(forumId: Long)
}
