package oolong.client.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/** The threads read before, as [oolong.client.data.history.ReadThreads] has them. */
val LocalReadThreads = staticCompositionLocalOf<State<Map<Long, Int>>> { mutableStateOf(emptyMap()) }

/** That a thread in a list was read before, and how many replies it got since. */
@Immutable
data class ReadMark(val newReplies: Int)

/** The mark of thread [threadId], which now has [replyCount] replies, or null while it wasn't read. */
@Composable
fun rememberReadMark(threadId: Long, replyCount: Int = 0): ReadMark? {
    val threads = LocalReadThreads.current
    // The whole history changes as one reads; a card only cares for its own thread
    val known by remember(threads, threadId) { derivedStateOf { threads.value[threadId] } }
    return known?.let { ReadMark(newReplies = if (it < 0) 0 else (replyCount - it).coerceAtLeast(0)) }
}
