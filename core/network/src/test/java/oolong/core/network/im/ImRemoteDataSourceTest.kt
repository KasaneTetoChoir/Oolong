package oolong.core.network.im

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import oolong.core.network.CommonParams
import oolong.core.network.FakeDevice
import oolong.core.network.FakeInstall
import oolong.core.network.TiebaServerException
import oolong.core.network.fakeSession
import oolong.core.network.protos.im.BlockInfo
import oolong.core.network.protos.im.CommitPersonalMsgRequest
import oolong.core.network.protos.im.CommitPersonalMsgResponse
import oolong.core.network.protos.im.CommitPersonalMsgResponseData
import oolong.core.network.protos.im.CommitReceivedPmsgRequest
import oolong.core.network.protos.im.CommitReceivedPmsgRequestData
import oolong.core.network.protos.im.CommitReceivedPmsgResponse
import oolong.core.network.protos.im.CommitReceivedPmsgResponseData
import oolong.core.network.protos.im.GetGroupMsgRequest
import oolong.core.network.protos.im.GetGroupMsgResponse
import oolong.core.network.protos.im.GetGroupMsgResponseData
import oolong.core.network.protos.im.GroupMsg
import oolong.core.network.protos.im.ImError
import oolong.core.network.protos.im.ImGroupInfo
import oolong.core.network.protos.im.ImMsgInfo
import oolong.core.network.protos.im.ImUserInfo
import oolong.core.network.protos.im.UpdateClientInfoRequest
import oolong.core.network.protos.im.UpdateClientInfoResponse
import oolong.core.network.protos.im.UpdateClientInfoResponseData
import org.junit.After
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ImRemoteDataSourceTest {
    private val server = MockWebServer().apply { start() }
    private val cipher = ImCipher(ByteArray(31) { it.toByte() })
    private val received = LinkedBlockingQueue<ImFrame>()
    private val commonParams = CommonParams(FakeDevice, FakeInstall(), { fakeSession }, clock = { 1_700_000_000_000L }, random = Random(0))
    private val dataSource = ImRemoteDataSource(commonParams, FakeDevice, url = server.url("/").toString().replace("http", "ws"))
        .also { it.newCipher = { cipher } }

    /** Answers the handshake in the clear and the rest encrypted, as the server does. */
    private fun serve(answer: (ImFrame) -> ByteArray?) {
        server.enqueue(
            MockResponse.Builder().webSocketUpgrade(
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        val encrypted = bytes[0].toInt() and 0x80 != 0
                        val frame = ImFrame.decode(bytes.toByteArray(), cipher.takeIf { encrypted })
                        received += frame
                        val payload = answer(frame) ?: return
                        val reply = ImFrame(frame.cmd, frame.requestId, payload)
                        webSocket.send(ImFrame.encode(reply, cipher.takeIf { encrypted }).toByteString())
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(code, null)
                    }
                },
            ).build()
        )
    }

    private val handshakeAnswer = UpdateClientInfoResponse(
        data_ = UpdateClientInfoResponseData(
            groupInfo = listOf(ImGroupInfo(groupId = 55, groupType = 6, lastMsgId = 900)),
            userInfo = ImUserInfo(userId = 12345, userName = "name", portrait = "p"),
            isUserAvailable = 12345,
        )
    ).encode()

    @After
    fun tearDown() {
        runBlocking { dataSource.close() }
        server.close()
    }

    @Test
    fun `shakes hands with the account and lists its groups`() = runBlocking {
        serve { handshakeAnswer }

        val session = dataSource.connect()

        assertEquals("im_version=2.3", server.takeRequest().headers["Sec-WebSocket-Extensions"])
        val frame = received.poll(5, TimeUnit.SECONDS)!!
        assertEquals(1001, frame.cmd)
        val request = UpdateClientInfoRequest.ADAPTER.decode(frame.payload)
        assertEquals("${FakeDevice.cuid}|com.baidu.tieba22.10.1.0", request.cuid)
        assertEquals(fakeSession.bduss, request.data_!!.bduss)
        assertEquals(fakeSession.stoken, request.data_.stoken)
        assertEquals(256, request.data_.secretKey.size)
        val device = Json.parseToJsonElement(request.data_.device).jsonObject
        assertNull(device["BDUSS"])
        assertEquals("22.10.1.0", device["_client_version"]!!.jsonPrimitive.content)
        assertEquals(listOf(ImGroup(55, 6, 900)), session.groups)
        assertEquals(12345L, session.userId)
    }

    @Test
    fun `pulls a group's messages after one, encrypted`() = runBlocking {
        serve { frame ->
            when (frame.cmd) {
                1001 -> handshakeAnswer
                202003 -> GetGroupMsgResponse(
                    data_ = GetGroupMsgResponseData(
                        groupInfo = listOf(
                            GroupMsg(
                                groupInfo = ImGroupInfo(groupId = 55, groupType = 6),
                                msgList = listOf(ImMsgInfo(msgId = 901, msgType = 1, content = "hi", createTime = 1_700_000_000, userInfo = ImUserInfo(userId = 7, userName = "u"))),
                            )
                        )
                    )
                ).encode()
                else -> null
            }
        }

        val messages = dataSource.messages(groupId = 55, afterId = 800)

        received.poll(5, TimeUnit.SECONDS)
        val pull = received.poll(5, TimeUnit.SECONDS)!!
        assertEquals(202003, pull.cmd)
        val request = GetGroupMsgRequest.ADAPTER.decode(pull.payload)
        assertEquals(55L, request.data_!!.groupMids.single().groupId)
        assertEquals(800L, request.data_.groupMids.single().lastMsgId)
        assertEquals("1", request.data_.gettype)
        assertEquals(listOf(901L to "hi"), messages.map { it.id to it.content })
        assertEquals(7L, messages.single().senderId)
    }

    private fun serveSend(answer: CommitPersonalMsgResponse) = serve { frame ->
        when (frame.cmd) {
            1001 -> handshakeAnswer
            205001 -> answer.encode()
            205006 -> CommitReceivedPmsgResponse(data_ = CommitReceivedPmsgResponseData(readMsgId = 901)).encode()
            else -> null
        }
    }

    @Test
    fun `sends a text with its record id, encrypted`() = runBlocking {
        serveSend(CommitPersonalMsgResponse(data_ = CommitPersonalMsgResponseData(msgId = 902, groupId = 55, recordId = 90_001, toUid = 7)))

        val sent = dataSource.send(toUid = 7, content = "测试", recordId = 90_001)

        received.poll(5, TimeUnit.SECONDS)
        val frame = received.poll(5, TimeUnit.SECONDS)!!
        assertEquals(205001, frame.cmd)
        val request = CommitPersonalMsgRequest.ADAPTER.decode(frame.payload).data_!!
        assertEquals(7L, request.toUid)
        assertEquals(1, request.msgType)
        assertEquals("测试", request.content)
        assertEquals(90_001L, request.recordId)
        assertEquals(ImSent(messageId = 902, groupId = 55, recordId = 90_001), sent)
    }

    @Test
    fun `a message the server turns down fails with its reason`() = runBlocking {
        serveSend(
            CommitPersonalMsgResponse(
                data_ = CommitPersonalMsgResponseData(blockInfo = BlockInfo(blockErrno = 3, blockErrmsg = "对方设置了不接收私信")),
            )
        )

        val error = assertFailsWith<ImMessageRefusedException> { dataSource.send(toUid = 7, content = "x", recordId = 1) }

        assertEquals(3, error.code)
        assertEquals("对方设置了不接收私信", error.message)
    }

    @Test
    fun `an error from the server fails the send`() = runBlocking {
        serveSend(CommitPersonalMsgResponse(error = ImError(errorno = 110003, errmsg = "未登录")))

        val error = assertFailsWith<TiebaServerException> { dataSource.send(toUid = 7, content = "x", recordId = 1) }

        assertEquals(110003, error.code)
    }

    @Test
    fun `tells how far the user read`() = runBlocking {
        serveSend(CommitPersonalMsgResponse())

        dataSource.reportRead(groupId = 55, peerId = 7, messageId = 901)

        received.poll(5, TimeUnit.SECONDS)
        val frame = received.poll(5, TimeUnit.SECONDS)!!
        assertEquals(205006, frame.cmd)
        val request = CommitReceivedPmsgRequest.ADAPTER.decode(frame.payload).data_!!
        assertEquals(CommitReceivedPmsgRequestData(groupId = 55, toUid = 7, msgType = 22, msgId = 901), request)
    }
}
