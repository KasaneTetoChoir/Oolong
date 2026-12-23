package oolong.client.model

import kotlinx.serialization.Serializable

@Serializable
data class ThreadHistoryInfoBean(
    val isSeeLz: Boolean = false,
    val pid: String? = null,
    val forumName: String? = null,
    val floor: String? = null,
    /** A small picture of the thread: its first picture, or its video's cover. */
    val thumbnail: String? = null,
    val forumAvatar: String? = null,
    /** Whether the floors were read oldest first, so that [floor] says how far; the other orders start anywhere. */
    val inOrder: Boolean = true,
)
