package oolong.client.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Something written and not yet sent: a reply or a new thread, kept for the account that wrote it.
 *
 * [key] names what it is for, so a reply to the same floor finds its draft again. [kind] is one of
 * [DraftKinds]. The ids say where it goes; [threadTitle], [floor] and [replyTo] say it in words, for
 * the list. [content] is the draft itself, as JSON.
 */
@Entity(tableName = "drafts", indices = [Index(value = ["owner", "updated_at"])])
data class DraftEntity(
    @PrimaryKey val key: String,
    val owner: String,
    val kind: Int,
    @ColumnInfo(name = "forum_id") val forumId: Long,
    @ColumnInfo(name = "forum_name") val forumName: String,
    @ColumnInfo(name = "thread_id") val threadId: Long,
    @ColumnInfo(name = "post_id") val postId: Long,
    @ColumnInfo(name = "sub_post_id") val subPostId: Long,
    @ColumnInfo(name = "thread_title") val threadTitle: String,
    val floor: Int,
    @ColumnInfo(name = "reply_to") val replyTo: String,
    val content: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** The values of [DraftEntity.kind]. */
object DraftKinds {
    const val ReplyToThread = 0
    const val ReplyToPost = 1
    const val ReplyToSubPost = 2
    const val Thread = 3
}

@Dao
interface DraftDao {
    @Query("SELECT * FROM drafts WHERE `key` = :key")
    suspend fun get(key: String): DraftEntity?

    @Query("SELECT * FROM drafts WHERE owner = :owner ORDER BY updated_at DESC")
    fun list(owner: String): Flow<List<DraftEntity>>

    @Query("SELECT COUNT(*) FROM drafts WHERE owner = :owner")
    fun count(owner: String): Flow<Int>

    @Query("SELECT `key` FROM drafts")
    suspend fun keys(): List<String>

    @Upsert
    suspend fun upsert(draft: DraftEntity)

    @Query("DELETE FROM drafts WHERE `key` = :key")
    suspend fun delete(key: String)
}

/**
 * Drafts were kept by a hash of what they replied to, with nothing to list them by or to tell whose
 * they were; they are dropped for the table [DraftEntity] describes.
 */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS `drafts`")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `drafts` (`key` TEXT NOT NULL, `owner` TEXT NOT NULL, `kind` INTEGER NOT NULL, " +
                "`forum_id` INTEGER NOT NULL, `forum_name` TEXT NOT NULL, `thread_id` INTEGER NOT NULL, `post_id` INTEGER NOT NULL, " +
                "`sub_post_id` INTEGER NOT NULL, `thread_title` TEXT NOT NULL, `floor` INTEGER NOT NULL, `reply_to` TEXT NOT NULL, " +
                "`content` TEXT NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`key`))"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_drafts_owner_updated_at` ON `drafts` (`owner`, `updated_at`)")
    }
}
