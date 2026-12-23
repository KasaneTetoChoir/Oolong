package oolong.client.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/**
 * A private message of account [owner]'s, as much of it as is shown. The copy here is the one
 * the user keeps: the server is not counted on to keep them. A picture is kept by address here
 * and as a file of its own, apart from the database.
 */
@Entity(
    tableName = "private_messages",
    primaryKeys = ["owner", "id"],
    // Message ids grow with time, so this index also orders a conversation by time
    indices = [Index(value = ["owner", "peer_id", "id"])],
)
data class PrivateMessageEntity(
    val owner: Long,
    val id: Long,
    /** The other side of the conversation, whoever sent it. */
    @ColumnInfo(name = "peer_id") val peerId: Long,
    @ColumnInfo(name = "from_me") val fromMe: Boolean,
    val type: Int,
    /** The text, empty for a picture; for a voice or a kind that can't be shown, the content as it came. */
    val text: String,
    /** A picture's address, up to 900 px on its longer side. */
    val picture: String?,
    @ColumnInfo(name = "picture_width") val pictureWidth: Int,
    @ColumnInfo(name = "picture_height") val pictureHeight: Int,
    /** Unix time in seconds. */
    val time: Long,
)

/** Account [owner]'s conversation with [peerId]: who they are, and how far it has been read. */
@Entity(tableName = "private_chats", primaryKeys = ["owner", "peer_id"])
data class PrivateChatEntity(
    val owner: Long,
    @ColumnInfo(name = "peer_id") val peerId: Long,
    /** As the newest message naming them did. */
    val name: String,
    @ColumnInfo(name = "name_show") val nameShow: String,
    val portrait: String,
    /** The last message seen; the other side's messages after it are unread. */
    @ColumnInfo(name = "read_up_to") val readUpTo: Long,
    /** The newest of the other side's messages the server was told were read. */
    @ColumnInfo(name = "reported_up_to", defaultValue = "0") val reportedUpTo: Long = 0,
    /**
     * The newest message when the user deleted the conversation: those up to it are not kept
     * again when pulled anew. The row itself stays for that, shown only once newer messages come.
     */
    @ColumnInfo(name = "deleted_up_to", defaultValue = "0") val deletedUpTo: Long = 0,
    /** How far the other side read the user's messages, as their read receipts say; those up to it are read. */
    @ColumnInfo(name = "peer_read_up_to", defaultValue = "0") val peerReadUpTo: Long = 0,
)

/**
 * A text or picture account [owner] wrote to [peerId] that the server has not taken yet: being sent, or
 * failed. Once taken it becomes a [PrivateMessageEntity] under the id the server gave it, and the
 * same message pulled later is that one again.
 */
@Entity(
    tableName = "private_outbox",
    primaryKeys = ["owner", "record_id"],
    indices = [Index(value = ["owner", "peer_id"])],
)
data class PrivateOutboxEntity(
    val owner: Long,
    /** What the message is sent with, to tell it apart from the user's others; sent again with the same. */
    @ColumnInfo(name = "record_id") val recordId: Long,
    @ColumnInfo(name = "peer_id") val peerId: Long,
    val text: String,
    /** Unix time in seconds, when it was written. */
    val time: Long,
    val failed: Boolean,
    /** Why the server turned it down, when it said. */
    val reason: String?,
    /** For a picture, the name of the file it waits in; null for a text. */
    val picture: String? = null,
    @ColumnInfo(name = "picture_width", defaultValue = "0") val pictureWidth: Int = 0,
    @ColumnInfo(name = "picture_height", defaultValue = "0") val pictureHeight: Int = 0,
    /** For a picture once uploaded, what the message holds: sent again, it isn't uploaded again. */
    val uploaded: String? = null,
)

/** What account [owner] has written to [peerId] and not sent: the conversation's draft. */
@Entity(tableName = "private_drafts", primaryKeys = ["owner", "peer_id"])
data class PrivateDraftEntity(
    val owner: Long,
    @ColumnInfo(name = "peer_id") val peerId: Long,
    val text: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Where account [owner]'s next pull of group [groupId] starts: after message [after]. */
@Entity(tableName = "private_message_cursors", primaryKeys = ["owner", "group_id"])
data class PrivateMessageCursorEntity(
    val owner: Long,
    @ColumnInfo(name = "group_id") val groupId: Long,
    val after: Long,
)

/** A conversation with its newest message and how many of the other side's are unread. */
data class PrivateChatRow(
    @Embedded val chat: PrivateChatEntity,
    @Embedded(prefix = "last_") val last: PrivateMessageEntity,
    val unread: Int,
)

@Dao
interface PrivateMessageDao {
    /** Keeps messages not kept yet; one pulled again is left as it is, so pulls may overlap. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(messages: List<PrivateMessageEntity>)

    /** The newest [limit] messages with [peerId], newest first. */
    @Query("SELECT * FROM private_messages WHERE owner = :owner AND peer_id = :peerId ORDER BY id DESC LIMIT :limit")
    fun latest(owner: Long, peerId: Long, limit: Int): Flow<List<PrivateMessageEntity>>

    @Query(
        """
        SELECT c.*,
            m.owner AS last_owner, m.id AS last_id, m.peer_id AS last_peer_id, m.from_me AS last_from_me, m.type AS last_type,
            m.text AS last_text, m.picture AS last_picture, m.picture_width AS last_picture_width,
            m.picture_height AS last_picture_height, m.time AS last_time,
            (SELECT COUNT(*) FROM private_messages u
                WHERE u.owner = c.owner AND u.peer_id = c.peer_id AND u.from_me = 0 AND u.type NOT IN (:notes) AND u.id > c.read_up_to) AS unread
        FROM private_chats c
        JOIN private_messages m ON m.owner = c.owner AND m.peer_id = c.peer_id
            AND m.id = (SELECT MAX(id) FROM private_messages x WHERE x.owner = c.owner AND x.peer_id = c.peer_id)
        WHERE c.owner = :owner
        ORDER BY m.id DESC
        """
    )
    fun chats(owner: Long, notes: List<Int>): Flow<List<PrivateChatRow>>

    /** The messages from the other sides not read yet, every conversation's, oldest first. */
    @Query(
        """
        SELECT u.* FROM private_messages u
        JOIN private_chats c ON c.owner = u.owner AND c.peer_id = u.peer_id
        WHERE u.owner = :owner AND u.from_me = 0 AND u.type NOT IN (:notes) AND u.id > c.read_up_to
        ORDER BY u.id
        """
    )
    suspend fun unread(owner: Long, notes: List<Int>): List<PrivateMessageEntity>

    @Query("SELECT * FROM private_chats WHERE owner = :owner AND peer_id = :peerId")
    fun chatFlow(owner: Long, peerId: Long): Flow<PrivateChatEntity?>

    @Query("SELECT * FROM private_chats WHERE owner = :owner AND peer_id = :peerId")
    suspend fun chat(owner: Long, peerId: Long): PrivateChatEntity?

    @Upsert
    suspend fun upsertChat(chat: PrivateChatEntity)

    @Query("SELECT MAX(id) FROM private_messages WHERE owner = :owner AND peer_id = :peerId")
    suspend fun lastId(owner: Long, peerId: Long): Long?

    @Query("UPDATE private_chats SET read_up_to = :id WHERE owner = :owner AND peer_id = :peerId AND read_up_to < :id")
    suspend fun markRead(owner: Long, peerId: Long, id: Long)

    @Query("UPDATE private_chats SET peer_read_up_to = :id WHERE owner = :owner AND peer_id = :peerId AND peer_read_up_to < :id")
    suspend fun markPeerRead(owner: Long, peerId: Long, id: Long)

    @Query("SELECT MAX(id) FROM private_messages WHERE owner = :owner AND peer_id = :peerId AND from_me = 0")
    suspend fun lastFromPeer(owner: Long, peerId: Long): Long?

    @Query("UPDATE private_chats SET reported_up_to = :id WHERE owner = :owner AND peer_id = :peerId AND reported_up_to < :id")
    suspend fun markReported(owner: Long, peerId: Long, id: Long)

    /** The texts written to [peerId] and not taken by the server yet, in the order written. */
    @Query("SELECT * FROM private_outbox WHERE owner = :owner AND peer_id = :peerId ORDER BY record_id")
    fun outbox(owner: Long, peerId: Long): Flow<List<PrivateOutboxEntity>>

    @Query("SELECT * FROM private_outbox WHERE owner = :owner AND record_id = :recordId")
    suspend fun outboxItem(owner: Long, recordId: Long): PrivateOutboxEntity?

    @Query("SELECT MAX(record_id) FROM private_outbox WHERE owner = :owner AND peer_id = :peerId")
    suspend fun lastRecordId(owner: Long, peerId: Long): Long?

    @Insert
    suspend fun insertOutbox(item: PrivateOutboxEntity)

    /** Changes a message still waiting; one deleted meanwhile, with its conversation, stays deleted. */
    @Update
    suspend fun updateOutbox(item: PrivateOutboxEntity): Int

    @Query("SELECT picture FROM private_outbox WHERE owner = :owner AND peer_id = :peerId AND picture IS NOT NULL")
    suspend fun waitingPictures(owner: Long, peerId: Long): List<String>

    @Query("DELETE FROM private_outbox WHERE owner = :owner AND record_id = :recordId")
    suspend fun deleteOutbox(owner: Long, recordId: Long)

    /** Texts still marked as being sent when the app starts were cut off: they count as failed. */
    @Query("UPDATE private_outbox SET failed = 1 WHERE failed = 0")
    suspend fun failUnsent()

    /** The text the server took: kept under its id, and no longer waiting. */
    @Transaction
    suspend fun sent(item: PrivateOutboxEntity, message: PrivateMessageEntity) {
        insert(listOf(message))
        deleteOutbox(item.owner, item.recordId)
    }

    @Query("SELECT after FROM private_message_cursors WHERE owner = :owner AND group_id = :groupId")
    suspend fun cursor(owner: Long, groupId: Long): Long?

    @Upsert
    suspend fun upsertCursor(cursor: PrivateMessageCursorEntity)

    /** Roughly the bytes the messages take, every account's: their text and addresses, and a little for each row. */
    @Query("SELECT COALESCE(SUM(LENGTH(CAST(text AS BLOB)) + COALESCE(LENGTH(picture), 0) + 48), 0) FROM private_messages")
    suspend fun bytes(): Long

    @Query("SELECT picture FROM private_messages WHERE owner = :owner AND peer_id = :peerId AND picture IS NOT NULL")
    suspend fun pictures(owner: Long, peerId: Long): List<String>

    @Query("SELECT picture FROM private_messages WHERE owner = :owner AND picture IS NOT NULL")
    suspend fun allPictures(owner: Long): List<String>

    @Query("DELETE FROM private_messages WHERE owner = :owner AND peer_id = :peerId")
    suspend fun deleteMessages(owner: Long, peerId: Long)

    @Query("DELETE FROM private_chats WHERE owner = :owner AND peer_id = :peerId")
    suspend fun deleteChatRow(owner: Long, peerId: Long)

    @Query("DELETE FROM private_outbox WHERE owner = :owner AND peer_id = :peerId")
    suspend fun deleteOutboxOf(owner: Long, peerId: Long)

    @Query("UPDATE private_chats SET deleted_up_to = :id WHERE owner = :owner AND peer_id = :peerId AND deleted_up_to < :id")
    suspend fun markDeleted(owner: Long, peerId: Long, id: Long)

    /** Deletes the conversation with [peerId]'s messages, and marks them not to be kept again. */
    @Transaction
    suspend fun deleteChat(owner: Long, peerId: Long) {
        lastId(owner, peerId)?.let { markDeleted(owner, peerId, it) }
        deleteMessages(owner, peerId)
        deleteOutboxOf(owner, peerId)
    }

    @Query("DELETE FROM private_messages WHERE owner = :owner")
    suspend fun deleteAllMessages(owner: Long)

    @Query("DELETE FROM private_chats WHERE owner = :owner")
    suspend fun deleteAllChats(owner: Long)

    @Query("DELETE FROM private_message_cursors WHERE owner = :owner")
    suspend fun deleteCursors(owner: Long)

    @Query("DELETE FROM private_outbox WHERE owner = :owner")
    suspend fun deleteAllOutbox(owner: Long)

    @Query("SELECT owner FROM private_chats UNION SELECT owner FROM private_message_cursors UNION SELECT owner FROM private_outbox")
    suspend fun owners(): List<Long>

    /**
     * Deletes account [owner]'s messages, sent or not, and where pulling them starts, so the next
     * pull fetches again what the server still has. The conversations stay: how far each was
     * read, and which the user deleted, which are not kept again.
     */
    @Transaction
    suspend fun clearMessages(owner: Long) {
        deleteAllMessages(owner)
        deleteAllOutbox(owner)
        deleteCursors(owner)
    }

    @Query("SELECT * FROM private_drafts WHERE owner = :owner")
    fun drafts(owner: Long): Flow<List<PrivateDraftEntity>>

    @Query("SELECT text FROM private_drafts WHERE owner = :owner AND peer_id = :peerId")
    suspend fun draft(owner: Long, peerId: Long): String?

    @Upsert
    suspend fun upsertDraft(draft: PrivateDraftEntity)

    @Query("DELETE FROM private_drafts WHERE owner = :owner AND peer_id = :peerId")
    suspend fun deleteDraft(owner: Long, peerId: Long)

    @Query("DELETE FROM private_drafts WHERE owner = :owner")
    suspend fun deleteAllDrafts(owner: Long)

    /** Deletes everything of account [owner]'s: for an account removed from the device. */
    @Transaction
    suspend fun deleteOwner(owner: Long) {
        deleteAllMessages(owner)
        deleteAllChats(owner)
        deleteCursors(owner)
        deleteAllOutbox(owner)
        deleteAllDrafts(owner)
    }
}

/**
 * Pulls every account's messages from the start once more: voices and other kinds were left out
 * before. Those kept already stay as they are, and how far each conversation was read too.
 */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DELETE FROM private_message_cursors")
    }
}
