package oolong.client.data.draft

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import oolong.client.arch.ApplicationScope
import oolong.client.arch.IoDispatcher
import oolong.client.data.account.AccountRepository
import oolong.client.data.post.ReplyTarget
import oolong.client.database.DraftDao
import oolong.client.database.DraftEntity
import oolong.client.database.DraftKinds
import oolong.client.util.toMD5
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Whom a reply answers, as the composer showed it, to show again when the draft is reopened. */
@Immutable
@Serializable
data class DraftReplyTo(val name: String, val portrait: String, val floor: Int, val quote: String)

/** A picture of a thread draft; [id] is the body's own. */
@Immutable
@Serializable
data class DraftPicture(val id: Long, val uri: String)

/** A tab of the forum a thread draft may be filed under. */
@Immutable
@Serializable
data class DraftTab(val id: Int, val name: String)

/** A piece of a thread draft's body, as the editor has them: text, or a picture placed in it. */
@Immutable
@Serializable
sealed interface DraftBlock {
    val id: Long

    @Serializable
    @SerialName("text")
    data class Text(override val id: Long, val text: String) : DraftBlock

    @Serializable
    @SerialName("picture")
    data class Picture(override val id: Long, val picture: DraftPicture) : DraftBlock
}

/** What a draft holds. */
@Immutable
@Serializable
sealed interface DraftContent {
    /** The text, mentions written into it, and the pictures, first one first. */
    val text: String
    val images: List<String>

    @Serializable
    @SerialName("reply")
    data class Reply(
        override val text: String,
        override val images: List<String> = emptyList(),
        val replyTo: DraftReplyTo? = null,
        val replyUserId: Long? = null,
        /** Portrait and name of whoever wrote the reply in a floor being answered. */
        val subPostAuthor: List<String>? = null,
    ) : DraftContent

    @Serializable
    @SerialName("thread")
    data class Thread(
        val title: String,
        val blocks: List<DraftBlock>,
        val grid: List<DraftPicture>,
        val nextId: Long,
        val tabId: Int? = null,
        val hidden: Boolean = false,
        val statement: String? = null,
        val originalImages: Boolean = false,
        /** The forum's tabs, to choose from again. */
        val tabs: List<DraftTab> = emptyList(),
    ) : DraftContent {
        override val text: String
            get() = blocks.filterIsInstance<DraftBlock.Text>().joinToString("\n") { it.text }.trim()

        override val images: List<String>
            get() = blocks.mapNotNull { (it as? DraftBlock.Picture)?.picture?.uri } + grid.map { it.uri }
    }
}

/** A draft as the list shows it and the page it came from reopens it. */
@Immutable
data class Draft(
    val key: String,
    val kind: Int,
    val forumId: Long,
    val forumName: String,
    val threadId: Long,
    val postId: Long,
    val subPostId: Long,
    val threadTitle: String,
    val floor: Int,
    val replyTo: String,
    val content: DraftContent,
    val updatedAt: Long,
)

/** Where a reply goes, in words, for the list: the thread's title, and the floor and whom it answers. */
data class ReplyPlace(val threadTitle: String, val replyTo: DraftReplyTo?)

/**
 * The current account's drafts. Each is saved as it is written and dropped once it is sent or
 * emptied; its pictures are copied into the app's own files, as the ones picked may not be readable
 * later.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class DraftRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DraftDao,
    private val accounts: AccountRepository,
    @IoDispatcher private val io: CoroutineDispatcher,
    @ApplicationScope scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Saves and deletions asked for in passing, done one after another in the order asked. */
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch { for (write in writes) runCatching { write() } }
    }

    /** Saves the reply draft in the background, after any save or deletion asked for before it. */
    fun saveReplyLater(key: String, target: ReplyTarget, place: ReplyPlace, content: DraftContent.Reply) {
        writes.trySend { saveReply(key, target, place, content) }
    }

    /** Deletes the draft in the background, after any save or deletion asked for before it. */
    fun deleteLater(key: String) {
        writes.trySend { delete(key) }
    }

    private val owner: String get() = accounts.current.value?.uid.orEmpty()

    /** The current account's drafts, the latest first. */
    val drafts: Flow<List<Draft>> = accounts.current.map { it?.uid.orEmpty() }
        .flatMapLatest { dao.list(it) }
        .map { rows -> rows.mapNotNull { it.toDraft() } }

    /** How many drafts the current account has. */
    val count: Flow<Int> = accounts.current.map { it?.uid.orEmpty() }.flatMapLatest { dao.count(it) }

    /** The key of the current account's reply draft to [target]. */
    fun replyKey(target: ReplyTarget): String =
        "$owner/reply/${target.threadId}/${target.postId ?: 0}/${target.subPostId ?: 0}"

    /** A key for a new thread's draft. */
    fun newThreadKey(): String = "$owner/thread/${UUID.randomUUID()}"

    suspend fun get(key: String): Draft? = withContext(io) { dao.get(key)?.toDraft() }

    /** Saves the reply [content] to [target] under [key], or drops the draft when it holds nothing. */
    suspend fun saveReply(key: String, target: ReplyTarget, place: ReplyPlace, content: DraftContent.Reply) = withContext(io) {
        if (content.text.isBlank() && content.images.isEmpty()) return@withContext delete(key)
        val kept = content.copy(images = keepImages(key, content.images))
        dao.upsert(
            DraftEntity(
                key = key,
                owner = key.substringBefore('/'),
                kind = when {
                    target.subPostId != null && target.subPostId != 0L -> DraftKinds.ReplyToSubPost
                    target.postId != null && target.postId != 0L -> DraftKinds.ReplyToPost
                    else -> DraftKinds.ReplyToThread
                },
                forumId = target.forumId,
                forumName = target.forumName,
                threadId = target.threadId,
                postId = target.postId ?: 0,
                subPostId = target.subPostId ?: 0,
                threadTitle = place.threadTitle,
                floor = place.replyTo?.floor ?: 0,
                replyTo = place.replyTo?.name.orEmpty(),
                content = json.encodeToString(DraftContent.serializer(), kept),
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    /** Saves the new thread [content] for forum [forumName] under [key], or drops it when it holds nothing. */
    suspend fun saveThread(key: String, forumId: Long, forumName: String, content: DraftContent.Thread) = withContext(io) {
        if (content.title.isBlank() && content.text.isBlank() && content.images.isEmpty()) return@withContext delete(key)
        val uris = content.images
        val kept = keepImages(key, uris)
        val moved = uris.zip(kept).toMap()
        val stored = content.copy(
            blocks = content.blocks.map { block ->
                if (block is DraftBlock.Picture) block.copy(picture = block.picture.copy(uri = moved[block.picture.uri] ?: block.picture.uri)) else block
            },
            grid = content.grid.map { it.copy(uri = moved[it.uri] ?: it.uri) },
        )
        dao.upsert(
            DraftEntity(
                key = key,
                owner = key.substringBefore('/'),
                kind = DraftKinds.Thread,
                forumId = forumId,
                forumName = forumName,
                threadId = 0,
                postId = 0,
                subPostId = 0,
                threadTitle = "",
                floor = 0,
                replyTo = "",
                content = json.encodeToString(DraftContent.serializer(), stored),
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    /** Drops the draft under [key] and its pictures. */
    suspend fun delete(key: String) = withContext(io) {
        dao.delete(key)
        folder(key).deleteRecursively()
        Unit
    }

    /**
     * [uris] as files of the draft [key]: those already there are kept, the rest copied in, and
     * the draft's other files deleted. A picture that can no longer be read is left as it was.
     */
    private fun keepImages(key: String, uris: List<String>): List<String> {
        val folder = folder(key)
        if (uris.isEmpty()) {
            folder.deleteRecursively()
            return uris
        }
        folder.mkdirs()
        val kept = uris.map { uri ->
            val parsed = Uri.parse(uri)
            if (parsed.scheme == "file" && parsed.path?.startsWith(folder.path) == true) return@map uri
            runCatching {
                val file = File(folder, "${UUID.randomUUID()}.img")
                context.contentResolver.openInputStream(parsed)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
                Uri.fromFile(file).toString()
            }.getOrDefault(uri)
        }
        val keep = kept.mapNotNull { Uri.parse(it).path }.toSet()
        folder.listFiles()?.filter { it.path !in keep }?.forEach { it.delete() }
        return kept
    }

    private fun folder(key: String) = File(context.filesDir, "drafts/${key.toMD5()}")

    private fun DraftEntity.toDraft(): Draft? {
        val content = runCatching { json.decodeFromString(DraftContent.serializer(), content) }.getOrNull() ?: return null
        return Draft(key, kind, forumId, forumName, threadId, postId, subPostId, threadTitle, floor, replyTo, content, updatedAt)
    }
}
