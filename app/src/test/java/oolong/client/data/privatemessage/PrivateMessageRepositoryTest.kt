package oolong.client.data.privatemessage

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import oolong.client.database.AppDatabase
import oolong.client.media.upload.UploadPicture
import oolong.client.media.voiceUrl
import oolong.client.model.PrivateMessage
import oolong.core.network.im.ImGroup
import oolong.core.network.im.ImMessage
import oolong.core.network.im.ImMessageRefusedException
import oolong.core.network.im.ImPicture
import oolong.core.network.im.ImPush
import oolong.core.network.im.ImSent
import oolong.core.network.im.ImSession
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class PrivateMessageRepositoryTest {
    private val database = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        AppDatabase::class.java,
    ).allowMainThreadQueries().build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val server = FakeServer()
    private val accounts = MutableStateFlow(setOf(Me))
    private val repository = PrivateMessageRepository(
        server = server,
        dao = database.privateMessageDao(),
        pictures = PrivateMessagePictures(ApplicationProvider.getApplicationContext()),
        scope = scope,
        account = object : AccountUid {
            override val uid: StateFlow<Long?> = MutableStateFlow(Me)
            override val all = accounts
        },
    )
    private val now = System.currentTimeMillis() / 1000

    @After
    fun tearDown() {
        scope.cancel()
        database.close()
    }

    private fun message(id: Long, from: Long, to: Long, type: Int = ImMessage.Text, content: String = "m$id", time: Long = now) = ImMessage(
        id = id, type = type, content = content, time = time, senderId = from, senderName = "u$from", senderNameShow = "",
        senderPortrait = "p$from", receiverId = to, receiverName = "u$to", receiverPortrait = "p$to",
    )

    @Test
    fun `the first pull starts after message 1 and goes on until nothing new comes`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me), message(11, Me, Peer))
        server.pages[11L] = listOf(message(12, Peer, Me))

        repository.catchUp(Me, Group)

        assertEquals(listOf(1L, 11L, 12L), server.asked)
        assertEquals(listOf(10L, 11L, 12L), repository.messages(Peer).first().map { it.id })
    }

    @Test
    fun `a later pull starts where the last one stopped`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me))
        repository.catchUp(Me, Group)
        server.asked.clear()
        server.pages[10L] = listOf(message(20, Peer, Me))

        repository.catchUp(Me, Group)

        assertEquals(listOf(10L, 20L), server.asked)
    }

    @Test
    fun `conversations are told apart by the other side, whoever sent each message`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me), message(11, Me, Other), message(12, Me, Peer, content = "last"))

        repository.catchUp(Me, Group)

        val chats = repository.chats.first()
        assertEquals(listOf(Peer, Other), chats.map { it.peer.id })
        assertEquals("u$Peer", chats[0].peer.name)
        assertEquals(PrivateMessage.Content.Text("last"), chats[0].last.content)
        // Named from the receiving side when only the user wrote
        assertEquals("p$Other", chats[1].peer.portrait)
    }

    @Test
    fun `only the other side's recent messages count as unread, until the chat is read`() = runBlocking {
        server.pages[1L] = listOf(
            message(10, Peer, Me, time = now - 30 * 24 * 3600),
            message(11, Peer, Me),
            message(12, Peer, Me, type = ImMessage.Tip),
            message(13, Me, Peer),
        )

        repository.catchUp(Me, Group)
        assertEquals(1, repository.chats.first().single().unread)

        repository.markRead(Peer)
        assertEquals(0, repository.chats.first().single().unread)
    }

    @Test
    fun `the other side's read receipt says how far the user's messages were read`() = runBlocking {
        server.pages[1L] = listOf(
            message(10, Me, Peer, content = "早"),
            message(11, Peer, Me, type = ImMessage.ReadReceipt, content = """{"eventId":22001,"eventParam":{"groupId":1,"readMsgId":10}}"""),
        )

        repository.catchUp(Me, Group)

        assertEquals(10L, repository.peerReadUpTo(Peer).first())
    }

    @Test
    fun `pictures are kept with their size and read receipts are left out`() = runBlocking {
        server.pages[1L] = listOf(
            message(10, Peer, Me, type = ImMessage.Picture, content = """[{"bsize":"640,480","big_src":"http://a/big.jpg","src":"http://a/small.jpg","type":"3"}]"""),
            message(11, Peer, Me, type = ImMessage.ReadReceipt, content = "{}"),
        )

        repository.catchUp(Me, Group)

        assertEquals(
            listOf<PrivateMessage.Content>(PrivateMessage.Content.Picture("http://a/big.jpg", 640, 480)),
            repository.messages(Peer).first().map { it.content },
        )
    }

    @Test
    fun `voices and kinds that can't be shown are kept, and count as unread`() = runBlocking {
        server.pages[1L] = listOf(
            message(10, Peer, Me, type = ImMessage.Voice, content = """[{"during_time":4,"has_read":0,"isUploaded":true,"type":10,"voice_md5":"abc"}]"""),
            message(11, Peer, Me, type = 99, content = """{"title":"card"}"""),
            message(12, Peer, Me, type = ImMessage.Picture, content = "no picture"),
        )

        repository.catchUp(Me, Group)

        assertEquals(
            listOf(PrivateMessage.Content.Voice(voiceUrl("abc"), 4000), PrivateMessage.Content.Unsupported, PrivateMessage.Content.Unsupported),
            repository.messages(Peer).first().map { it.content },
        )
        assertEquals(3, repository.chats.first().single().unread)
    }

    @Test
    fun `what the server tells the user is a tip in the conversation, and what it tells the app is not`() = runBlocking {
        server.pages[1L] = listOf(
            message(10, Peer, Me),
            message(11, Me, Me, type = ImMessage.Notice, content = """{"eventId":"418","userMsg":"对方无法回复","eventParam":{"fromUid":$Peer,"toUid":$Me}}"""),
            message(12, Peer, Me, type = 23, content = """{"eventId":1,"eventParam":{}}"""),
        )

        repository.catchUp(Me, Group)

        assertEquals(PrivateMessage.Content.Tip("对方无法回复"), repository.messages(Peer).first().last().content)
        val chat = repository.chats.first().single()
        assertEquals(1, chat.unread)
        assertEquals("u$Peer", chat.peer.name)
    }

    @Test
    fun `a deleted conversation stays deleted, while others and later messages are kept`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me), message(11, Other, Me))
        repository.catchUp(Me, Group)

        repository.deleteChat(Peer)
        repository.catchUp(Me, Group)
        assertEquals(listOf(Other), repository.chats.first().map { it.peer.id })

        server.pages[11L] = listOf(message(12, Peer, Me))
        repository.catchUp(Me, Group)
        assertEquals(listOf(12L), repository.messages(Peer).first().map { it.id })
    }

    @Test
    fun `a deleted conversation stays deleted when everything is pulled again`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me), message(11, Other, Me))
        repository.catchUp(Me, Group)
        repository.deleteChat(Peer)

        // As after the messages were cleared: the server sends all of them again
        database.privateMessageDao().deleteCursors(Me)
        repository.catchUp(Me, Group)

        assertEquals(listOf(Other), repository.chats.first().map { it.peer.id })
        assertEquals(emptyList(), repository.messages(Peer).first())
    }

    @Test
    fun `clearing messages pulls again what the server keeps, read as before`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me), message(11, Peer, Me))
        repository.catchUp(Me, Group)
        repository.markRead(Peer)

        repository.clearMessages()
        assertEquals(emptyList(), repository.chats.first())

        server.asked.clear()
        repository.catchUp(Me, Group)
        assertEquals(1L, server.asked.first())
        assertEquals(listOf(10L, 11L), repository.messages(Peer).first().map { it.id })
        assertEquals(listOf(0), repository.chats.first().map { it.unread })
    }

    @Test
    fun `pulling the same messages again keeps one copy`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me), message(11, Peer, Me))
        repository.catchUp(Me, Group)
        // As after a cursor lost: the same messages come again
        database.privateMessageDao().deleteCursors(Me)

        repository.catchUp(Me, Group)

        assertEquals(listOf(10L, 11L), repository.messages(Peer).first().map { it.id })
    }

    @Test
    fun `a removed account's messages go with it`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me))
        repository.catchUp(Me, Group)

        accounts.value = emptySet()

        // Removing runs on its own; wait for it
        withTimeout(5_000) { while (database.privateMessageDao().owners().isNotEmpty()) delay(20) }
        assertEquals(emptyList(), repository.messages(Peer).first())
    }

    @Test
    fun `the chat shows the newest messages, as many as asked for`() = runBlocking {
        server.pages[1L] = (10L..14L).map { message(it, Peer, Me) }
        repository.catchUp(Me, Group)

        assertEquals(listOf(13L, 14L), repository.messages(Peer, limit = 2).first().map { it.id })
    }

    @Test
    fun `a text shows as sent under the server's id, and pulling it again keeps one`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me))
        repository.catchUp(Me, Group)
        server.sendResult = { 30 }

        repository.send(Peer, "测试")

        assertEquals(Triple(Peer, "测试", 10L * 100 + 1), server.sent.single())
        val shown = repository.messages(Peer).first()
        assertEquals(listOf(10L, 30L), shown.map { it.id })
        assertEquals(PrivateMessage.Delivery.Sent, shown.last().delivery)
        // Listed under the key it had while being sent, so it settles in place
        assertEquals(-(10L * 100 + 1), shown.last().key)
        server.pages[10L] = listOf(message(30, Me, Peer, content = "测试"))
        repository.catchUp(Me, Group)
        assertEquals(listOf(10L, 30L), repository.messages(Peer).first().map { it.id })
    }

    @Test
    fun `a text the server turns down stays as failed with its reason, and can be sent again`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me))
        repository.catchUp(Me, Group)
        server.sendResult = { throw ImMessageRefusedException(3, "对方不接收私信") }

        repository.send(Peer, "x")

        val failed = repository.messages(Peer).first().last()
        assertEquals(PrivateMessage.Delivery.Failed, failed.delivery)
        assertEquals("对方不接收私信", failed.failure)
        assertTrue(failed.id < 0)
        server.sendResult = { 31 }

        repository.resend(failed)

        assertEquals(listOf(1001L, 1001L), server.sent.map { it.third })
        assertEquals(listOf(10L, 31L), repository.messages(Peer).first().map { it.id })
    }

    @Test
    fun `a text cut off by an error with no reason fails plainly`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me))
        repository.catchUp(Me, Group)
        server.sendResult = { throw java.io.IOException("closed") }

        repository.send(Peer, "x")

        val failed = repository.messages(Peer).first().last()
        assertEquals(PrivateMessage.Delivery.Failed, failed.delivery)
        assertEquals(null, failed.failure)
    }

    private fun picture() = UploadPicture(java.io.File.createTempFile("picture", null).apply { writeText("x") }, 480, 640)

    private val uploaded = ImPicture.content(1, "file:///none/b.jpg", 675, 900)

    @Test
    fun `a picture is uploaded and sent, then the text with it`() = runBlocking {
        server.uploadResult = { uploaded }
        var next = 30L
        server.sendResult = { next++ }

        repository.send(Peer, "看", picture())

        assertEquals(listOf(ImMessage.Picture, ImMessage.Text), server.sentTypes)
        assertEquals(listOf(uploaded, "看"), server.sent.map { it.second })
        val shown = repository.messages(Peer).first()
        assertEquals(PrivateMessage.Content.Picture("file:///none/b.jpg", 480, 640), shown.first().content)
        assertTrue(shown.all { it.delivery == PrivateMessage.Delivery.Sent })
    }

    @Test
    fun `a picture that failed shows from its file, and isn't uploaded again when sent again`() = runBlocking {
        server.uploadResult = { uploaded }
        server.sendResult = { throw java.io.IOException("closed") }
        repository.send(Peer, "", picture())

        val failed = repository.messages(Peer).first().single()
        assertEquals(PrivateMessage.Delivery.Failed, failed.delivery)
        val file = repository.picture((failed.content as PrivateMessage.Content.Picture).url)!!
        assertTrue(file.exists())
        server.sendResult = { 30 }

        repository.resend(failed)

        assertEquals(1, server.uploads)
        assertEquals(PrivateMessage.Delivery.Sent, repository.messages(Peer).first().single().delivery)
        assertTrue(!file.exists())
    }

    @Test
    fun `a picture whose conversation is deleted while it uploads isn't sent`() = runBlocking {
        server.uploadResult = {
            repository.deleteChat(Peer)
            uploaded
        }

        repository.send(Peer, "", picture())

        assertEquals(emptyList(), server.sent)
        assertEquals(emptyList(), repository.messages(Peer).first())
    }

    @Test
    fun `reading tells the server once, up to the other side's newest`() = runBlocking {
        server.pages[1L] = listOf(message(10, Peer, Me), message(11, Me, Peer))
        repository.catchUp(Me, Group)

        repository.markRead(Peer)
        repository.markRead(Peer)

        assertEquals(listOf(Triple(Group, Peer, 10L)), server.reported)
    }

    private class FakeServer : PrivateMessageServer {
        val pages = mutableMapOf<Long, List<ImMessage>>()
        val asked = mutableListOf<Long>()

        override suspend fun connect() = ImSession(Me, "me", "", listOf(ImGroup(Group, ImGroup.PrivateMessages, 0)))

        override suspend fun messages(groupId: Long, after: Long): List<ImMessage> {
            asked += after
            return pages[after].orEmpty()
        }

        override val pushes = MutableSharedFlow<ImPush>()

        /** What sending answers: the server's message id, or a failure. */
        var sendResult: () -> Long = { 0 }
        val sent = mutableListOf<Triple<Long, String, Long>>()
        val reported = mutableListOf<Triple<Long, Long, Long>>()

        /** What uploading answers. */
        var uploadResult: suspend () -> String = { error("No upload expected") }
        var uploads = 0
        val sentTypes = mutableListOf<Int>()

        override suspend fun uploadPicture(file: java.io.File): String {
            uploads++
            return uploadResult()
        }

        override suspend fun send(toUid: Long, type: Int, content: String, recordId: Long): ImSent {
            sent += Triple(toUid, content, recordId)
            sentTypes += type
            return ImSent(messageId = sendResult(), groupId = Group, recordId = recordId)
        }

        override suspend fun reportRead(groupId: Long, peerId: Long, messageId: Long) {
            reported += Triple(groupId, peerId, messageId)
        }

        override suspend fun awaitDisconnect(): Throwable = kotlinx.coroutines.awaitCancellation()

        override suspend fun close() = Unit
    }

    private companion object {
        const val Me = 1L
        const val Peer = 2L
        const val Other = 3L
        const val Group = 6000L
    }
}
