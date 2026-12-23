package oolong.client.data.privatemessage

import android.net.Uri
import androidx.core.net.toFile
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import oolong.client.arch.ApplicationScope
import oolong.client.database.PrivateChatEntity
import oolong.client.database.PrivateDraftEntity
import oolong.client.database.PrivateMessageCursorEntity
import oolong.client.database.PrivateMessageDao
import oolong.client.database.PrivateMessageEntity
import oolong.client.database.PrivateOutboxEntity
import oolong.client.media.upload.UploadPicture
import oolong.client.media.voiceUrl
import oolong.client.model.PrivateChat
import oolong.client.model.PrivateMessage
import oolong.client.model.UnreadCounts
import oolong.client.model.User
import oolong.core.network.im.ImGroup
import oolong.core.network.im.ImMessage
import oolong.core.network.im.ImMessageRefusedException
import oolong.core.network.im.ImPicture
import oolong.core.network.im.ImVoice
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Where keeping up with the server stands. */
sealed interface PrivateMessageSync {
    /** Not connected: nobody is looking, or no account is signed in. */
    data object Idle : PrivateMessageSync

    data object Connecting : PrivateMessageSync

    /** Caught up, and getting new messages as they come. */
    data object Live : PrivateMessageSync

    /** The last try failed; another follows after a pause. */
    data class Failed(val error: Throwable) : PrivateMessageSync
}

/**
 * The account's private messages. The copy on the device is the one the user keeps, as the
 * server is not counted on to: messages are only ever added by pulling, and taken away by the
 * user deleting a conversation. They are pulled while someone looks at them: collecting [sync]
 * connects, catches up and follows new messages, and the connection closes a few seconds after
 * the last collector leaves.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PrivateMessageRepository @Inject constructor(
    private val server: PrivateMessageServer,
    private val dao: PrivateMessageDao,
    private val pictures: PrivateMessagePictures,
    @ApplicationScope scope: CoroutineScope,
    account: AccountUid,
) {
    private val owner: StateFlow<Long?> = account.uid
    private val pulling = Mutex()

    /** The texts sent since the app started, by the server's id: their ids while being sent. */
    private val sentKeys = ConcurrentHashMap<Long, Long>()

    /** Whether [sync] is being collected, so the connection is open and in use. */
    @Volatile
    private var following = false

    /** The private message group of the account connected last, for telling the server what was read. */
    @Volatile
    private var group: Long? = null

    init {
        // Whatever was still being sent when the app last stopped didn't finish
        scope.launch { dao.failUnsent() }
        // A removed account's messages and pictures go with it
        scope.launch {
            account.all.collect { kept ->
                dao.owners().filter { it !in kept }.forEach { gone ->
                    dao.deleteOwner(gone)
                    pictures.deleteOwner(gone)
                }
            }
        }
    }

    private val counts = MutableStateFlow<UnreadCounts?>(null)

    /**
     * The account's notification counts as the server tells them while connected, at once when a
     * count changes; null until it has.
     */
    val liveCounts: StateFlow<UnreadCounts?> = counts.asStateFlow()

    /** The account in use's uid, null when signed out. */
    val accountUid: Long? get() = owner.value

    val sync: StateFlow<PrivateMessageSync> = owner
        .onEach { counts.value = null }
        .flatMapLatest { uid -> if (uid == null) flowOf(PrivateMessageSync.Idle) else follow(uid) }
        .stateIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000), PrivateMessageSync.Idle)

    val chats: Flow<List<PrivateChat>> = owner.flatMapLatest { uid ->
        if (uid == null) {
            flowOf(emptyList())
        } else {
            combine(dao.chats(uid, NoteTypes), dao.drafts(uid)) { rows, drafts ->
                val written = drafts.associate { it.peerId to it.text }
                rows.map { PrivateChat(it.chat.toUser(), it.last.toMessage(), it.unread, written[it.chat.peerId].orEmpty()) }
            }
        }
    }

    /** What the user has written to [peerId] and not sent, empty for nothing. */
    suspend fun draft(peerId: Long): String {
        val uid = owner.value ?: return ""
        return dao.draft(uid, peerId).orEmpty()
    }

    /** Keeps [text] as the conversation's draft, or drops the draft when it is blank. */
    suspend fun saveDraft(peerId: Long, text: String) {
        val uid = owner.value ?: return
        if (text.isBlank()) dao.deleteDraft(uid, peerId)
        else dao.upsertDraft(PrivateDraftEntity(uid, peerId, text, System.currentTimeMillis()))
    }

    /** Whether any conversation has messages from the other side not seen yet. */
    val hasUnread: Flow<Boolean> = chats.map { list -> list.any { it.unread > 0 } }.distinctUntilChanged()

    /**
     * The newest [limit] messages with [peerId], oldest first, then the user's texts the server
     * has not taken yet.
     */
    fun messages(peerId: Long, limit: Int = Int.MAX_VALUE): Flow<List<PrivateMessage>> = owner.flatMapLatest { uid ->
        if (uid == null) {
            flowOf(emptyList())
        } else {
            combine(dao.latest(uid, peerId, limit), dao.outbox(uid, peerId)) { kept, waiting ->
                kept.asReversed().map { entity -> entity.toMessage().let { m -> sentKeys[m.id]?.let { m.copy(key = it) } ?: m } } +
                    waiting.map { it.toMessage(pictures) }
            }
        }
    }

    /** Makes the picture at [uri] ready for [send]. */
    suspend fun preparePicture(uri: Uri): UploadPicture = pictures.prepare(uri)

    /**
     * Sends [picture], if any, and then [text], unless it is empty, to [peerId], each a message of
     * its own: kept as being sent at once, then as sent under the server's id, or as failed.
     * Nothing is sent again on its own; see [resend].
     */
    suspend fun send(peerId: Long, text: String, picture: UploadPicture? = null) {
        val uid = owner.value ?: return
        val waiting = picture?.let { pictures.wait(uid, it.file) }
        val items = pulling.withLock {
            // Above every message of the conversation's, as the server numbers the user's own
            val base = maxOf((dao.lastId(uid, peerId) ?: 0) * 100, dao.lastRecordId(uid, peerId) ?: 0)
            val item = PrivateOutboxEntity(
                owner = uid,
                recordId = base + 1,
                peerId = peerId,
                text = "",
                time = System.currentTimeMillis() / 1000,
                failed = false,
                reason = null,
            )
            buildList {
                if (picture != null) add(item.copy(picture = waiting, pictureWidth = picture.width, pictureHeight = picture.height))
                if (text.isNotEmpty()) add(item.copy(recordId = item.recordId + size, text = text))
            }.onEach { dao.insertOutbox(it) }
        }
        items.forEach { deliver(it) }
    }

    /** Sends again a message that failed, under the same record id. */
    suspend fun resend(message: PrivateMessage) {
        val uid = owner.value ?: return
        val item = dao.outboxItem(uid, -message.id)?.takeIf { it.failed } ?: return
        val sending = item.copy(failed = false, reason = null)
        dao.updateOutbox(sending)
        deliver(sending)
    }

    private suspend fun deliver(waiting: PrivateOutboxEntity) {
        var item = waiting
        try {
            if (item.picture != null && item.uploaded == null) {
                item = item.copy(uploaded = server.uploadPicture(pictures.waiting(item.owner, item.picture)))
                // Its conversation was deleted while it was uploading
                if (dao.updateOutbox(item) == 0) return
            }
            val picture = item.uploaded?.let { ImPicture.parse(it) }
            // Saved before it shows as sent, to show on without a gap; saved then if this fails
            if (picture != null) pictures.get(item.owner, picture.large)
            if (owner.value != item.owner) throw IOException("The account changed")
            val type = if (item.picture != null) ImMessage.Picture else ImMessage.Text
            val sent = server.send(item.peerId, type, item.uploaded ?: item.text, item.recordId)
            // Shown on under the same key, so the list sees one message settle rather than one go and another come
            sentKeys[sent.messageId] = -item.recordId
            pulling.withLock {
                dao.sent(
                    item,
                    PrivateMessageEntity(
                        owner = item.owner,
                        id = sent.messageId,
                        peerId = item.peerId,
                        fromMe = true,
                        type = type,
                        text = item.text,
                        picture = picture?.large,
                        pictureWidth = picture?.width ?: 0,
                        pictureHeight = picture?.height ?: 0,
                        time = item.time,
                    ),
                )
            }
            item.picture?.let { pictures.deleteWaiting(item.owner, listOf(it)) }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { dao.updateOutbox(item.copy(failed = true)) }
            throw e
        } catch (e: ImMessageRefusedException) {
            dao.updateOutbox(item.copy(failed = true, reason = e.message.takeIf { it.isNotBlank() }))
        } catch (e: Exception) {
            dao.updateOutbox(item.copy(failed = true))
        }
    }

    /**
     * Brings the account in use's messages up to date once, as when the app is in the background:
     * connects, pulls and closes again, unless [sync] keeps them up to date already. False when
     * it could not.
     */
    suspend fun pullOnce(): Boolean {
        val uid = owner.value ?: return false
        if (following) return true
        return try {
            val session = server.connect()
            if (session.userId != uid) return false
            session.groups.firstOrNull { it.type == ImGroup.PrivateMessages }?.let { catchUp(uid, it.id) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        } finally {
            // Unless someone started looking meanwhile and uses the connection now
            if (!following) withContext(NonCancellable) { server.close() }
        }
    }

    /** The account in use's uid and the messages from other sides it has not read, by conversation, oldest first. */
    suspend fun unread(): Pair<Long, List<Pair<User, List<PrivateMessage>>>>? {
        val uid = owner.value ?: return null
        val chats = dao.unread(uid, NoteTypes).groupBy { it.peerId }.mapNotNull { (peerId, list) ->
            val chat = dao.chat(uid, peerId) ?: return@mapNotNull null
            chat.toUser() to list.map { it.toMessage() }
        }
        return uid to chats
    }

    /** How far the other side read the user's messages with them; the user's up to this id are read. */
    fun peerReadUpTo(peerId: Long): Flow<Long> = owner.flatMapLatest { uid ->
        if (uid == null) flowOf(0L) else dao.chatFlow(uid, peerId).map { it?.peerReadUpTo ?: 0L }
    }.distinctUntilChanged()

    /** The other side of the conversation with [peerId], once a message with them is kept. */
    fun peer(peerId: Long): Flow<User?> = owner.flatMapLatest { uid ->
        if (uid == null) flowOf(null) else dao.chatFlow(uid, peerId).map { it?.toUser() }
    }

    /** The saved file of the picture at [url], saving it first; null when it can't be had. */
    suspend fun picture(url: String): java.io.File? {
        val uid = owner.value ?: return null
        // One waiting to be sent is a file already
        val uri = url.toUri()
        if (uri.scheme == "file") return uri.toFile()
        return pictures.get(uid, url)
    }

    /** Roughly how much the kept messages' text takes, every account's. */
    suspend fun textBytes(): Long = dao.bytes()

    /** How much the saved pictures take, every account's. */
    suspend fun pictureBytes(): Long = pictures.bytes()

    /** Deletes the saved pictures; the messages stay and save theirs again when shown, if the address still works. */
    suspend fun clearPictures() = pictures.clear()

    /**
     * Deletes the conversation with [peerId] from the device, with its pictures, for good: its
     * messages are not kept again if pulled anew; newer ones open it again.
     */
    suspend fun deleteChat(peerId: Long) {
        val uid = owner.value ?: return
        pulling.withLock {
            val gone = dao.pictures(uid, peerId)
            val waiting = dao.waitingPictures(uid, peerId)
            dao.deleteChat(uid, peerId)
            // A picture sent in another conversation too stays for that one
            pictures.delete(uid, gone, kept = dao.allPictures(uid))
            pictures.deleteWaiting(uid, waiting)
        }
    }

    /**
     * Frees what the account in use's messages take: deletes them and their pictures from the
     * device, and pulls again, the next time they are shown, whatever the server still has.
     * Conversations the user deleted stay deleted.
     */
    suspend fun clearMessages() {
        val uid = owner.value ?: return
        pulling.withLock {
            dao.clearMessages(uid)
            pictures.deleteOwner(uid)
        }
    }

    /**
     * Marks the conversation with [peerId] read up to its newest message, and tells the server so
     * when the other side wrote something since it was last told.
     */
    suspend fun markRead(peerId: Long) {
        val uid = owner.value ?: return
        val last = dao.lastId(uid, peerId) ?: return
        dao.markRead(uid, peerId, last)
        val fromPeer = dao.lastFromPeer(uid, peerId) ?: return
        val reported = dao.chat(uid, peerId)?.reportedUpTo ?: return
        val groupId = group ?: return
        if (fromPeer <= reported) return
        try {
            server.reportRead(groupId, peerId, fromPeer)
            dao.markReported(uid, peerId, fromPeer)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Told again the next time the conversation is read
        }
    }

    private fun follow(uid: Long): Flow<PrivateMessageSync> = flow {
        following = true
        var failures = 0
        while (true) {
            try {
                emit(PrivateMessageSync.Connecting)
                val session = server.connect()
                if (session.userId != uid) throw IOException("Connected as another account")
                val group = session.groups.firstOrNull { it.type == ImGroup.PrivateMessages }
                val counters = session.groups.firstOrNull { it.type == ImGroup.Counters }
                coroutineScope {
                    if (counters != null) {
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            server.pushes.filter { it.groupId == counters.id }.collect { readCounts(counters.id) }
                        }
                        launch { readCounts(counters.id) }
                    }
                    if (group != null) {
                        // Listening before catching up, so nothing that comes in between is missed
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            server.pushes.filter { it.groupId == group.id }.collect { catchUp(uid, group.id) }
                        }
                        catchUp(uid, group.id)
                    }
                    val connectedAt = TimeSource.Monotonic.markNow()
                    emit(PrivateMessageSync.Live)
                    server.awaitDisconnect()
                    this.coroutineContext.cancelChildren()
                    if (connectedAt.elapsedNow() >= StableConnectionDuration) {
                        failures = 0
                    } else {
                        failures++
                        server.close()
                        delay(RetryDelaysMillis[(failures - 1).coerceAtMost(RetryDelaysMillis.lastIndex)])
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
                emit(PrivateMessageSync.Failed(e))
                server.close()
                delay(RetryDelaysMillis[(failures - 1).coerceAtMost(RetryDelaysMillis.lastIndex)])
            }
        }
    }.onCompletion {
        following = false
        withContext(NonCancellable) { server.close() }
    }

    /** Reads the newest counts in the counters group [groupId]; a failure leaves the last ones. */
    private suspend fun readCounts(groupId: Long) {
        try {
            val newest = server.messages(groupId, after = 0).lastOrNull { it.type == ImMessage.Counters } ?: return
            counts.value = parseCounts(newest.content) ?: return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The counts the app asks for itself still show
        }
    }

    /** Pulls group [groupId] from where the last pull stopped, or from its start the first time. */
    internal suspend fun catchUp(uid: Long, groupId: Long) = pulling.withLock {
        group = groupId
        val stored = dao.cursor(uid, groupId)
        var after = stored ?: ImGroup.FromStart
        // Each answer runs from the cursor on; a later one is asked for only if it may have stopped short
        for (attempt in 0 until MaxPulls) {
            val messages = server.messages(groupId, after)
            val newest = messages.maxOfOrNull { it.id } ?: break
            if (newest <= after) break
            keep(uid, messages, first = stored == null)
            after = newest
            dao.upsertCursor(PrivateMessageCursorEntity(uid, groupId, after))
        }
    }

    /**
     * Keeps [messages] for account [uid], newest last, and names their conversations as they do.
     * On the [first] pull of all, only what came in the last few days counts as unread: the rest
     * is history, not news.
     */
    private suspend fun keep(uid: Long, messages: List<ImMessage>, first: Boolean) {
        val deleted = HashMap<Long, Long>()
        val kept = messages.mapNotNull { message -> message.toEntity(uid)?.let { message to it } }.filter { (_, entity) ->
            // What the user deleted is not kept again
            entity.id > deleted.getOrPut(entity.peerId) { dao.chat(uid, entity.peerId)?.deletedUpTo ?: 0 }
        }
        dao.insert(kept.map { it.second })
        val recent = System.currentTimeMillis() / 1000 - FreshSeconds
        kept.groupBy { it.second.peerId }.forEach { (peerId, list) ->
            val existing = dao.chat(uid, peerId)
            val readUpTo = existing?.readUpTo
                ?: if (first) list.filter { it.second.time < recent }.maxOfOrNull { it.second.id } ?: 0 else 0
            // Named as the newest message that names the other side does
            val named = list.sortedByDescending { it.second.id }.map { it.first.toChat(uid, peerId, readUpTo) }.firstOrNull { it.name.isNotEmpty() }
                ?.copy(reportedUpTo = existing?.reportedUpTo ?: 0, deletedUpTo = existing?.deletedUpTo ?: 0, peerReadUpTo = existing?.peerReadUpTo ?: 0)
            dao.upsertChat(named ?: existing?.copy(readUpTo = readUpTo) ?: list.first().first.toChat(uid, peerId, readUpTo))
        }
        // The other side's read receipts: how far they read the user's messages
        messages.filter { it.type == ImMessage.ReadReceipt && it.senderId != uid }.forEach { receipt ->
            val read = readReceipt(receipt.content) ?: return@forEach
            dao.markPeerRead(uid, receipt.senderId, read)
        }
    }

    companion object {
        /**
         * The kinds that are no messages and not kept. Any other is, one the app can't show yet as
         * well, for the user to know of it and a later version to show it.
         */
        internal val ControlTypes = setOf(ImMessage.ReadReceipt, ImMessage.Broadcast, ImMessage.Counters)

        /** The kinds that don't count as unread. */
        internal val NoteTypes = listOf(ImMessage.Tip)

        private const val MaxPulls = 50
        private const val FreshSeconds = 7 * 24 * 3600L

        /** How long a session must stay live before a drop resets the reconnect backoff. */
        private val StableConnectionDuration = 30.seconds
        private val RetryDelaysMillis = longArrayOf(3_000, 10_000, 30_000, 60_000)
    }
}

/** The message id a read receipt says the other side read up to, `{"eventParam":{"readMsgId":…}}`, or null. */
internal fun readReceipt(json: String): Long? = try {
    Json.parseToJsonElement(json).jsonObject["eventParam"]?.jsonObject?.get("readMsgId")?.jsonPrimitive?.longOrNull
} catch (e: Exception) {
    null
}

/** The counts in a counters message, `{"replyme":0,"atme":0,"zan":0,"fans":0,…}`, or null when they can't be read. */
internal fun parseCounts(json: String): UnreadCounts? = try {
    val counts = Json.parseToJsonElement(json).jsonObject
    fun count(key: String) = counts[key]?.jsonPrimitive?.intOrNull ?: 0
    UnreadCounts(replies = count("replyme"), mentions = count("atme"), likes = count("zan"), fans = count("fans"))
} catch (e: Exception) {
    null
}

/** The signed-in account's uid, null when signed out, and every account kept on the device. */
interface AccountUid {
    val uid: StateFlow<Long?>

    val all: Flow<Set<Long>>
}

/**
 * Account [uid]'s copy of [this], or null when it is no message. What the server tells the user is
 * kept as a tip, and a kind with no field of its own with its content as it came.
 */
internal fun ImMessage.toEntity(uid: Long): PrivateMessageEntity? {
    if (type in PrivateMessageRepository.ControlTypes) return null
    val event = if (type in PlainTypes) null else event()
    if (event != null && event.text.isEmpty()) return null
    val fromMe = senderId == uid
    // One the server tells may be from nobody, or from the user themselves
    val peerId = (if (fromMe) receiverId else senderId).takeIf { it != 0L && (event == null || it != uid) }
        ?: event?.let { listOf(it.senderId, it.receiverId) }?.firstOrNull { it != 0L && it != uid }
        ?: return null
    val picture = picture()
    return PrivateMessageEntity(
        owner = uid,
        id = id,
        peerId = peerId,
        fromMe = fromMe,
        type = if (event != null || type == ImMessage.Notice) ImMessage.Tip else type,
        text = event?.text ?: if (picture != null) "" else content,
        picture = picture?.large,
        pictureWidth = picture?.width ?: 0,
        pictureHeight = picture?.height ?: 0,
        time = time,
    )
}

/** The kinds whose content is never something the server tells. */
private val PlainTypes = setOf(ImMessage.Text, ImMessage.Picture, ImMessage.Voice, ImMessage.Tip)

/** Account [uid]'s conversation with [peerId], named as [this] names them, or not at all. */
private fun ImMessage.toChat(uid: Long, peerId: Long, readUpTo: Long): PrivateChatEntity {
    val (name, nameShow, portrait) = when (peerId) {
        receiverId -> Triple(receiverName, receiverNameShow, receiverPortrait)
        senderId -> Triple(senderName, senderNameShow, senderPortrait)
        else -> Triple("", "", "")
    }
    return PrivateChatEntity(owner = uid, peerId = peerId, name = name, nameShow = nameShow, portrait = portrait, readUpTo = readUpTo)
}

internal fun PrivateMessageEntity.toMessage() = PrivateMessage(
    id = id,
    peerId = peerId,
    fromMe = fromMe,
    content = when (type) {
        ImMessage.Text -> PrivateMessage.Content.Text(text)
        ImMessage.Tip -> PrivateMessage.Content.Tip(text)
        ImMessage.Picture -> picture?.let { PrivateMessage.Content.Picture(url = it, width = pictureWidth, height = pictureHeight) }
        ImMessage.Voice -> ImVoice.parse(text)?.let { PrivateMessage.Content.Voice(url = voiceUrl(it.md5), duration = it.duration) }
        else -> null
    } ?: PrivateMessage.Content.Unsupported,
    time = time,
)

/** A message not taken by the server yet, under the negative of its record id so it can't be taken for a kept one. */
internal fun PrivateOutboxEntity.toMessage(pictures: PrivateMessagePictures) = PrivateMessage(
    id = -recordId,
    peerId = peerId,
    fromMe = true,
    content = if (picture != null) {
        PrivateMessage.Content.Picture(url = pictures.waiting(owner, picture).toUri().toString(), width = pictureWidth, height = pictureHeight)
    } else {
        PrivateMessage.Content.Text(text)
    },
    time = time,
    delivery = if (failed) PrivateMessage.Delivery.Failed else PrivateMessage.Delivery.Sending,
    failure = reason,
)

internal fun PrivateChatEntity.toUser() = User(
    id = peerId,
    name = name,
    nameShow = nameShow.takeIf { it != name }.orEmpty(),
    portrait = portrait,
)
