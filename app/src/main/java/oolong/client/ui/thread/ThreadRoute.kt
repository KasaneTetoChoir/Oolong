package oolong.client.ui.thread

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.Text
import androidx.compose.material.rememberScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import oolong.client.R
import oolong.client.data.draft.DraftContent
import oolong.client.data.link.postUrl
import oolong.client.data.post.ReplyTarget
import oolong.client.data.settings.SettingKeys
import oolong.client.data.settings.settingAsState
import oolong.client.data.thread.NewReplies
import oolong.client.model.PostContent
import oolong.client.navigation.ForumKey
import oolong.client.navigation.ForumMemberSheetKey
import oolong.client.navigation.Navigator
import oolong.client.navigation.ProvideNavigator
import oolong.client.navigation.ReaderKey
import oolong.client.navigation.SubPostsSheetKey
import oolong.client.navigation.ThreadKey
import oolong.client.navigation.UserProfileKey
import oolong.client.ui.components.LocalCopySheets
import oolong.client.ui.designsystem.AppToast
import oolong.client.ui.designsystem.ConfirmDialog
import oolong.client.ui.designsystem.MyBackHandler
import oolong.client.ui.designsystem.rememberDialogState
import oolong.client.ui.photoview.LocalPhotoFloors
import oolong.client.ui.photoview.PhotoFloors
import oolong.client.ui.reply.ChromeSurface
import oolong.client.ui.reply.ReplyTo
import oolong.client.ui.reply.openInOfficialClient
import oolong.client.ui.reply.participants
import oolong.client.ui.reply.rememberReplyChromeState
import oolong.client.ui.reply.rememberReplyComposer
import oolong.client.util.TiebaUtil
import oolong.client.util.toastShort

/**
 * The thread page: connects [ThreadScreen] to its view model, navigation and the things only a
 * page can do, such as sharing.
 */
@OptIn(ExperimentalMaterialApi::class)
@Composable
fun ThreadRoute(
    navigator: Navigator,
    from: String,
    extra: ThreadPageExtra?,
    replyDraft: String? = null,
    viewModel: ThreadViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val copySheets = LocalCopySheets.current
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val scaffoldState = rememberScaffoldState()
    val chrome = rememberReplyChromeState()
    val reply = rememberReplyComposer(chrome)
    val lzRole = stringResource(R.string.tip_lz)
    val floorRole = stringResource(R.string.mention_role_floor)
    reply.participants = {
        val current = viewModel.state.value
        val people = sequence {
            current.thread?.author?.let { yield(it to lzRole) }
            current.posts.items.forEach { item ->
                yield(item.post.author to if (item.post.floor > 0) String.format(floorRole, item.post.floor) else "")
                item.post.subPosts.forEach { yield(it.author to "") }
            }
        }
        participants(people, current.viewer.user?.id)
    }
    val hideReply by settingAsState(SettingKeys.HideReply)
    val hideBlocked by settingAsState(SettingKeys.HideBlockedContent)

    val landed = remember { LandedFloor() }
    val photoFloors = remember(viewModel) {
        object : PhotoFloors {
            override fun floorOf(postId: Long): Int? = viewModel.floorOf(postId)
            override fun show(threadId: Long, postId: Long) = viewModel.goToPost(postId)
        }
    }
    val resources = LocalResources.current
    LaunchedEffect(viewModel) {
        var scrolling: Job? = null
        viewModel.effect.collect { effect ->
            when (effect) {
                ThreadEffect.NavigateUp -> navigator.navigateUp()
                // To the reply count above the replies, once the first reply is under it
                ThreadEffect.ScrollToFirstReply -> {
                    scrolling?.cancel()
                    scrolling = launch {
                        listState.scrollOnceShown(viewModel.state, itemsAfter = 1) { state ->
                            FIRST_REPLY_INDEX.takeIf { state.thread != null && state.posts.items.isNotEmpty() }
                        }
                    }
                }

                is ThreadEffect.ScrollToPost -> {
                    scrolling?.cancel()
                    scrolling = launch {
                        if (listState.scrollOnceShown(viewModel.state) { it.indexOfPost(effect.postId) }) landed.land(effect.postId)
                    }
                }

                is ThreadEffect.OfferPlace -> launch {
                    val text = resources.getString(R.string.message_thread_last_read, effect.place.floor)
                    if (AppToast.ask(text, resources.getString(R.string.button_resume_reading))) viewModel.resumeAt(effect.place)
                }
            }
        }
    }

    // Opened from the thread store while the thread has posts past the stored mark
    var offeredStoreUpdate by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (offeredStoreUpdate || from != ThreadPageFrom.FROM_STORE || extra !is ThreadPageFromStoreExtra) {
            return@LaunchedEffect
        }
        offeredStoreUpdate = true
        val load = AppToast.ask(
            resources.getString(R.string.message_store_thread_update, extra.maxFloor),
            resources.getString(R.string.button_load_new),
        )
        if (load) viewModel.jumpToPost(extra.maxPid)
    }

    val storeMarkDialog = rememberDialogState()
    // Kept with the dialog, which is shown again after the page is made anew, so it never asks about no floor
    var storeMarkPostId by rememberSaveable { mutableStateOf<Long?>(null) }
    var storeMarkFloor by rememberSaveable { mutableIntStateOf(0) }
    // Only a stored thread may ask about its store mark on leaving; any other leaves by the navigation's
    // own back, so the gesture peeks
    MyBackHandler(enabled = chrome.surface == ChromeSurface.None && state.thread?.isStored == true) {
        val update = viewModel.storeMarkUpdate()
        if (update != null) {
            storeMarkPostId = update.id
            storeMarkFloor = update.floor
            storeMarkDialog.show()
        } else {
            navigator.navigateUp()
        }
    }
    ConfirmDialog(
        dialogState = storeMarkDialog,
        onConfirm = { storeMarkPostId?.let(viewModel::leaveUpdatingStoreMark) ?: navigator.navigateUp() },
        onCancel = { navigator.navigateUp() },
        // Going back again leaves without moving the mark, as 取消 does
        onBack = { navigator.navigateUp() },
    ) {
        Text(text = stringResource(R.string.message_update_collect_mark, storeMarkFloor))
    }

    // The page stays where the user was reading: only a new floor right by what is on screen is
    // scrolled to, and any other is a button away
    SideEffect {
        reply.announceSent = { message, postId, inPost ->
            val current = viewModel.state.value
            when {
                inPost || !viewModel.showsOwnReplies() -> context.toastShort(message)
                listState.isWhereRepliesComeIn(current, except = postId) -> {
                    context.toastShort(message)
                    viewModel.goToSentReply(postId)
                }

                else -> coroutineScope.launch {
                    if (AppToast.ask(message, resources.getString(R.string.button_view))) viewModel.goToSentReply(postId)
                }
            }
        }
    }

    // The reply's draft is listed by the thread's title
    SideEffect { reply.threadTitle = state.thread?.title.orEmpty() }
    // A draft taken up from the drafts opens the composer as it was left, once the thread is in
    var draftOpened by rememberSaveable { mutableStateOf(replyDraft == null) }
    val threadLoaded = state.thread != null
    LaunchedEffect(threadLoaded) {
        if (draftOpened || !threadLoaded || replyDraft == null) return@LaunchedEffect
        draftOpened = true
        val draft = reply.viewModel.draft(replyDraft) ?: return@LaunchedEffect
        val content = draft.content as? DraftContent.Reply ?: return@LaunchedEffect
        reply.open(
            target = ReplyTarget(
                forumId = draft.forumId,
                forumName = draft.forumName,
                threadId = draft.threadId,
                postId = draft.postId.takeIf { it != 0L },
                subPostId = draft.subPostId.takeIf { it != 0L },
                replyUserId = content.replyUserId,
            ),
            replyTo = content.replyTo?.let { ReplyTo(it.name, it.portrait, it.floor, it.quote) },
            subPostAuthor = content.subPostAuthor?.takeIf { it.size == 2 }?.let { it[0] to it[1] },
        )
    }
    val onEvent: (ThreadEvent) -> Unit = remember(viewModel, navigator, context, coroutineScope, listState, reply, copySheets) {
        { event ->
            val current = viewModel.state.value
            val thread = current.thread
            // A saved copy is only read: what would change something on the server waits for the thread online
            if (current.query.offline && event.needsServer) {
                context.toastShort(R.string.offline_unavailable)
            } else when (event) {
                ThreadEvent.Back -> navigator.navigateUp()
                ThreadEvent.Refresh -> viewModel.refresh()
                ThreadEvent.Retry -> viewModel.retry()
                ThreadEvent.LoadMore -> viewModel.loadMore()
                ThreadEvent.LoadLatest -> viewModel.loadLatest()
                ThreadEvent.LoadPrevious -> viewModel.loadPrevious()
                is ThreadEvent.SetSeeLz -> {
                    if (event.seeLz != current.query.seeLz) listState.keepRepliesStart()
                    viewModel.setSeeLz(event.seeLz)
                }

                is ThreadEvent.SetSort -> {
                    if (event.sort != current.query.sort) listState.keepRepliesStart()
                    viewModel.setSort(event.sort)
                }

                ThreadEvent.OpenReader -> navigator.navigate(
                    ReaderKey(
                        current.query.threadId,
                        thread?.forum?.id ?: current.query.forumId,
                        floor = viewModel.readingFloor(),
                        offline = current.query.offline,
                    )
                )
                is ThreadEvent.JumpToPage -> viewModel.jumpToPage(event.page)
                ThreadEvent.OpenMenu -> Unit
                ThreadEvent.AgreeThread -> viewModel.agreeThread()
                is ThreadEvent.AgreePost -> viewModel.agreePost(event.postId)
                is ThreadEvent.AgreeSubPost -> viewModel.agreeSubPost(event.subPost)
                is ThreadEvent.ShowMoreSubPosts -> viewModel.openSubPosts(event.post)
                is ThreadEvent.ShowFewerSubPosts -> viewModel.closeSubPosts(event.postId)
                is ThreadEvent.Vote -> viewModel.vote(event.optionIds)
                ThreadEvent.OpenForum -> thread?.let { navigator.navigate(ForumKey(it.forum.name)) }
                is ThreadEvent.OpenUser -> navigator.navigate(UserProfileKey(event.userId))
                is ThreadEvent.OpenForumMember -> thread?.forum?.let { forum ->
                    navigator.navigate(
                        ForumMemberSheetKey(
                            uid = event.user.id,
                            name = event.user.displayName,
                            portrait = event.user.portrait,
                            level = event.user.level,
                            forumId = forum.id,
                            forumName = forum.name,
                        )
                    )
                }

                is ThreadEvent.Reply -> if (thread != null) {
                    val post = event.post
                    val subPost = event.subPost
                    val replyTo = subPost?.author ?: post?.author
                    coroutineScope.launch {
                        reply.open(
                            target = ReplyTarget(
                                forumId = thread.forum.id,
                                forumName = thread.forum.name,
                                threadId = thread.id,
                                postId = post?.id,
                                subPostId = subPost?.id,
                                replyUserId = replyTo?.id,
                            ),
                            replyTo = if (post != null && replyTo != null) {
                                ReplyTo(
                                    name = replyTo.displayName,
                                    portrait = replyTo.portrait,
                                    floor = post.floor,
                                    quote = (subPost?.content ?: post.content).plainText(),
                                )
                            } else null,
                            subPostAuthor = subPost?.author?.let { it.portrait to it.displayName },
                        )
                    }
                }

                is ThreadEvent.OpenSubPosts -> if (thread != null) {
                    navigator.navigate(
                        SubPostsSheetKey(
                            forumId = thread.forum.id,
                            threadId = thread.id,
                            postId = event.post.id,
                            subPostId = event.subPostId,
                            // A reply opened in place may be past the first page, so the page loads
                            // around it; those the thread came with are on the first page
                            loadFromSubPost = event.subPostId != 0L && event.post.subPosts.none { it.id == event.subPostId },
                            previewIds = event.post.subPosts.map { it.id },
                        )
                    )
                }

                is ThreadEvent.OpenOriginThread ->
                    navigator.navigate(ThreadKey(threadId = event.threadId, forumId = event.forumId))

                is ThreadEvent.Copy -> copySheets?.show(event.content)
                is ThreadEvent.Report -> coroutineScope.launch {
                    TiebaUtil.reportPost(context, navigator, event.postId.toString())
                }

                ThreadEvent.ReportThread -> thread?.let {
                    coroutineScope.launch { TiebaUtil.reportPost(context, navigator, it.firstPostId.toString()) }
                }

                ThreadEvent.Share -> TiebaUtil.shareText(
                    context,
                    "https://tieba.baidu.com/p/${current.query.threadId}",
                    thread?.title ?: current.preview?.title,
                )

                ThreadEvent.OpenInOfficialClient -> openInOfficialClient(context, current.query.threadId, postId = null)
                ThreadEvent.CopyLink -> TiebaUtil.copyText(
                    context,
                    "https://tieba.baidu.com/p/${current.query.threadId}?see_lz=${if (current.query.seeLz) 1 else 0}"
                )

                is ThreadEvent.CopyPostLink ->
                    TiebaUtil.copyText(context, postUrl(current.query.threadId, event.postId, event.subPostId))

                is ThreadEvent.StoreAt -> viewModel.addStore(event.post)
                ThreadEvent.StoreAtLastRead -> viewModel.addStore()
                ThreadEvent.RemoveStore -> viewModel.removeStore()
                is ThreadEvent.DeletePost -> viewModel.deletePost(event.post)
                ThreadEvent.DeleteThread -> viewModel.deleteThread()
                is ThreadEvent.ReadUpTo -> viewModel.onReadUpTo(event.postId)
            }
        }
    }

    ProvideNavigator(navigator = navigator) {
        CompositionLocalProvider(LocalLandedFloor provides landed, LocalPhotoFloors provides photoFloors) {
            ThreadScreen(
                state = state,
                onEvent = onEvent,
                preferences = ThreadPreferences(hideReply = hideReply, hideBlocked = hideBlocked),
                listState = listState,
                scaffoldState = scaffoldState,
                chrome = chrome,
                reply = reply,
            )
        }
    }
}

/** The words of a post, for quoting it: its text, without pictures or other media. */
private fun List<PostContent>.plainText(): String =
    filterIsInstance<PostContent.Text>().joinToString("") { text -> text.spans.joinToString("") { it.text } }.trim()

/**
 * Whether a new floor comes in next to what is on screen: the last floor of a thread loaded to its
 * end, or newest first the first one, [except] the new one itself.
 */
private fun LazyListState.isWhereRepliesComeIn(state: ThreadState, except: Long): Boolean {
    val floors = state.posts.items
    val next = when (state.query.sort.newReplies) {
        NewReplies.AtEnd -> if (state.posts.hasMore) return false else floors.lastOrNull { it.post.id != except }
        NewReplies.AtTop -> floors.firstOrNull { it.post.id != except }
        NewReplies.Nowhere -> return false
    } ?: return true
    val key = "$POST_KEY_PREFIX${next.post.id}"
    return layoutInfo.visibleItemsInfo.any { it.key == key }
}

/**
 * Scrolls to the item [indexIn] finds, once the list shows it and [itemsAfter] more. A scroll
 * asked for comes with the page that brought what it scrolls to, ahead of the state and the list
 * that show that page; one made at once would find the item missing, or stop short at the end of
 * a list too short yet to bring it to the top. Gives up after a while, as when the page never
 * shows.
 */
private suspend fun LazyListState.scrollOnceShown(
    state: Flow<ThreadState>,
    itemsAfter: Int = 0,
    indexIn: (ThreadState) -> Int?,
): Boolean = withTimeoutOrNull(SCROLL_WAIT_MILLIS) {
    val index = state.mapNotNull(indexIn).first()
    snapshotFlow { layoutInfo.totalItemsCount }.first { it > index + itemsAfter }
    scrollToItem(index)
    true
} ?: false

private const val SCROLL_WAIT_MILLIS = 5_000L
