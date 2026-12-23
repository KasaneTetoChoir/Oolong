package oolong.client.ui.user.member

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import oolong.client.arch.Actions
import oolong.client.arch.LoadStatus
import oolong.client.arch.Page
import oolong.client.arch.PagerState
import oolong.client.arch.query.QueryClient
import oolong.client.arch.query.pager
import oolong.client.data.thread.Threads
import oolong.client.data.user.UserRepository
import oolong.client.model.ForumMember
import oolong.client.model.ThreadSummary
import oolong.client.model.UserThread
import oolong.client.navigation.ForumMemberSheetKey

@Immutable
data class ForumMemberState(
    val name: String,
    val portrait: String,
    val forumName: String,
    /** The level the sheet was opened from, until [member] is in. */
    val level: Int,
    val member: ForumMember? = null,
    /** How loading [member] went. */
    val load: LoadStatus = LoadStatus.Loading,
    val threads: PagerState<ThreadSummary> = PagerState(),
    /** Whether the user hides what they post from others. */
    val threadsHidden: Boolean = false,
)

/** How a user stands in a forum, and the threads they started there. */
@HiltViewModel(assistedFactory = ForumMemberViewModel.Factory::class)
class ForumMemberViewModel @AssistedInject constructor(
    @Assisted private val key: ForumMemberSheetKey,
    private val repository: UserRepository,
    client: QueryClient,
) : ViewModel() {
    private val actions = Actions(viewModelScope)
    private val own = MutableStateFlow(ForumMemberState(key.name, key.portrait, key.forumName, key.level))

    private val pager = client.pager(
        scope = viewModelScope,
        initialKey = 1,
        itemKey = { thread: ThreadSummary -> thread.id },
        normalize = { Threads(it) },
    ) { page ->
        val result = repository.posts(key.uid, threads = true, page = page, forumId = key.forumId)
        if (page == 1) own.update { it.copy(threadsHidden = result.hidden) }
        Page(result.posts.items.mapNotNull { (it as? UserThread)?.thread }, next = result.posts.next)
    }

    val state: StateFlow<ForumMemberState> = combine(own, pager.state) { own, threads -> own.copy(threads = threads) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, own.value)

    init {
        loadMember()
        pager.refresh()
    }

    /** Loads again what failed to. */
    fun retry() {
        if (own.value.load is LoadStatus.Error) loadMember()
        if (pager.state.value.refresh is LoadStatus.Error) pager.refresh() else pager.loadMore()
    }

    fun loadMore() = pager.loadMore()

    private fun loadMember() = actions.launch("member") {
        own.update { it.copy(load = LoadStatus.Loading) }
        runCatching { repository.forumMember(key.portrait, key.forumId) }
            .onSuccess { member -> own.update { it.copy(member = member, load = LoadStatus.Idle) } }
            .onFailure { e -> own.update { it.copy(load = LoadStatus.Error(e)) } }
    }

    @AssistedFactory
    interface Factory {
        fun create(key: ForumMemberSheetKey): ForumMemberViewModel
    }
}
