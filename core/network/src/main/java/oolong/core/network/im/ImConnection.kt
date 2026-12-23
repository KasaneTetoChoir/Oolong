package oolong.core.network.im

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * One WebSocket connection to the message server. Requests are matched to their answers by
 * request id; frames nobody waits for go to the push handler.
 */
internal class ImConnection(
    private val client: OkHttpClient,
    private val url: String,
    /** Gets the frames nobody waits for: the server's pushes. */
    private val onPush: (ImFrame) -> Unit,
) {
    /** Encrypts frames once the handshake has handed the server its secret. */
    @Volatile
    var cipher: ImCipher? = null

    private val pending = ConcurrentHashMap<Int, CompletableDeferred<ImFrame>>()
    private val nextRequestId = AtomicInteger((System.currentTimeMillis() / 1000).toInt())
    private val opened = CompletableDeferred<Unit>()
    private val ended = CompletableDeferred<Throwable>()

    @Volatile
    var closed = false
        private set

    /** Why the connection ended, once it has. */
    @Volatile
    var failure: Throwable? = null
        private set

    private lateinit var socket: WebSocket

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            opened.complete(Unit)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val frame = try {
                ImFrame.decode(bytes.toByteArray(), cipher)
            } catch (e: Exception) {
                fail(IOException("Unreadable frame", e))
                webSocket.cancel()
                return
            }
            val waiting = pending.remove(frame.requestId)
            if (waiting != null) waiting.complete(frame) else onPush(frame)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, null)
            fail(IOException("Closed by the server: $code $reason"))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            fail(IOException("Closed: $code $reason"))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            fail(t)
        }
    }

    /** Opens the connection, waiting at most [timeoutMillis]. */
    suspend fun open(timeoutMillis: Long) {
        val request = Request.Builder().url(url).build()
        socket = client.newWebSocket(request, listener)
        try {
            withTimeout(timeoutMillis) { opened.await() }
        } catch (e: Exception) {
            cancel(e)
            throw e
        }
    }

    private fun cancel(cause: Throwable) {
        closed = true
        if (::socket.isInitialized) socket.cancel()
        fail(cause)
    }

    /** Sends [payload] as command [cmd] and waits at most [timeoutMillis] for its answer. */
    suspend fun request(cmd: Int, payload: ByteArray, encrypt: Boolean = true, timeoutMillis: Long = RequestTimeoutMillis): ImFrame {
        failure?.let { throw IOException("Connection ended", it) }
        val id = nextRequestId.incrementAndGet()
        val answer = CompletableDeferred<ImFrame>()
        pending[id] = answer
        val bytes = ImFrame.encode(ImFrame(cmd, id, payload), if (encrypt) checkNotNull(cipher) else null)
        try {
            if (!socket.send(bytes.toByteString())) throw IOException("Connection not open")
            return withTimeout(timeoutMillis) { answer.await() }
        } finally {
            pending.remove(id)
        }
    }

    fun close() {
        closed = true
        if (::socket.isInitialized) socket.close(1000, null)
        fail(IOException("Closed"))
    }

    /** Waits until the connection ends, and tells why. */
    suspend fun awaitEnd(): Throwable = ended.await()

    private fun fail(t: Throwable) {
        if (failure == null) failure = t
        ended.complete(failure ?: t)
        closed = true
        opened.completeExceptionally(t)
        pending.values.forEach { it.completeExceptionally(t) }
        pending.clear()
    }

    companion object {
        const val RequestTimeoutMillis = 8_000L
    }
}
