package oolong.client.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

@Entity(tableName = "guest_stored_threads")
data class GuestStoredThread(
    @PrimaryKey val threadId: Long,
    val title: String,
    val authorId: Long,
    val authorName: String,
    val authorNameShow: String,
    val authorPortrait: String,
    val markPostId: Long,
    val markFloor: Int,
    val savedAt: Long,
)

@Dao
interface GuestStoredThreadDao {
    @Query("SELECT * FROM guest_stored_threads ORDER BY savedAt DESC LIMIT :limit OFFSET :offset")
    suspend fun page(limit: Int, offset: Int): List<GuestStoredThread>

    @Query("SELECT * FROM guest_stored_threads WHERE threadId = :threadId LIMIT 1")
    suspend fun findById(threadId: Long): GuestStoredThread?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(thread: GuestStoredThread)

    @Query("DELETE FROM guest_stored_threads WHERE threadId = :threadId")
    suspend fun deleteById(threadId: Long)
}
