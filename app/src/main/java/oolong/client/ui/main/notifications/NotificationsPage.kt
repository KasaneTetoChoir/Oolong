package oolong.client.ui.main.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import oolong.client.R
import oolong.client.model.NotificationType
import oolong.client.navigation.LocalNavigator
import oolong.client.navigation.Navigator
import oolong.client.navigation.NotificationsKey
import oolong.client.navigation.ProvideNavigator
import oolong.client.navigation.UserFollowsKey
import oolong.client.ui.designsystem.BackNavigationIcon
import oolong.client.ui.designsystem.GlassScaffold
import oolong.client.ui.designsystem.GlassTopBar
import oolong.client.ui.designsystem.GlassTopBarTitle
import oolong.client.ui.designsystem.MyLazyColumn
import oolong.client.ui.designsystem.PullRefresh
import oolong.client.ui.designsystem.plus
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.main.MainTabs
import oolong.client.ui.main.OnTabReselected
import oolong.client.ui.main.notifications.chats.FollowPrivateMessages
import oolong.client.ui.main.notifications.chats.PrivateChatsViewModel
import oolong.client.ui.main.notifications.chats.openChat
import oolong.client.ui.main.notifications.chats.privateChats
import oolong.client.ui.main.notifications.chats.rememberDeleteChat
import oolong.client.ui.main.notifications.likes.ReceivedLikesListPage
import oolong.client.ui.main.notifications.list.NotificationsListPage
import oolong.core.designsystem.theme.Corners
import oolong.core.designsystem.theme.PressFeedback

/** The notification lists a [NotificationsKey] opens, by number, as links and notifications name them. */
enum class NotificationList { Replies, Mentions, Likes }

/** The list [NotificationsKey.initialTab] names; anything unknown is the replies. */
fun notificationList(index: Int): NotificationList = NotificationList.entries.getOrElse(index) { NotificationList.Replies }

/** One notification list as a page of its own: replies to the user, mentions of them, or likes. */
@Composable
fun NotificationsPage(
    navigator: Navigator = LocalNavigator.current,
    initialTab: Int = 0,
) {
    val list = notificationList(initialTab)
    ProvideNavigator(navigator = navigator) {
        GlassScaffold(
            backgroundColor = Color.Transparent,
            topBar = {
                GlassTopBar(
                    title = {
                        GlassTopBarTitle(
                            text = stringResource(
                                id = when (list) {
                                    NotificationList.Replies -> R.string.title_reply_me
                                    NotificationList.Mentions -> R.string.title_at_me
                                    NotificationList.Likes -> R.string.title_likes_me
                                }
                            )
                        )
                    },
                    navigationIcon = { BackNavigationIcon { navigator.navigateUp() } },
                )
            },
            modifier = Modifier.fillMaxSize(),
        ) { paddingValues ->
            when (list) {
                NotificationList.Replies -> NotificationsListPage(type = NotificationType.ReplyMe, contentPadding = paddingValues)
                NotificationList.Mentions -> NotificationsListPage(type = NotificationType.AtMe, contentPadding = paddingValues)
                NotificationList.Likes -> ReceivedLikesListPage(contentPadding = paddingValues)
            }
        }
    }
}

/**
 * The messages tab of the main page: an entry for each kind of notification, with how many are
 * new in it, over the private conversations.
 */
@Composable
fun NotificationsTab(
    viewModel: InboxViewModel = hiltViewModel(),
    chatsViewModel: PrivateChatsViewModel = hiltViewModel(),
) {
    val navigator = LocalNavigator.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val chats by chatsViewModel.chats.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Keeps the conversations coming in while the tab shows; the connection retries by itself
    FollowPrivateMessages(active = true, sync = chatsViewModel.sync) {}
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    OnTabReselected(MainTabs.NOTIFICATIONS) {
        scope.launch { listState.animateScrollToItem(0) }
        viewModel.refresh()
    }
    val deleteChat = rememberDeleteChat(onDelete = chatsViewModel::delete)
    val deleteLabel = stringResource(R.string.private_chat_delete)
    val open: (InboxEntry) -> Unit = { entry ->
        viewModel.open(entry)
        when (entry) {
            InboxEntry.Replies -> navigator.navigate(NotificationsKey(NotificationList.Replies.ordinal))
            InboxEntry.Mentions -> navigator.navigate(NotificationsKey(NotificationList.Mentions.ordinal))
            InboxEntry.Likes -> navigator.navigate(NotificationsKey(NotificationList.Likes.ordinal))
            InboxEntry.Fans -> viewModel.account?.let { account ->
                navigator.navigate(UserFollowsKey(account.uid.toLongOrNull() ?: 0, fans = true, name = account.nameShow ?: account.name))
            }
        }
    }
    GlassScaffold(
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(title = { GlassTopBarTitle(text = stringResource(id = R.string.title_notifications)) })
        },
        modifier = Modifier.fillMaxSize(),
    ) { paddingValues ->
        PullRefresh(
            refreshing = state.refreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier.fillMaxSize(),
            indicatorTop = paddingValues.calculateTopPadding(),
        ) {
            MyLazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = paddingValues.plus(PaddingValues(bottom = 8.dp)),
            ) {
                item(key = "entries") {
                    InboxEntries(state, onOpen = open)
                }
                item(key = "chats_header") {
                    Text(
                        text = stringResource(R.string.title_private_chats),
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = ExtendedTheme.colors.textSecondary,
                    )
                }
                val list = chats
                if (list != null && list.isEmpty()) {
                    item(key = "chats_empty") {
                        Text(
                            text = stringResource(R.string.private_chats_empty),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp),
                            fontSize = 14.sp,
                            color = ExtendedTheme.colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else if (list != null) {
                    privateChats(list, deleteLabel, onOpen = { navigator.openChat(it) }, onDelete = deleteChat)
                }
            }
        }
    }
}

/** The four entries in a row, each an icon on an inset square with its count, its name under it. */
@Composable
private fun InboxEntries(state: InboxState, onOpen: (InboxEntry) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        InboxEntry.entries.forEach { entry ->
            val (icon, label) = when (entry) {
                InboxEntry.Replies -> R.drawable.ic_inbox_reply to R.string.title_reply_me
                InboxEntry.Mentions -> R.drawable.ic_inbox_mention to R.string.title_at_me
                InboxEntry.Likes -> R.drawable.ic_me_like to R.string.title_likes_me
                InboxEntry.Fans -> R.drawable.ic_inbox_fans to R.string.title_new_fans
            }
            EntryButton(
                icon = ImageVector.vectorResource(id = icon),
                label = stringResource(id = label),
                count = state.count(entry),
                onClick = { onOpen(entry) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun EntryButton(
    icon: ImageVector,
    label: String,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = modifier
            .clickable(interactionSource = null, indication = PressFeedback.overlay(Corners.lg), role = Role.Button, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(52.dp)
                    .background(colors.inset, Corners.lg),
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = colors.text, modifier = Modifier.size(26.dp))
            }
            if (count > 0) {
                Text(
                    text = if (count > 99) "99+" else count.toString(),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 6.dp, y = (-4).dp)
                        .heightIn(min = 18.dp)
                        .widthIn(min = 18.dp)
                        .background(colors.emphasis, CircleShape)
                        .padding(horizontal = 5.dp),
                    color = Color.White,
                    fontSize = 11.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
        Text(text = label, fontSize = 12.5.sp, color = colors.text, maxLines = 1)
    }
}
