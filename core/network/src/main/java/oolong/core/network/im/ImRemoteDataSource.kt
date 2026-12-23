package oolong.core.network.im

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import oolong.core.network.CommonParams
import oolong.core.network.TiebaProfile
import oolong.core.network.TiebaServerException
import oolong.core.network.identity.DeviceIdentity
import oolong.core.network.identity.NetworkType
import oolong.core.network.protos.im.CommitPersonalMsgRequest
import oolong.core.network.protos.im.CommitPersonalMsgRequestData
import oolong.core.network.protos.im.CommitPersonalMsgResponse
import oolong.core.network.protos.im.CommitReceivedPmsgRequest
import oolong.core.network.protos.im.CommitReceivedPmsgRequestData
import oolong.core.network.protos.im.CommitReceivedPmsgResponse
import oolong.core.network.protos.im.GetGroupMsgRequest
import oolong.core.network.protos.im.GetGroupMsgRequestData
import oolong.core.network.protos.im.GetGroupMsgResponse
import oolong.core.network.protos.im.GroupLastId
import oolong.core.network.protos.im.ImError
import oolong.core.network.protos.im.PushNotifyResponse
import oolong.core.network.protos.im.UpdateClientInfoRequest
import oolong.core.network.protos.im.UpdateClientInfoRequestData
import oolong.core.network.protos.im.UpdateClientInfoResponse
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** A group of messages on the server: the private messages, or other kinds. */
data class ImGroup(val id: Long, val type: Int, val lastMessageId: Long) {
    companion object {
        /** The group holding the user's private messages. */
        const val PrivateMessages = 6

        /** Counters of the user's notifications. */
        const val Counters = 8

        /** One forum's broadcasts to its members. */
        const val ForumBroadcasts = 30

        /**
         * Where pulling a group from its start begins: messages after this id. The private
         * messages answer nothing from 0, the other groups answer the same from either.
         */
        const val FromStart = 1L
    }
}

/** What the handshake tells: who the account is, and its groups. */
data class ImSession(val userId: Long, val userName: String, val portrait: String, val groups: List<ImGroup>)

data class ImMessage(
    val id: Long,
    /** One of [ImMessage.Text] and the rest. */
    val type: Int,
    val content: String,
    /** Unix time in seconds. */
    val time: Long,
    val senderId: Long,
    /** The sender's account name. */
    val senderName: String,
    /** The sender's display name, when they have one. */
    val senderNameShow: String,
    val senderPortrait: String,
    /** Who it was sent to. */
    val receiverId: Long,
    val receiverName: String = "",
    val receiverNameShow: String = "",
    val receiverPortrait: String = "",
    /** The raw message, for fields not decoded yet. */
    val raw: okio.ByteString = okio.ByteString.EMPTY,
) {
    /** The picture a [Picture] message carries, or null when it carries none that can be read. */
    fun picture(): ImPicture? = if (type == Picture) ImPicture.parse(content) else null

    /** What the server tells in place of words, or null when [content] isn't that. */
    fun event(): ImEvent? = ImEvent.parse(content)

    companion object {
        const val Text = 1

        /** A picture, as JSON: see [ImPicture]. */
        const val Picture = 2

        /** A voice, as JSON: see [ImVoice]. */
        const val Voice = 3

        /** A forum's broadcast, as JSON cards. */
        const val Broadcast = 7

        /** Counters of the user's notifications, as JSON. */
        const val Counters = 10

        /** A note from the server on why a message didn't go through, as JSON: see [ImEvent]. */
        const val Notice = 11

        /** That the other side read up to here. */
        const val ReadReceipt = 22

        /** A note from the server inside a conversation, such as that the two now follow each other. */
        const val Tip = 30
    }
}

/** A voice sent in a private message, by the name it is fetched by and its length in milliseconds, 0 when unknown. */
data class ImVoice(val md5: String, val duration: Int) {
    companion object {
        /** Reads what a voice message holds; null when it names no voice. */
        fun parse(content: String): ImVoice? {
            val item = jsonItem(content) ?: return null
            val md5 = (item["voice_md5"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (md5.isEmpty()) return null
            // Told in whole seconds
            val seconds = (item["during_time"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
            return ImVoice(md5, seconds * 1000)
        }
    }
}

/** Something the server tells: [text] is what the user is to read of it, empty when it is meant for the app alone. */
data class ImEvent(val text: String, val senderId: Long, val receiverId: Long) {
    companion object {
        /** Reads `{"eventId":…,"userMsg":"…","eventParam":{"fromUid":…,"toUid":…}}`; null for anything else. */
        fun parse(content: String): ImEvent? {
            val item = jsonItem(content)?.takeIf { "eventId" in it } ?: return null
            val param = item["eventParam"] as? JsonObject
            fun uid(name: String) = (param?.get(name) as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
            return ImEvent((item["userMsg"] as? JsonPrimitive)?.contentOrNull.orEmpty(), uid("fromUid"), uid("toUid"))
        }
    }
}

/** The JSON object in [content], or the first in an array there; null when there is none. */
private fun jsonItem(content: String): JsonObject? =
    runCatching { Json.parseToJsonElement(content) }.getOrNull()?.let { element ->
        (element as? JsonArray)?.firstOrNull() ?: element
    } as? JsonObject

/** A picture sent in a private message: [large] up to 900 px on its longer side, [small] smaller. */
data class ImPicture(val large: String, val small: String, val width: Int, val height: Int) {
    companion object {
        /** Reads the JSON array a picture message holds; null when it holds no picture address. */
        fun parse(content: String): ImPicture? {
            val item = jsonItem(content) ?: return null
            fun field(name: String) = (item[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val large = field("big_src").ifEmpty { field("src") }
            if (large.isEmpty()) return null
            val size = field("bsize").split(',').mapNotNull { it.trim().toIntOrNull() }
            return ImPicture(
                large = large,
                small = field("src").ifEmpty { large },
                width = size.getOrNull(0) ?: 0,
                height = size.getOrNull(1) ?: 0,
            )
        }

        /** The longer side a picture has in the conversation, at most. */
        private const val ShownSide = 640

        /**
         * What a message holds that sends the uploaded picture [id], at [url] in [width] by
         * [height]. The conversation shows the same one: the server's smaller one is a thumbnail.
         */
        fun content(id: Long, url: String, width: Int, height: Int): String = buildJsonArray {
            val scale = minOf(1f, ShownSide / maxOf(width, height, 1).toFloat())
            addJsonObject {
                put("bsize", "${(width * scale).roundToInt()},${(height * scale).roundToInt()}")
                put("big_src", url)
                put("type", "3")
                put("src", url)
                if (id > 0) put("picId", id)
                put("big_size", "$width,$height")
            }
        }.toString()
    }
}

/** A private message the server took: its id in group [groupId], and the [recordId] it was sent with. */
data class ImSent(val messageId: Long, val groupId: Long, val recordId: Long)

/** The server turned a private message down, saying [message] when it says why. */
class ImMessageRefusedException(val code: Int, override val message: String) : IOException(message)

/** A notice from the server that group [groupId] has a new message, up to [messageId]. */
data class ImPush(val groupId: Long, val groupType: Int, val messageId: Long, val type: Int)

/**
 * The private message server, reached over a WebSocket opened on demand: the handshake, the
 * groups it lists, a group's messages after a given one, the server's pushes while the connection
 * is open, sending a message and telling how far the user has read.
 */
class ImRemoteDataSource(
    private val commonParams: CommonParams,
    private val device: DeviceIdentity,
    client: OkHttpClient = OkHttpClient(),
    private val url: String = DefaultUrl,
    pingIntervalSeconds: Long = PingIntervalSeconds,
    private val profile: TiebaProfile = TiebaProfile.PROTO,
) {
    private val client = client.newBuilder()
        .pingInterval(pingIntervalSeconds, TimeUnit.SECONDS)
        // OkHttp keeps this header to itself on WebSocket requests, and would refuse the
        // server's echo of it as an extension it doesn't know
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header(ExtensionsHeader, Extensions).build())
        }
        .addNetworkInterceptor { chain ->
            chain.proceed(chain.request()).newBuilder().removeHeader(ExtensionsHeader).build()
        }
        .build()
    private val mutex = Mutex()
    private val policy = ImReconnectPolicy()
    private var connection: ImConnection? = null
    private var session: ImSession? = null

    private val _pushes = MutableSharedFlow<ImPush>(extraBufferCapacity = 64)

    /** Makes each connection's cipher; tests give one whose secret they know. */
    internal var newCipher: () -> ImCipher = { ImCipher() }

    /** New-message notices while connected. */
    val pushes: SharedFlow<ImPush> = _pushes.asSharedFlow()

    /** Why the last connection ended, if it has. */
    val lastFailure: Throwable? get() = connection?.failure

    /** Connects and shakes hands unless already connected, and tells what the handshake told. */
    suspend fun connect(): ImSession = mutex.withLock {
        val open = connection
        val known = session
        if (open != null && !open.closed && known != null) return known
        open?.close()
        policy.check()
        val fresh = ImConnection(client, url, ::onPush)
        try {
            // As the server asks: quicker over Wi-Fi
            fresh.open(if (device.networkType == NetworkType.WIFI) 5_000 else 10_000)
            val cipher = newCipher()
            val answer = fresh.request(HandshakeCmd, handshake(cipher).encode(), encrypt = false)
            val response = UpdateClientInfoResponse.ADAPTER.decode(answer.payload)
            response.error.throwIfFailed(response)
            val data = checkNotNull(response.data_) { "Handshake without data" }
            val user = data.userInfo
            if (user == null || user.userId == 0L || data.isUserAvailable != user.userId) {
                throw IOException("Handshake refused the account")
            }
            fresh.cipher = cipher
            val established = ImSession(
                userId = user.userId,
                userName = user.userName,
                portrait = user.portrait,
                groups = data.groupInfo.map { ImGroup(it.groupId, it.groupType, it.lastMsgId) },
            )
            connection = fresh
            session = established
            policy.succeeded()
            established
        } catch (e: Exception) {
            fresh.close()
            policy.failed()
            throw e
        }
    }

    /**
     * The messages of group [groupId] after message [afterId], as the server returns them for
     * [getType]; connects first if needed.
     */
    suspend fun messages(groupId: Long, afterId: Long, getType: Int = 1): List<ImMessage> {
        connect()
        val open = checkNotNull(connection)
        val request = GetGroupMsgRequest(
            cuid = cuid(),
            data_ = GetGroupMsgRequestData(groupMids = listOf(GroupLastId(groupId, afterId)), gettype = getType.toString()),
        )
        val answer = open.request(PullCmd, request.encode())
        val response = GetGroupMsgResponse.ADAPTER.decode(answer.payload)
        response.error.throwIfFailed(response)
        return response.data_?.groupInfo.orEmpty()
            .filter { it.groupInfo?.groupId == groupId }
            .flatMap { it.msgList }
            .map { message ->
                ImMessage(
                    id = message.msgId,
                    type = message.msgType,
                    content = message.content,
                    time = message.createTime.toLong(),
                    senderId = message.userId.takeIf { it != 0L } ?: message.userInfo?.userId ?: 0,
                    senderName = message.userInfo?.userName.orEmpty(),
                    senderNameShow = message.userInfo?.nameShow.orEmpty(),
                    senderPortrait = message.userInfo?.portrait.orEmpty(),
                    receiverId = message.toUid,
                    receiverName = message.toUserInfo?.userName.orEmpty(),
                    receiverNameShow = message.toUserInfo?.nameShow.orEmpty(),
                    receiverPortrait = message.toUserInfo?.portrait.orEmpty(),
                    raw = message.encodeByteString(),
                )
            }
    }

    /**
     * Sends [text] to user [toUid]. [recordId] tells this message apart from the user's others to
     * them; the server answers with it. Fails with [ImMessageRefusedException] when the server
     * turns the message down.
     */
    suspend fun send(toUid: Long, content: String, recordId: Long, type: Int = ImMessage.Text): ImSent {
        connect()
        val open = checkNotNull(connection)
        val request = CommitPersonalMsgRequest(
            CommitPersonalMsgRequestData(toUid = toUid, msgType = type, content = content, recordId = recordId)
        )
        val answer = open.request(SendCmd, request.encode())
        val response = CommitPersonalMsgResponse.ADAPTER.decode(answer.payload)
        response.error.throwIfFailed(response)
        val data = response.data_ ?: throw IOException("Sent without an answer")
        val block = data.blockInfo
        if (block != null && block.blockErrno != 0) throw ImMessageRefusedException(block.blockErrno, block.blockErrmsg)
        if (data.msgId == 0L) throw IOException("Sent without a message id")
        return ImSent(messageId = data.msgId, groupId = data.groupId, recordId = data.recordId)
    }

    /** Tells the server the user read the messages from [peerId] in group [groupId] up to [messageId]. */
    suspend fun reportRead(groupId: Long, peerId: Long, messageId: Long) {
        connect()
        val open = checkNotNull(connection)
        val request = CommitReceivedPmsgRequest(
            CommitReceivedPmsgRequestData(groupId = groupId, toUid = peerId, msgType = ImMessage.ReadReceipt, msgId = messageId)
        )
        val answer = open.request(ReadCmd, request.encode())
        val response = CommitReceivedPmsgResponse.ADAPTER.decode(answer.payload)
        response.error.throwIfFailed(response)
    }

    /** Waits until the open connection ends, and tells why; at once when none is open. */
    suspend fun awaitDisconnect(): Throwable = connection?.awaitEnd() ?: IOException("Not connected")

    suspend fun close() = mutex.withLock {
        connection?.close()
        connection = null
        session = null
    }

    private fun onPush(frame: ImFrame) {
        if (frame.cmd != PushCmd) return
        val response = try {
            PushNotifyResponse.ADAPTER.decode(frame.payload)
        } catch (e: IOException) {
            return
        }
        response.multiMsg.mapNotNull { it.data_ }.forEach {
            _pushes.tryEmit(ImPush(it.groupId, it.groupType, it.msgId, it.type))
        }
    }

    private fun handshake(cipher: ImCipher): UpdateClientInfoRequest {
        val session = checkNotNull(commonParams.session()) { "Not logged in" }
        return UpdateClientInfoRequest(
            cuid = cuid(),
            data_ = UpdateClientInfoRequestData(
                bduss = session.bduss,
                device = deviceJson(),
                secretKey = okio.ByteString.of(*cipher.sealedSecret()),
                stoken = session.stoken.orEmpty(),
            ),
        )
    }

    /** The device fields the handshake carries: the form's common fields without the account's. */
    internal fun deviceJson(): String {
        val fields = commonParams.form(profile).filter { (name, _) -> name !in AccountFields }.toMap(LinkedHashMap())
        fields["_os_version"] = device.osVersion
        fields["user_agent"] = commonParams.userAgent(profile)
        fields["net"] = device.networkType.toString()
        fields["_phone_screen"] = "${device.screenWidth},${device.screenHeight}"
        fields["scr_w"] = device.screenWidth.toString()
        fields["scr_h"] = device.screenHeight.toString()
        fields["scr_dip"] = device.screenDensity.toString()
        fields["q_type"] = "0"
        fields["pversion"] = "1.0.3"
        fields["_msg_status"] = "0"
        fields["_pic_quality"] = "0"
        fields["sdk_ver"] = profile.sdkVersion
        return JsonObject(fields.mapValues { JsonPrimitive(it.value) }).toString()
    }

    private fun cuid() = "${device.cuid}|com.baidu.tieba${profile.version}"

    private fun ImError?.throwIfFailed(response: Any) {
        if (this != null && errorno != 0) throw TiebaServerException(errorno, errmsg, response)
    }

    companion object {
        const val DefaultUrl = "ws://im.tieba.baidu.com:8000"
        const val PingIntervalSeconds = 180L
        internal const val HandshakeCmd = 1001
        internal const val PullCmd = 202003
        internal const val PushCmd = 202006
        internal const val SendCmd = 205001
        internal const val ReadCmd = 205006
        private val AccountFields = setOf("BDUSS", "stoken", "tbs")
        private const val ExtensionsHeader = "Sec-WebSocket-Extensions"
        private const val Extensions = "im_version=2.3"
    }
}
