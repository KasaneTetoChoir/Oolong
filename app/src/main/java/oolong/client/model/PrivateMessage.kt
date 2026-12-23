package oolong.client.model

import androidx.compose.runtime.Immutable

/** A private message, sent by the user or by the other side of the conversation. */
@Immutable
data class PrivateMessage(
    val id: Long,
    val peerId: Long,
    val fromMe: Boolean,
    val content: Content,
    /** Unix time in seconds. */
    val time: Long,
    /** Whether the server has the message; only the user's own can be anything but [Delivery.Sent]. */
    val delivery: Delivery = Delivery.Sent,
    /** Why the server turned it down, when it did and said why. */
    val failure: String? = null,
    /** What a list knows it by: [id], but a text sent here keeps the one it had while being sent. */
    val key: Long = id,
) {
    enum class Delivery { Sent, Sending, Failed }

    @Immutable
    sealed interface Content {
        data class Text(val text: String) : Content

        /** At [url], up to 900 px on its longer side; the size is 0 when unknown. */
        data class Picture(val url: String, val width: Int, val height: Int) : Content

        /** At [url], [duration] milliseconds long, 0 when unknown. */
        data class Voice(val url: String, val duration: Int) : Content

        /** Of a kind the app can't show yet. */
        data object Unsupported : Content

        /** A note from the server inside the conversation, not written by either side. */
        data class Tip(val text: String) : Content
    }
}

/** A conversation as the list of them shows it: who with, the newest message, how many unread. */
@Immutable
data class PrivateChat(
    val peer: User,
    val last: PrivateMessage,
    val unread: Int,
    /** What the user has written to them and not sent, empty for nothing. */
    val draft: String = "",
)
