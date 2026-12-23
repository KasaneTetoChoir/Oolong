package oolong.client.ui.main.notifications.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import oolong.client.R
import oolong.client.data.privatemessage.PrivateMessageRepository
import oolong.client.data.privatemessage.PrivateMessageSync
import oolong.client.model.PrivateChat
import oolong.client.model.PrivateMessage
import oolong.client.navigation.Navigator
import oolong.client.navigation.PrivateChatKey
import oolong.client.ui.components.EmoticonText
import oolong.client.ui.components.relativeTime
import oolong.client.ui.designsystem.Avatar
import oolong.client.ui.designsystem.ConfirmDialog
import oolong.client.ui.designsystem.ContextMenuItem
import oolong.client.ui.designsystem.longPressMenu
import oolong.client.ui.designsystem.plus
import oolong.client.ui.designsystem.rememberDialogState
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.designsystem.theme.Symbols
import oolong.client.util.StringUtil
import javax.inject.Inject

@HiltViewModel
class PrivateChatsViewModel @Inject constructor(
    private val repository: PrivateMessageRepository,
) : ViewModel() {
    /** The conversations, null until the first read of them. */
    val chats: StateFlow<List<PrivateChat>?> = repository.chats.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val sync: StateFlow<PrivateMessageSync> get() = repository.sync

    val hasUnread = repository.hasUnread

    fun delete(chat: PrivateChat) = delete(chat.peer.id)

    fun delete(peerId: Long) {
        viewModelScope.launch { repository.deleteChat(peerId) }
    }
}

/** The conversation rows, newest first, for a list that holds them among other things. */
fun LazyListScope.privateChats(
    chats: List<PrivateChat>,
    deleteLabel: String,
    onOpen: (PrivateChat) -> Unit,
    onDelete: (PrivateChat) -> Unit,
) {
    items(chats, key = { "chat_${it.peer.id}" }) { chat ->
        PrivateChatRow(
            chat = chat,
            menu = { listOf(ContextMenuItem(Symbols.Delete, deleteLabel, onClick = { onDelete(chat) })) },
        ) {
            onOpen(chat)
        }
    }
}

/** Asks before deleting a conversation, which cannot be undone; returns what starts asking. */
@Composable
fun rememberDeleteChat(onDelete: (PrivateChat) -> Unit): (PrivateChat) -> Unit {
    var deleting by remember { mutableStateOf<PrivateChat?>(null) }
    val dialog = rememberDialogState()
    ConfirmDialog(
        dialogState = dialog,
        onConfirm = { deleting?.let(onDelete) },
        confirmText = stringResource(R.string.title_delete),
        title = { Text(stringResource(R.string.private_chat_delete_confirm, deleting?.peer?.displayName.orEmpty())) },
    ) {
        Text(stringResource(R.string.private_chat_delete_note))
    }
    return { chat ->
        deleting = chat
        dialog.show()
    }
}

/** Opens the conversation with [chat]'s peer. */
fun Navigator.openChat(chat: PrivateChat) =
    navigate(PrivateChatKey(peerId = chat.peer.id, name = chat.peer.displayName, portrait = chat.peer.portrait))

/** Collects [sync] while [active] and the window is started, which keeps the connection open. */
@Composable
fun FollowPrivateMessages(active: Boolean, sync: StateFlow<PrivateMessageSync>, onChange: (PrivateMessageSync) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(active, lifecycle) {
        if (!active) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { sync.collect(onChange) }
    }
}

@Composable
private fun PrivateChatRow(chat: PrivateChat, menu: () -> List<ContextMenuItem>, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .longPressMenu(items = menu, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Avatar(data = StringUtil.getAvatarUrl(chat.peer.portrait), size = 44.dp, contentDescription = null)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = chat.peer.displayName,
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(text = relativeTime(chat.last.time), fontSize = 12.sp, color = colors.textSecondary, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // An unsent text shows in place of the last message, as the reply capsule shows one
                if (chat.draft.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.reply_draft),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.text,
                        maxLines = 1,
                    )
                }
                EmoticonText(
                    text = if (chat.draft.isNotBlank()) chat.draft.replace('\n', ' ') else preview(chat.last),
                    modifier = Modifier.weight(1f),
                    fontSize = 13.5.sp,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (chat.unread > 0) UnreadCount(chat.unread)
            }
        }
    }
}

@Composable
private fun UnreadCount(count: Int) {
    Text(
        text = if (count > 99) "99+" else count.toString(),
        modifier = Modifier
            .heightIn(min = 18.dp)
            .widthIn(min = 18.dp)
            .background(ExtendedTheme.colors.emphasis, CircleShape)
            .padding(horizontal = 5.dp),
        color = androidx.compose.ui.graphics.Color.White,
        fontSize = 11.sp,
        lineHeight = 18.sp,
        textAlign = TextAlign.Center,
        fontWeight = FontWeight.Bold,
    )
}

/** One line for the list: the text, or what kind of message it is. */
@Composable
internal fun preview(message: PrivateMessage): String = when (val content = message.content) {
    is PrivateMessage.Content.Text -> content.text.replace('\n', ' ')
    is PrivateMessage.Content.Picture -> stringResource(R.string.private_message_picture)
    is PrivateMessage.Content.Voice -> stringResource(R.string.private_message_voice)
    PrivateMessage.Content.Unsupported -> stringResource(R.string.private_message_unsupported)
    is PrivateMessage.Content.Tip -> content.text
}
