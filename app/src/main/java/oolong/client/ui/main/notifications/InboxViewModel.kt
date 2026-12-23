package oolong.client.ui.main.notifications

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import oolong.client.data.account.AccountRepository
import oolong.client.data.notification.NotificationRepository
import oolong.client.data.privatemessage.PrivateMessageRepository
import oolong.client.model.UnreadCounts
import javax.inject.Inject

/** The entries at the top of the inbox, each opening its own list. */
enum class InboxEntry { Replies, Mentions, Likes, Fans }

/** The counts the server gives, less what the user already opened. */
@Immutable
data class InboxState(
    val counts: Map<InboxEntry, Int> = emptyMap(),
    val refreshing: Boolean = false,
) {
    fun count(entry: InboxEntry): Int = counts[entry] ?: 0
}

/**
 * Remembers, per entry, the count shown when the user opened it. The server clears a count only
 * once its list is read, which for some lists comes later or not at all, so until the count
 * changes it stays hidden; a count that moves on (a new reply, or the server clearing it) shows again.
 */
class SeenCounts {
    private val seen = mutableMapOf<InboxEntry, Int>()

    fun open(entry: InboxEntry, count: Int) {
        if (count > 0) seen[entry] = count
    }

    fun shown(entry: InboxEntry, server: Int): Int {
        val opened = seen[entry] ?: return server
        if (server == opened) return 0
        seen.remove(entry)
        return server
    }
}

/** The inbox's unread counts, loaded when it shows and when pulled, and as the server pushes them. */
@HiltViewModel
class InboxViewModel @Inject constructor(
    private val repository: NotificationRepository,
    private val accounts: AccountRepository,
    privateMessages: PrivateMessageRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(InboxState())
    val state: StateFlow<InboxState> = _state.asStateFlow()

    private val seen = SeenCounts()
    private var server = UnreadCounts()
    private var loading: Job? = null

    init {
        // While the private message server is connected, it says at once when a count changes
        viewModelScope.launch {
            privateMessages.liveCounts.filterNotNull().collect { counts ->
                server = counts
                _state.update { it.copy(counts = shownCounts()) }
            }
        }
    }

    /** The signed-in user, whose followers the fans entry lists; null when signed out. */
    val account get() = accounts.current.value

    fun refresh() {
        if (accounts.current.value == null || loading?.isActive == true) return
        loading = viewModelScope.launch {
            _state.update { it.copy(refreshing = true) }
            try {
                server = repository.unread()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The counts are a hint; the lists themselves say what failed
            } finally {
                _state.update { InboxState(counts = shownCounts(), refreshing = false) }
            }
        }
    }

    /** The user opened [entry]: its count stops showing until it changes. */
    fun open(entry: InboxEntry) {
        seen.open(entry, serverCount(entry))
        _state.update { it.copy(counts = shownCounts()) }
    }

    private fun serverCount(entry: InboxEntry): Int = when (entry) {
        InboxEntry.Replies -> server.replies
        InboxEntry.Mentions -> server.mentions
        InboxEntry.Likes -> server.likes
        InboxEntry.Fans -> server.fans
    }

    private fun shownCounts(): Map<InboxEntry, Int> = InboxEntry.entries.associateWith { seen.shown(it, serverCount(it)) }
}
