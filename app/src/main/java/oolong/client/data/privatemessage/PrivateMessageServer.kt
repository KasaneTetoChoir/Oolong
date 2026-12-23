package oolong.client.data.privatemessage

import kotlinx.coroutines.flow.Flow
import oolong.client.media.upload.ImageUploader
import oolong.client.media.upload.UploadPictureFailedException
import oolong.core.network.im.ImMessage
import oolong.core.network.im.ImPicture
import oolong.core.network.im.ImPush
import oolong.core.network.im.ImRemoteDataSource
import oolong.core.network.im.ImSent
import oolong.core.network.im.ImSession
import oolong.core.network.upload.UploadRemoteDataSource
import java.io.File

/** The private message server as [PrivateMessageRepository] uses it; replaced in tests. */
interface PrivateMessageServer {
    /** Connects unless connected, and tells who the account is and what groups it has. */
    suspend fun connect(): ImSession

    /** The messages of group [groupId] after message [after]. */
    suspend fun messages(groupId: Long, after: Long): List<ImMessage>

    /** New-message notices while connected. */
    val pushes: Flow<ImPush>

    /** Sends a message of [type] holding [content] to [toUid] with [recordId]; see [ImRemoteDataSource.send]. */
    suspend fun send(toUid: Long, type: Int, content: String, recordId: Long): ImSent

    /** Uploads the picture in [file], and gives what a message sending it holds. */
    suspend fun uploadPicture(file: File): String

    /** Tells the server the messages from [peerId] in [groupId] were read up to [messageId]. */
    suspend fun reportRead(groupId: Long, peerId: Long, messageId: Long)

    /** Waits until the connection ends. */
    suspend fun awaitDisconnect(): Throwable

    suspend fun close()
}

internal class ImServer(private val remote: ImRemoteDataSource, private val uploads: UploadRemoteDataSource) : PrivateMessageServer {
    override suspend fun connect() = remote.connect()

    override suspend fun messages(groupId: Long, after: Long) = remote.messages(groupId, after)

    override val pushes: Flow<ImPush> get() = remote.pushes

    override suspend fun send(toUid: Long, type: Int, content: String, recordId: Long) = remote.send(toUid, content, recordId, type)

    override suspend fun uploadPicture(file: File): String {
        val uploaded = ImageUploader(uploads, forumName = "", watermarkType = ImageUploader.PIC_WATER_TYPE_NO).uploadSinglePicture(file.path)
        val picture = checkNotNull(uploaded.picInfo).bigPic
        if (picture.picUrl.isEmpty()) throw UploadPictureFailedException()
        return ImPicture.content(
            id = uploaded.picId?.toLongOrNull() ?: 0,
            url = picture.picUrl,
            width = picture.width.toIntOrNull() ?: 0,
            height = picture.height.toIntOrNull() ?: 0,
        )
    }

    override suspend fun reportRead(groupId: Long, peerId: Long, messageId: Long) = remote.reportRead(groupId, peerId, messageId)

    override suspend fun awaitDisconnect() = remote.awaitDisconnect()

    override suspend fun close() = remote.close()
}
