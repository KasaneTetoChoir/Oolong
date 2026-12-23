package oolong.client.ui.thread

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import oolong.client.R
import oolong.client.arch.Actions
import oolong.client.arch.ApplicationScope
import oolong.client.arch.LoadStatus
import oolong.client.arch.MessageController
import oolong.client.arch.PagerState
import oolong.client.arch.query.Loads
import oolong.client.arch.query.QueryClient
import oolong.client.arch.query.QueryPager
import oolong.client.arch.query.withLatestEntities
import oolong.client.data.block.BlockMemo
import oolong.client.data.block.BlockPlace
import oolong.client.data.block.BlockRuleSource
import oolong.client.data.block.BlockRules
import oolong.client.data.block.BlockVerdict
import oolong.client.data.block.check
import oolong.client.data.history.ReadPlace
import oolong.client.data.history.ThreadHistory
import oolong.client.data.post.SentReplies
import oolong.client.data.thread.FloorCursor
import oolong.client.data.thread.NewReplies
import oolong.client.data.thread.Posts
import oolong.client.data.thread.SubPostSortStore
import oolong.client.data.thread.SubPosts
import oolong.client.data.thread.ThreadActions
import oolong.client.data.thread.ThreadCursor
import oolong.client.data.thread.ThreadLoad
import oolong.client.data.thread.ThreadPage
import oolong.client.data.thread.ThreadQuery
import oolong.client.data.thread.ThreadRepository
import oolong.client.data.thread.ThreadSort
import oolong.client.data.thread.ThreadSortDefault
import oolong.client.data.thread.Threads
import oolong.client.data.thread.orWithoutPick
import oolong.client.model.Post
import oolong.client.model.PostContent
import oolong.client.model.SubPost
import oolong.client.model.ThreadDetail
import oolong.client.model.ThreadSummary
import oolong.client.model.User
import oolong.client.model.Viewer
import oolong.client.navigation.ThreadKey
import oolong.client.ui.reader.ReaderPositions

/** A reply and how the block rules block it, or some of the replies shown inside it, by their ids. */
@Immutable
data class PostItem(
    val post: Post,
    val block: BlockVerdict? = null,
    val subPostBlocks: ImmutableMap<Long, BlockVerdict> = persistentMapOf(),
) {
    val blocked: Boolean get() = block != null
}

/**
 * The replies a floor shows inside it once opened past the few its page brings: [subPosts] in
 * order, the first of them those, with how the block rules block them by id. [complete] once the
 * server has no more.
 */
@Immutable
data class FloorReplies(
    val subPosts: ImmutableList<SubPost> = persistentListOf(),
    val blocks: ImmutableMap<Long, BlockVerdict> = persistentMapOf(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    val complete: Boolean = false,
)

@Immutable
data class ThreadState(
    val query: ThreadQuery,
    /** Whether the server's pick is among the orders the replies can take. */
    val hasPick: Boolean = true,
    /** Shown until the thread loads. */
    val preview: ThreadSummary? = null,
    val thread: ThreadDetail? = null,
    val firstPost: Post? = null,
    val posts: PagerState<PostItem> = PagerState(),
    val viewer: Viewer = Viewer(null),
    /** The furthest page loaded, 0 when unknown, and the number of pages, for jumping to a page. */
    val currentPage: Int = 0,
    val totalPage: Int = 0,
    /** The floors opened to more of their replies, by post id. */
    val floorReplies: ImmutableMap<Long, FloorReplies> = persistentMapOf(),
)

sealed interface ThreadEffect {
    data object NavigateUp : ThreadEffect

    /** Scroll to the first reply, after jumping somewhere in the thread. */
    data object ScrollToFirstReply : ThreadEffect

    /** Scroll to a post that has just been loaded, such as the user's own reply. */
    data class ScrollToPost(val postId: Long) : ThreadEffect

    /** Offer to go on from [place], where the user last stopped reading. */
    data class OfferPlace(val place: ReadPlace) : ThreadEffect
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel(assistedFactory = ThreadViewModel.Factory::class)
class ThreadViewModel @AssistedInject constructor(
    @Assisted private val args: ThreadKey,
    private val repository: ThreadRepository,
    private val client: QueryClient,
    private val threads: ThreadActions,
    blockRuleSource: BlockRuleSource,
    private val history: ThreadHistory,
    private val messages: MessageController,
    @ApplicationScope private val applicationScope: CoroutineScope,
    readerPositions: ReaderPositions,
    sentReplies: SentReplies,
    subPostSort: SubPostSortStore? = null,
    defaultSort: ThreadSortDefault? = null,
) : ViewModel() {
    private val query = MutableStateFlow(args.query(defaultSort?.sort() ?: ThreadSort.OldestFirst))

    /** What each loaded page says about the thread, as opposed to its posts. */
    private val meta = MutableStateFlow(Meta())

    private data class Meta(
        val page: ThreadPage? = null,
        val maxPage: Int = 0,
    )

    /** The order the replies are in: the one asked for, unless the server has no pick for this thread. */
    private val sort: ThreadSort get() = query.value.sort.orWithoutPick(hasPick)
    private val hasPick: Boolean get() = meta.value.page?.hasPick ?: true

    /** The thread as the list it was opened from showed it, if it was. */
    private val preview = client.get(Threads, args.threadId)

    private val effects = Channel<ThreadEffect>(Channel.BUFFERED)
    val effect: Flow<ThreadEffect> = effects.receiveAsFlow()

    private val actions = Actions(viewModelScope)
    private val readUpTo = MutableStateFlow<Long?>(null)

    /**
     * How many replies the user knows the thread to have: the most any copy of it told, as those
     * differ by one for some threads, and the user's own since.
     */
    private val knownReplies = MutableStateFlow(preview?.replyCount ?: -1)

    /** Where the list was last loaded from as a whole, so that retrying loads the same place. */
    private var refreshKey: ThreadCursor = ThreadCursor.first(args.postId)
    private var scrollAfterRefresh = args.scrollToReply && args.postId == 0L

    /** A post to scroll to as soon as a page containing it loads. */
    private var scrollToPost: Long? = args.postId.takeIf { it != 0L }

    /** Holds the list shown; the one shown before is let go when another replaces it. */
    private var listJob: Job? = null

    /**
     * The posts of the query shown, kept by the app: a thread opened again, or just peeked at,
     * shows what was loaded of it, and turning a filter back off shows the list from before.
     */
    private val lists = MutableStateFlow(open(query.value, refreshKey))

    private val posts: QueryPager<ThreadCursor, Post, ThreadLoad> get() = lists.value

    private fun open(query: ThreadQuery, from: ThreadCursor): QueryPager<ThreadCursor, Post, ThreadLoad> {
        listJob?.cancel()
        val job = Job(viewModelScope.coroutineContext.job).also { listJob = it }
        return repository.posts.pager(viewModelScope + job, query, from)
    }

    /** Takes what the list loaded besides its posts, and scrolls to a post once a page brings it. */
    private suspend fun onLoads(loads: Loads<ThreadCursor, ThreadLoad>) {
        val latest = loads.latest ?: return
        val refreshed = loads.refreshed?.response?.page
        // Asking for newer posts and finding none brings nothing to take, unless the list was kept
        // from before with that as its latest load: then the thread is still to be taken
        val page = latest.response.page ?: refreshed?.takeIf { meta.value.page == null } ?: return
        // With no list's copy to go by, one more, which some threads' lists tell
        val replies = page.thread.replyCount + if (preview == null) 1 else 0
        knownReplies.update { maxOf(it, replies) }
        meta.update { meta ->
            meta.copy(
                page = page.copy(firstPost = page.firstPost ?: refreshed?.firstPost ?: meta.page?.firstPost),
                maxPage = if (latest.refreshed) page.currentPage else maxOf(meta.maxPage, page.currentPage, refreshed?.currentPage ?: 0),
            )
        }
        if (latest.refreshed && latest.cursor == refreshKey && scrollAfterRefresh) {
            scrollAfterRefresh = false
            effects.send(ThreadEffect.ScrollToFirstReply)
        }
        scrollToPost?.let { postId ->
            if (page.posts.items.any { it.id == postId } || page.firstPost?.id == postId) {
                scrollToPost = null
                effects.send(ThreadEffect.ScrollToPost(postId))
            }
        }
    }

    /** Block flags for each post, which most state changes leave as they are. */
    private val blocked = BlockMemo<Post, PostItem>()

    // Rules for one forum, or about the thread author, need to know the thread's
    private val origin = meta.map { meta -> meta.page?.thread?.let { ThreadOrigin(it.forum.name, it.author.id) } }.distinctUntilChanged()

    private val items: Flow<PagerState<PostItem>> = combine(
        lists.flatMapLatest { it.state },
        blockRuleSource.rules,
        origin,
    ) { state, rules, origin ->
        val items = blocked.map(rules to origin, state.items) { it.withBlocked(rules, origin) }
        PagerState(
            items = items,
            refresh = state.refresh,
            append = state.append,
            prepend = state.prepend,
            hasMore = state.hasMore,
            hasPrevious = state.hasPrevious,
        )
    }

    private val latestMeta = meta.withLatestEntities(client) { meta ->
        meta.copy(page = meta.page?.let { it.copy(thread = it.thread.copy(summary = Threads(it.thread.summary))) })
    }

    /** Floors opened to more of their replies, as far as they go, by post id. */
    private val opened = MutableStateFlow<PersistentMap<Long, OpenedFloor>>(persistentMapOf())
    private val openingJobs = mutableMapOf<Long, Job>()
    private val floorReplyMemos = mutableMapOf<Long, BlockMemo<SubPost, Pair<SubPost, BlockVerdict?>>>()

    // A reply liked here or on its own page shows liked in the floor too
    private val openedLatest = opened.withLatestEntities(client) { floors ->
        floors.mapValues { (_, floor) -> floor.copy(preview = floor.preview.map { SubPosts(it) }, fetched = floor.fetched.map { SubPosts(it) }) }
            .toPersistentMap()
    }

    private val floorReplies: Flow<ImmutableMap<Long, FloorReplies>> = combine(openedLatest, blockRuleSource.rules, origin) { opened, rules, origin ->
        if (opened.isEmpty()) {
            floorReplyMemos.clear()
            return@combine persistentMapOf()
        }
        floorReplyMemos.keys.retainAll(opened.keys)
        val memoKey = rules to origin
        opened.mapValues { (postId, floor) ->
            val all = floor.subPosts()
            val subPosts = all.take(floor.shown)
            val memo = floorReplyMemos.getOrPut(postId) { BlockMemo() }
            val checked = memo.map(memoKey, subPosts) { subPost ->
                subPost to rules.checkIn(origin, subPost.author, subPost.content)
            }
            FloorReplies(
                subPosts = subPosts.toImmutableList(),
                blocks = buildMap {
                    for ((subPost, verdict) in checked) {
                        if (verdict != null) put(subPost.id, verdict)
                    }
                }.toImmutableMap(),
                loading = floor.loading,
                failed = floor.failed,
                complete = floor.next == null && floor.shown >= all.size,
            )
        }.toImmutableMap()
    }

    val state: StateFlow<ThreadState> = combine(query, latestMeta, items, floorReplies) { query, meta, items, floorReplies ->
        val page = meta.page
        val hasPick = page?.hasPick ?: true
        val sort = query.sort.orWithoutPick(hasPick)
        ThreadState(
            query = query.copy(sort = sort),
            hasPick = hasPick,
            preview = preview.takeIf { page == null },
            thread = page?.thread,
            firstPost = page?.firstPost,
            posts = items,
            viewer = page?.viewer ?: Viewer(null),
            // In other orders, the replies loaded don't go by the pages oldest first, so which page shows is unknown
            currentPage = if (sort == ThreadSort.OldestFirst) meta.maxPage else 0,
            totalPage = page?.totalPage ?: 0,
            floorReplies = floorReplies,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ThreadState(query.value))

    init {
        lists.flatMapLatest { it.loads }.onEach(::onLoads).launchIn(viewModelScope)
        // Back from the reader, the page follows to where the reading stopped
        readerPositions.left(args.threadId).onEach(::showPost).launchIn(viewModelScope)
        sentReplies.to(args.threadId).onEach { onReplySent(it.postId, inPost = it.inPost) }.launchIn(viewModelScope)
        combine(meta.map { it.page?.thread }.filterNotNull(), readUpTo, knownReplies, ::Triple)
            .debounce(HISTORY_DELAY)
            // A reply the server picked without its floor marks no place to go on reading from
            .onEach { (thread, postId, replies) -> history.save(thread, query.value.seeLz, findPost(postId)?.takeIf { it.floor > 0 }, sort == ThreadSort.OldestFirst, meta.value.page?.firstPost, replies) }
            .launchIn(viewModelScope)
        offerPlace()
        // The replies under each post come in the new order, and those opened go back to them
        subPostSort?.changes?.drop(1)?.onEach {
            openingJobs.values.forEach { it.cancel() }
            openingJobs.clear()
            opened.value = persistentMapOf()
            repository.changed(args.threadId)
        }?.launchIn(viewModelScope)
    }

    /**
     * Once the thread is in, offers to go on from where it was last read to. Not when it opened at
     * some place already, or for something other than reading it from the start.
     */
    private fun offerPlace() {
        if (args.postId != 0L || args.scrollToReply || args.offline || args.replyDraft != null || args.from == ThreadPageFrom.FROM_STORE) return
        viewModelScope.launch {
            val place = history.place(args.threadId) ?: return@launch
            meta.first { it.page != null }
            if (sort != ThreadSort.OldestFirst) return@launch
            effects.send(ThreadEffect.OfferPlace(place))
        }
    }

    /** Goes to [place], among the author's floors alone if that is how it was read. */
    fun resumeAt(place: ReadPlace) {
        if (query.value.seeLz == place.seeLz) return goToPost(place.postId)
        query.update { it.copy(seeLz = place.seeLz) }
        scrollToPost = place.postId
        show(ThreadCursor.Anchor(place.postId))
    }

    /** Loads the thread again from its start, or from its newest post when newest first. */
    fun refresh() = refreshFrom(ThreadCursor.first())

    /** Loads the thread again from where it was last loaded, after an error. */
    fun retry() = posts.refresh(refreshKey)

    fun loadMore() = posts.loadMore()

    /** Pulling up past the end: looks for replies newer than the last one loaded. */
    fun loadLatest() {
        val last = posts.state.value.items.lastOrNull() ?: return
        if (sort.newReplies != NewReplies.AtEnd) return
        posts.loadMore(from = ThreadCursor.After(last.id))
    }

    /** The page before the first one loaded, or the newer posts when newest first. */
    fun loadPrevious() {
        if (sort.newReplies == NewReplies.AtTop) {
            val newest = posts.state.value.items.firstOrNull() ?: return refresh()
            val meta = meta.value
            posts.loadPrevious(
                from = ThreadCursor.newerThan(newest.id, meta.maxPage, meta.page?.lastPage ?: 0)
            )
        } else {
            posts.loadPrevious()
        }
    }

    /**
     * Opens the replies at page [page], which holds the same replies in both orders by time. Not in
     * the server's pick, which has no pages to jump to, nor newest first in a saved copy, whose
     * pages run the other way.
     */
    fun jumpToPage(page: Int) {
        if (!query.value.copy(sort = sort).canJump) return
        refreshFrom(ThreadCursor.Number(page), scrollToFirstReply = true)
    }

    /** The floor on screen, where the reader opens. */
    fun readingFloor(): Int = findPost(readUpTo.value)?.floor ?: 0

    /** Scrolls to post [postId], loading the thread from it unless it is loaded. */
    private fun showPost(postId: Long) {
        if (postId == readUpTo.value) return
        if (findPost(postId) != null) {
            effects.trySend(ThreadEffect.ScrollToPost(postId))
        } else {
            jumpToPost(postId)
        }
    }

    /** The floor of post [postId], or null while it isn't loaded. */
    fun floorOf(postId: Long): Int? = findPost(postId)?.floor

    /**
     * Goes to post [postId], as the picture viewer asks to show where a picture is: scrolled to
     * when loaded, else the thread loads from it. Even the post being read is scrolled to, which
     * may be only partly on screen.
     */
    fun goToPost(postId: Long) {
        if (findPost(postId) != null) effects.trySend(ThreadEffect.ScrollToPost(postId)) else jumpToPost(postId)
    }

    fun jumpToPost(postId: Long) {
        scrollToPost = postId
        refreshFrom(ThreadCursor.Anchor(postId))
    }

    fun setSeeLz(seeLz: Boolean) {
        if (query.value.seeLz == seeLz) return
        query.update { it.copy(seeLz = seeLz) }
        show(ThreadCursor.first())
    }

    fun setSort(sort: ThreadSort) {
        if (this.sort == sort) return
        query.update { it.copy(sort = sort) }
        show(ThreadCursor.first())
    }

    fun agreeThread() = actions.launch("agree-thread") {
        val thread = state.value.thread ?: return@launch
        runCatching { threads.agree(thread.summary, !thread.agree.agreed) }
            .onFailure { messages.showError(R.string.toast_agree_failed, it) }
    }

    /** Votes for [optionIds] in the thread's poll, shown at once and rolled back if it fails. */
    fun vote(optionIds: Set<Int>) = actions.launch("vote") {
        val thread = meta.value.page?.thread ?: return@launch
        val poll = thread.poll?.takeIf { !it.hasVoted && !it.closed && optionIds.isNotEmpty() } ?: return@launch
        updateThread {
            it.copy(
                poll = poll.copy(
                    options = poll.options.map { option -> if (option.id in optionIds) option.copy(votes = option.votes + 1) else option }
                        .toImmutableList(),
                    voters = poll.voters + 1,
                    hasVoted = true,
                    chosen = optionIds.toImmutableSet(),
                ),
            )
        }
        runCatching { repository.vote(thread, optionIds) }.onFailure { e ->
            updateThread { it.copy(poll = poll) }
            messages.showError(R.string.toast_vote_failed, e)
        }
    }

    fun agreePost(postId: Long) = actions.launch("agree-$postId") {
        val thread = meta.value.page?.thread ?: return@launch
        val post = posts.state.value.items.firstOrNull { it.id == postId } ?: return@launch
        runCatching { threads.agreePost(thread.id, thread.forum.id, postId, !post.agree.agreed) }
            .onFailure { messages.showError(R.string.toast_agree_failed, it) }
    }

    fun agreeSubPost(subPost: SubPost) = actions.launch("agree-${subPost.id}") {
        val thread = meta.value.page?.thread ?: return@launch
        runCatching { threads.agreeSubPost(thread.id, thread.forum.id, subPost.id, !subPost.agree.agreed) }
            .onFailure { messages.showError(R.string.toast_agree_failed, it) }
    }

    /** Stores the thread marked as read up to [post], by default the last one the user saw. */
    fun addStore(post: Post? = findPost(readUpTo.value)) = actions.launch("store") {
        val page = meta.value.page ?: return@launch
        val thread = page.thread
        val mark = post ?: page.firstPost ?: return@launch
        runCatching {
            repository.addStore(thread.id, mark.id, thread = thread, markFloor = mark.floor, firstPost = page.firstPost)
        }
            .onSuccess {
                updateThread { it.copy(storeMarkPostId = mark.id) }
                messages.show(R.string.message_add_favorite_success, mark.floor)
            }
            .onFailure { messages.showError(R.string.message_add_favorite_failure, it) }
    }

    fun removeStore() = actions.launch("store") {
        val page = meta.value.page ?: return@launch
        runCatching { repository.removeStore(page.thread.id, page.thread.forum.id, page.tbs) }
            .onSuccess {
                updateThread { it.copy(storeMarkPostId = null) }
                messages.show(R.string.message_remove_favorite_success)
            }
            .onFailure { messages.showError(R.string.delete_store_failure, it) }
    }

    /** The post the store mark would move to on leaving, or null when there is nothing to update. */
    fun storeMarkUpdate(): Post? {
        val thread = meta.value.page?.thread ?: return null
        val post = findPost(readUpTo.value) ?: return null
        return post.takeIf { thread.isStored && thread.storeMarkPostId != post.id && post.floor > 0 }
    }

    /** Leaves the thread, moving the store mark to the post [postId] on the way out. */
    fun leaveUpdatingStoreMark(postId: Long) {
        val page = meta.value.page ?: return
        val thread = page.thread
        val markFloor = findPost(postId)?.floor ?: 0
        // The page closes right away, so the request must not be tied to it
        applicationScope.launch {
            runCatching {
                repository.addStore(thread.id, postId, thread = thread, markFloor = markFloor, firstPost = page.firstPost)
            }
                .onSuccess { messages.show(R.string.message_update_collect_mark_success) }
                .onFailure { messages.showError(R.string.message_update_collect_mark_failed, it) }
        }
        effects.trySend(ThreadEffect.NavigateUp)
    }

    fun deletePost(post: Post) = actions.launch("delete-${post.id}") {
        val page = meta.value.page ?: return@launch
        val own = post.author.id == page.viewer.user?.id
        runCatching { repository.deletePost(page.thread, post.id, ownPost = own, tbs = page.tbs) }
            .onSuccess {
                posts.update { items -> items.filterNot { it.id == post.id } }
                messages.show(R.string.toast_delete_success)
            }
            .onFailure { messages.showError(R.string.toast_delete_failure, it) }
    }

    fun deleteThread() = actions.launch("delete-thread") {
        val page = meta.value.page ?: return@launch
        val own = page.thread.author.id == page.viewer.user?.id
        runCatching { repository.deleteThread(page.thread, ownThread = own, tbs = page.tbs) }
            .onSuccess { effects.send(ThreadEffect.NavigateUp) }
            .onFailure { messages.showError(R.string.toast_delete_failure, it) }
    }

    /**
     * Shows [REPLIES_PER_OPENING] more of the replies inside [post], loading pages of them as needed,
     * after the few the thread's page brings.
     */
    fun openSubPosts(post: Post) {
        val start = opened.value[post.id] ?: OpenedFloor(preview = post.subPosts, shown = post.subPosts.size, next = FloorCursor(1))
        if (start.loading) return
        val forumId = meta.value.page?.thread?.forum?.id ?: return
        val target = start.shown + REPLIES_PER_OPENING
        openingJobs[post.id] = viewModelScope.launch {
            var floor = start.copy(loading = true, failed = false)
            opened.update { it.put(post.id, floor) }
            floor = try {
                while (floor.subPosts().size < target) {
                    val next = floor.next ?: break
                    val page = repository.floor(args.threadId, post.id, forumId, next, floor.preview.map { it.id })
                    floor = floor.copy(fetched = floor.fetched + page.subPosts.items, next = page.subPosts.next)
                }
                floor.copy(shown = minOf(target, floor.subPosts().size), loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                floor.copy(loading = false, failed = true)
            }
            opened.update { it.put(post.id, floor) }
        }
    }

    /** Back to the few replies inside post [postId] that the thread's page brings. */
    fun closeSubPosts(postId: Long) {
        openingJobs.remove(postId)?.cancel()
        opened.update { it.remove(postId) }
    }

    /**
     * The user's reply was sent: load it and show it. A reply inside post [inPost] updates that
     * post where it is.
     */
    private fun onReplySent(newPostId: Long, inPost: Long? = null) {
        repository.changed(args.threadId)
        knownReplies.update { if (it < 0) it else it + 1 }
        if (inPost != null) return reloadPost(inPost)
        when (sort.newReplies) {
            NewReplies.AtTop -> loadPrevious()

            // With more to read before it, it comes in its turn
            NewReplies.AtEnd -> if (!posts.state.value.hasMore) posts.loadMore(from = ThreadCursor.Anchor(newPostId))

            // The server's pick has no place for it; it shows where it is picked once loaded again
            NewReplies.Nowhere -> Unit
        }
    }

    /**
     * Whether the list as shown has a place for the user's own new floor: not in the server's pick,
     * nor among the author's floors alone unless the user is the author.
     */
    fun showsOwnReplies(): Boolean {
        if (sort.newReplies == NewReplies.Nowhere) return false
        val page = meta.value.page ?: return false
        return !query.value.seeLz || page.viewer.user?.id == page.thread.author.id
    }

    /** Goes to post [postId] the user has just sent, once the page with it is in if that is loading. */
    fun goToSentReply(postId: Long) {
        val list = posts.state.value
        if (findPost(postId) == null && (list.append == LoadStatus.Loading || list.prepend == LoadStatus.Loading)) scrollToPost = postId else goToPost(postId)
    }

    private fun reloadPost(postId: Long) = actions.launch("reload-$postId") {
        runCatching { repository.page(query.value, ThreadCursor.Anchor(postId)) }
            .onSuccess { page ->
                val reloaded = page.posts.items.firstOrNull { it.id == postId } ?: return@onSuccess
                client.update(Posts, postId) { reloaded }
            }
    }

    /** The last post on screen, which history and the store mark remember. */
    fun onReadUpTo(postId: Long) {
        readUpTo.value = postId
    }

    /** Shows the list of the query now asked for, as kept if it is, from [from]. */
    private fun show(from: ThreadCursor) {
        refreshKey = from
        scrollAfterRefresh = false
        lists.value = open(query.value, from)
    }

    private fun refreshFrom(key: ThreadCursor, scrollToFirstReply: Boolean = false) {
        refreshKey = key
        scrollAfterRefresh = scrollToFirstReply
        posts.refresh(key)
    }

    private fun findPost(postId: Long?): Post? {
        postId ?: return null
        return posts.state.value.items.firstOrNull { it.id == postId }
            ?: meta.value.page?.firstPost?.takeIf { it.id == postId }
    }

    private fun updateThread(transform: (ThreadDetail) -> ThreadDetail) {
        meta.update { meta ->
            meta.copy(page = meta.page?.let { it.copy(thread = transform(it.thread)) })
        }
    }

    @AssistedFactory
    interface Factory {
        fun create(args: ThreadKey): ThreadViewModel
    }

    private companion object {
        const val HISTORY_DELAY = 1_000L

        /** How many more replies inside a floor each opening shows. */
        const val REPLIES_PER_OPENING = 10
    }
}

/**
 * A floor opened to more of its replies: the [preview] its page brought, those [fetched] from the
 * pages of the replies, the [shown] first of both, and the page to load next, null past the last.
 */
private data class OpenedFloor(
    val preview: List<SubPost>,
    val shown: Int,
    val next: FloorCursor?,
    val fetched: List<SubPost> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
) {
    private val merged: List<SubPost> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        (preview + fetched).distinctBy { it.id }
    }

    /** The pages of the replies start with those the preview has. */
    fun subPosts(): List<SubPost> = merged
}

/** Where a thread's posts were written: its forum, by name, and who started it. */
private data class ThreadOrigin(val forum: String, val authorId: Long)

private fun BlockRules.checkIn(origin: ThreadOrigin?, author: User, content: List<PostContent>) = check(
    author, content, BlockPlace.Thread, forum = origin?.forum,
    byThreadAuthor = origin != null && author.id == origin.authorId,
)

private fun Post.withBlocked(rules: BlockRules, origin: ThreadOrigin?): PostItem {
    val post = this
    fun check(author: User, content: List<PostContent>) = rules.checkIn(origin, author, content)
    return PostItem(
        post = post,
        block = check(post.author, post.content),
        subPostBlocks = post.subPosts
            .mapNotNull { subPost -> check(subPost.author, subPost.content)?.let { subPost.id to it } }
            .toMap()
            .toImmutableMap(),
    )
}
