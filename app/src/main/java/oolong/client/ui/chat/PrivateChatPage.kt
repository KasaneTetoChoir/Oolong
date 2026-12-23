package oolong.client.ui.chat

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import oolong.client.R
import oolong.client.arch.ApplicationScope
import oolong.client.background.notify.PrivateMessageNotifier
import oolong.client.data.privatemessage.PrivateMessageRepository
import oolong.client.data.privatemessage.PrivateMessageSync
import oolong.client.data.settings.SettingKeys
import oolong.client.data.settings.rememberSettings
import oolong.client.media.PickMediasContract
import oolong.client.media.upload.UploadPicture
import oolong.client.model.PhotoViewData
import oolong.client.model.PicItem
import oolong.client.model.PrivateMessage
import oolong.client.model.User
import oolong.client.navigation.LocalNavigator
import oolong.client.navigation.PrivateChatKey
import oolong.client.navigation.UserProfileKey
import oolong.client.ui.components.EmoticonText
import oolong.client.ui.components.ErrorScreen
import oolong.client.ui.components.NetworkImage
import oolong.client.ui.components.relativeTime
import oolong.client.ui.designsystem.BackNavigationIcon
import oolong.client.ui.designsystem.ContextMenuItem
import oolong.client.ui.designsystem.GlassScaffold
import oolong.client.ui.designsystem.GlassTopBar
import oolong.client.ui.designsystem.GlassTopBarTitle
import oolong.client.ui.designsystem.MyLazyColumn
import oolong.client.ui.designsystem.Reveal
import oolong.client.ui.designsystem.VoicePlayer
import oolong.client.ui.designsystem.floatingGlass
import oolong.client.ui.designsystem.longPressMenu
import oolong.client.ui.designsystem.plus
import oolong.client.ui.designsystem.states.DefaultEmptyScreen
import oolong.client.ui.designsystem.states.DefaultLoadingScreen
import oolong.client.ui.designsystem.states.StateScreen
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.designsystem.theme.Symbols
import oolong.client.ui.editor.EditRequest
import oolong.client.ui.editor.EditorPlace
import oolong.client.ui.editor.LocalImageEditor
import oolong.client.ui.main.notifications.chats.FollowPrivateMessages
import oolong.client.ui.reply.ComposerIconButton
import oolong.client.ui.reply.EmoticonPanel
import oolong.client.ui.reply.PanelButton
import oolong.client.ui.reply.PictureThumbnail
import oolong.client.ui.reply.ReplyEditor
import oolong.client.ui.reply.ReplyEditorState
import oolong.client.ui.reply.rememberPanelDock
import oolong.client.ui.reply.rememberReplyEditorState
import oolong.client.ui.reply.springHeight
import oolong.client.util.TiebaUtil
import oolong.client.util.toastShort
import oolong.core.designsystem.theme.Corners
import oolong.core.designsystem.theme.Motion
import oolong.core.designsystem.theme.PressFeedback
import oolong.core.designsystem.theme.Radius
import oolong.core.designsystem.theme.pressScale
import java.io.File
import java.util.UUID

private const val PageSize = 60

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel(assistedFactory = PrivateChatViewModel.Factory::class)
class PrivateChatViewModel @dagger.assisted.AssistedInject constructor(
    @dagger.assisted.Assisted val peerId: Long,
    private val repository: PrivateMessageRepository,
    @ApplicationScope private val applicationScope: CoroutineScope,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    @dagger.assisted.AssistedFactory
    interface Factory {
        fun create(peerId: Long): PrivateChatViewModel
    }

    private val limit = MutableStateFlow(PageSize)

    /** The newest messages, as many as scrolled back to, oldest first; null until the first read of them. */
    val messages: StateFlow<List<PrivateMessage>?> = limit
        .flatMapLatest { repository.messages(peerId, it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Shows older messages too, when all those asked for so far are shown. */
    fun loadOlder() {
        val shown = messages.value?.size ?: return
        if (shown >= limit.value) limit.value += PageSize
    }

    /** How far the other side read the user's messages. */
    val peerReadUpTo: StateFlow<Long> = repository.peerReadUpTo(peerId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val peer: StateFlow<User?> = repository.peer(peerId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val sync: StateFlow<PrivateMessageSync> get() = repository.sync

    /** The saved file of the picture at [url], saving it first; null when it can't be had. */
    suspend fun picture(url: String): File? = repository.picture(url)

    /** Marks everything shown as seen. */
    fun markRead() {
        repository.accountUid?.let { PrivateMessageNotifier.cancel(context, it, peerId) }
        viewModelScope.launch { repository.markRead(peerId) }
    }

    private val _picked = MutableStateFlow<UploadPicture?>(null)

    /** The picture to be sent with the next message, ready to go; null for none. */
    val picked: StateFlow<UploadPicture?> = _picked.asStateFlow()

    /** Takes the picture at [uri] to be sent next, in place of the one taken before. */
    fun pick(uri: Uri) {
        viewModelScope.launch {
            try {
                val picture = repository.preparePicture(uri)
                _picked.getAndUpdate { picture }?.file?.delete()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                context.toastShort(R.string.private_message_picture_unreadable)
            }
        }
    }

    fun removePicture() {
        _picked.getAndUpdate { null }?.file?.delete()
    }

    override fun onCleared() = removePicture()

    /** Sends the picture picked and [text], whichever there is; they show at once, and as failed if the server doesn't take them. */
    fun send(text: String) {
        val picture = _picked.getAndUpdate { null }
        // Not tied to the page: a message on its way finishes even if the page is left
        applicationScope.launch {
            repository.saveDraft(peerId, "")
            repository.send(peerId, text, picture)
        }
    }

    /** What was written to them and not sent, last time. */
    suspend fun draft(): String = repository.draft(peerId)

    /** Keeps what is written as the conversation's draft; nothing in it drops the draft. */
    fun saveDraft(text: String) {
        applicationScope.launch { repository.saveDraft(peerId, text) }
    }

    fun resend(message: PrivateMessage) {
        applicationScope.launch { repository.resend(message) }
    }
}

/** What the conversation's list shows: messages, and the time over a message after a gap. */
private sealed interface ChatItem {
    val key: Any

    data class Message(val message: PrivateMessage) : ChatItem {
        override val key: Any get() = message.key
    }

    data class Time(val time: Long) : ChatItem {
        override val key: Any get() = "time_$time"
    }
}

/** [messages] (oldest first) with the time over the first one and each after a gap. */
private fun chatItems(messages: List<PrivateMessage>): List<ChatItem> = buildList {
    var previous: PrivateMessage? = null
    for (message in messages) {
        if (previous == null || message.time - previous.time > TimeGapSeconds) add(ChatItem.Time(message.time))
        add(ChatItem.Message(message))
        previous = message
    }
}

private const val TimeGapSeconds = 5 * 60L

@OptIn(FlowPreview::class)
@Composable
fun PrivateChatPage(
    key: PrivateChatKey,
    viewModel: PrivateChatViewModel = hiltViewModel<PrivateChatViewModel, PrivateChatViewModel.Factory> { it.create(key.peerId) },
) {
    val navigator = LocalNavigator.current
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val peer by viewModel.peer.collectAsStateWithLifecycle()
    val peerRead by viewModel.peerReadUpTo.collectAsStateWithLifecycle()
    var sync by remember { mutableStateOf<PrivateMessageSync>(PrivateMessageSync.Idle) }
    FollowPrivateMessages(active = true, viewModel.sync) { sync = it }
    // Whatever is on screen counts as seen, also what comes in while it is open
    LaunchedEffect(messages?.lastOrNull()?.id) { if (messages != null) viewModel.markRead() }
    val name = peer?.displayName ?: key.name
    val editor = rememberReplyEditorState()
    // The draft fills the field once read, and what is written is kept as it is written
    var draftRead by remember { mutableStateOf(false) }
    LaunchedEffect(viewModel) {
        val draft = viewModel.draft()
        if (editor.text.isEmpty()) editor.setText(draft)
        draftRead = true
    }
    LaunchedEffect(viewModel) {
        snapshotFlow { editor.text }.drop(1).debounce(500).collect { if (draftRead) viewModel.saveDraft(it) }
    }
    DisposableEffect(viewModel) {
        onDispose { if (draftRead) viewModel.saveDraft(editor.text) }
    }
    val picked by viewModel.picked.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(PickMediasContract) { uris -> uris.firstOrNull()?.let(viewModel::pick) }
    var panel by rememberSaveable { mutableStateOf(false) }
    // Each message sent brings the list back to the newest message
    var sent by remember { mutableIntStateOf(0) }
    val openProfile = { navigator.navigate(UserProfileKey(key.peerId)) }
    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = { Box(modifier = Modifier.clickable(onClick = openProfile)) { GlassTopBarTitle(name) } },
                navigationIcon = { BackNavigationIcon { navigator.navigateUp() } },
            )
        },
        bottomBar = {
            ChatComposer(
                editor = editor,
                picture = picked,
                onPickPicture = { picker.launch(1) },
                onPictureEdited = viewModel::pick,
                onRemovePicture = viewModel::removePicture,
                panel = panel,
                onPanel = { show, _ -> panel = show },
                onSend = { text ->
                    viewModel.send(text)
                    sent++
                },
            )
        },
        modifier = Modifier.fillMaxSize(),
    ) { padding ->
        val list = messages.orEmpty()
        val failure = (sync as? PrivateMessageSync.Failed)?.error
        StateScreen(
            isEmpty = list.isEmpty(),
            isError = failure != null,
            isLoading = messages == null || sync == PrivateMessageSync.Connecting || sync == PrivateMessageSync.Idle,
            modifier = Modifier.fillMaxSize(),
            errorScreen = { ErrorScreen(error = failure, modifier = Modifier.padding(padding), showReload = false) },
            loadingScreen = { Box(modifier = Modifier.padding(padding)) { DefaultLoadingScreen() } },
            emptyScreen = { Box(modifier = Modifier.padding(padding)) { DefaultEmptyScreen() } },
        ) {
            ChatList(
                list = list,
                peerRead = peerRead,
                padding = padding,
                sent = sent,
                onTapAway = {
                    // A tap on the conversation puts the keyboard or the emoticons away, as in other chats
                    editor.hideKeyboard()
                    panel = false
                },
                onLoadOlder = viewModel::loadOlder,
                picture = viewModel::picture,
                onResend = viewModel::resend,
            )
        }
    }
}

@Composable
private fun ChatList(
    list: List<PrivateMessage>,
    peerRead: Long,
    padding: PaddingValues,
    sent: Int,
    onTapAway: () -> Unit,
    onLoadOlder: () -> Unit,
    picture: suspend (String) -> File?,
    onResend: (PrivateMessage) -> Unit,
) {
    val items = remember(list) { chatItems(list).asReversed() }
    // Under the user's newest message, once the other side has read it
    val read = remember(list, peerRead) {
        list.lastOrNull { it.fromMe && it.content !is PrivateMessage.Content.Tip }
            ?.takeIf { it.delivery == PrivateMessage.Delivery.Sent && it.id <= peerRead }?.id
    }
    val pictures = remember(list) {
        list.mapNotNull { (it.content as? PrivateMessage.Content.Picture)?.let { picture -> it.id to picture } }
    }
    // Pictures shown so far, by address: the viewer opens the saved files of these
    val saved = remember { mutableStateMapOf<String, String>() }
    val pictureView = PictureView(pictures, saved, picture)
    val state = rememberLazyListState()
    // Near the top, which is the list's end, older messages come in
    val nearTop by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= state.layoutInfo.totalItemsCount - 10 } == true } }
    LaunchedEffect(nearTop, list.size) { if (nearTop) onLoadOlder() }
    // Each message sent, once it is in the list, from wherever the list was scrolled to
    val newest = list.lastOrNull()?.takeIf { it.fromMe }?.key
    LaunchedEffect(newest) { if (sent > 0 && newest != null) state.animateScrollToItem(0) }
    // Newest at the bottom, where the list starts
    MyLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .onTap(onTapAway),
        state = state,
        reverseLayout = true,
        contentPadding = padding.plus(PaddingValues(horizontal = 12.dp, vertical = 8.dp)),
        // Kept to the bottom while they don't fill the page
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom),
    ) {
        items(items, key = { it.key }) { item ->
            // New messages fade in as the others make room
            val motion = Modifier.animateItem(fadeInSpec = Motion.fadeIn(), placementSpec = Motion.settle(IntOffset.VisibilityThreshold), fadeOutSpec = null)
            when (item) {
                is ChatItem.Time -> Box(modifier = motion) { TimeLabel(item.time) }
                is ChatItem.Message -> Column(modifier = motion, horizontalAlignment = Alignment.End) {
                    MessageRow(item.message, pictureView, onResend)
                    if (item.message.id == read) {
                        Text(
                            text = stringResource(R.string.private_message_read),
                            modifier = Modifier.padding(top = 2.dp, end = 4.dp),
                            fontSize = 12.sp,
                            color = ExtendedTheme.colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TimeLabel(time: Long) {
    Text(
        text = relativeTime(time),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 2.dp),
        textAlign = TextAlign.Center,
        fontSize = 12.sp,
        color = ExtendedTheme.colors.textSecondary,
    )
}

@Composable
private fun MessageRow(message: PrivateMessage, pictures: PictureView, onResend: (PrivateMessage) -> Unit) {
    when (val content = message.content) {
        is PrivateMessage.Content.Tip -> Text(
            text = content.text,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp, horizontal = 24.dp),
            textAlign = TextAlign.Center,
            fontSize = 12.sp,
            color = ExtendedTheme.colors.textSecondary,
        )

        is PrivateMessage.Content.Text -> Written(message, onResend) { TextBubble(content.text, message.fromMe) }
        is PrivateMessage.Content.Picture -> Written(message, onResend) { PictureBubble(message.id, content, pictures) }
        is PrivateMessage.Content.Voice -> Written(message, onResend) { VoicePlayer(url = content.url, duration = content.duration) }
        PrivateMessage.Content.Unsupported -> Written(message, onResend) {
            Text(
                text = stringResource(R.string.private_message_unsupported),
                modifier = Modifier
                    .background(ExtendedTheme.colors.chip, Corners.lg)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                color = ExtendedTheme.colors.textSecondary,
                fontSize = 15.sp,
                lineHeight = 22.sp,
            )
        }
    }
}

/** What either side wrote, [bubble], with how far sending it got when it is the user's. */
@Composable
private fun Written(message: PrivateMessage, onResend: (PrivateMessage) -> Unit, bubble: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = if (message.fromMe) Alignment.End else Alignment.Start) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DeliveryMark(message, onResend)
            Bubble(message.fromMe, bubble)
        }
        if (message.delivery == PrivateMessage.Delivery.Failed) {
            Text(
                text = message.failure ?: stringResource(R.string.private_message_send_failed),
                modifier = Modifier.padding(top = 2.dp, end = 4.dp),
                fontSize = 12.sp,
                color = MaterialTheme.colors.error,
            )
        }
    }
}

/** A message's place in the row: the other side's on the left, the user's own on the right. */
@Composable
private fun Bubble(fromMe: Boolean, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val most = this.maxWidth * 0.78f
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (fromMe) Arrangement.End else Arrangement.Start,
        ) {
            Box(modifier = Modifier.widthIn(max = most)) { content() }
        }
    }
}

/** Beside a text of the user's the server hasn't taken: a clock while sending, a mark to send it again once failed. */
@Composable
private fun RowScope.DeliveryMark(message: PrivateMessage, onResend: (PrivateMessage) -> Unit) {
    val colors = ExtendedTheme.colors
    when (message.delivery) {
        PrivateMessage.Delivery.Sent -> Unit
        PrivateMessage.Delivery.Sending -> Icon(
            imageVector = Symbols.Schedule,
            contentDescription = stringResource(R.string.private_message_sending),
            tint = colors.textSecondary,
            modifier = Modifier
                .padding(end = 6.dp)
                .size(16.dp),
        )

        PrivateMessage.Delivery.Failed -> Box(
            modifier = Modifier
                .padding(end = 6.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colors.error)
                .clickable(
                    onClickLabel = stringResource(R.string.private_message_resend),
                    role = Role.Button,
                ) { onResend(message) },
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "!", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * A text field with the picture and emoticons buttons and a send button, floating over the bottom of the page,
 * the picture picked over the text, the first-time notice over them, and the emoticons in place of the keyboard while they show.
 * The field rides the keyboard frame by frame, or the emoticons in its place, without a jump
 * between them; see [rememberPanelDock].
 */
@Composable
private fun ChatComposer(
    editor: ReplyEditorState,
    picture: UploadPicture?,
    onPickPicture: () -> Unit,
    onPictureEdited: (Uri) -> Unit,
    onRemovePicture: () -> Unit,
    panel: Boolean,
    onPanel: (show: Boolean, keyboard: Boolean) -> Unit,
    onSend: (String) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val density = LocalDensity.current
    val settings = rememberSettings()
    var showNotice by remember { mutableStateOf(settings[SettingKeys.PrivateMessageWarning]) }
    var keyboardAsked by remember { mutableStateOf(false) }
    val imeBottom = WindowInsets.ime.getBottom(density)
    // The keyboard coming up, as when the field is tapped, takes the panel's place
    LaunchedEffect(imeBottom > 0) {
        if (imeBottom > 0 && panel) {
            keyboardAsked = true
            onPanel(false, true)
        }
    }
    val dock = rememberPanelDock(panelShown = panel, keyboardAsked = keyboardAsked)
    fun showPanel(show: Boolean, keyboard: Boolean) {
        keyboardAsked = keyboard
        onPanel(show, keyboard)
    }
    BackHandler(enabled = panel) { showPanel(false, keyboard = false) }
    val blank = editor.text.isBlank()
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(modifier = Modifier.padding(horizontal = 12.dp)) {
            Reveal(Unit.takeIf { showNotice }) {
                Row(
                    modifier = Modifier
                        .padding(bottom = 8.dp)
                        .fillMaxWidth()
                        .floatingGlass(Corners.lg, barButton = false)
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(imageVector = Symbols.Warning, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                    Text(
                        text = stringResource(R.string.private_message_notice_risk),
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = colors.text,
                        modifier = Modifier.weight(1f),
                    )
                    ComposerIconButton(
                        icon = Symbols.Close,
                        contentDescription = stringResource(R.string.reply_notice_dismiss),
                        onClick = {
                            showNotice = false
                            settings[SettingKeys.PrivateMessageWarning] = false
                        },
                        size = 32.dp,
                        iconSize = 16.dp,
                    )
                }
            }
            Row(
                modifier = Modifier.padding(bottom = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = FieldHeight)
                        // A capsule on one line; taller, a rounded box with the same ends, as a
                        // capsule's ends would grow with it and cut into the text
                        .floatingGlass(RoundedCornerShape(FieldHeight / 2), barButton = false),
                ) {
                    Reveal(picture) { PickedPicture(it, onPictureEdited, onRemovePicture) }
                    Row(modifier = Modifier.padding(start = 16.dp, end = 3.dp), verticalAlignment = Alignment.Bottom) {
                        ReplyEditor(
                            state = editor,
                            hint = stringResource(R.string.private_message_hint),
                            enabled = true,
                            onFocus = { if (panel) showPanel(false, keyboard = true) },
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 10.dp)
                                // A new line opens on a spring, which the glass follows
                                .springHeight()
                                .heightIn(max = 132.dp),
                        )
                        Box(modifier = Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                            ComposerIconButton(icon = Symbols.Image, contentDescription = stringResource(R.string.insert_photo), onClick = onPickPicture)
                        }
                        Box(modifier = Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                            PanelButton(shown = panel) {
                                if (panel) {
                                    showPanel(false, keyboard = true)
                                    editor.showKeyboard()
                                } else {
                                    editor.hideKeyboard()
                                    showPanel(true, keyboard = false)
                                }
                            }
                        }
                    }
                }
                SendButton(enabled = !blank || picture != null) {
                    onSend(editor.text.trim())
                    editor.setText("")
                }
            }
        }
        // The keyboard's place, or the emoticons' in it
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(with(density) { dock.top.toDp() })
                .clipToBounds(),
        ) {
            if (dock.panelUp) {
                EmoticonPanel(
                    onEmoticonClick = { editor.insert("#(${it.name})") },
                    modifier = Modifier
                        .fillMaxWidth()
                        // Laid at its whole height from the top, so going down it slides rather than shrinks
                        .wrapContentHeight(align = Alignment.Top, unbounded = true)
                        .height(with(density) { dock.panelHeight.toDp() })
                        .graphicsLayer { alpha = dock.panelAlpha }
                        .background(colors.background)
                        .navigationBarsPadding(),
                )
            }
        }
    }
}

/** The picture to be sent, over the text; tapping it opens the editor, which shows it whole. */
@Composable
private fun PickedPicture(picture: UploadPicture, onEdited: (Uri) -> Unit, onRemove: () -> Unit) {
    val context = LocalContext.current
    val imageEditor = LocalImageEditor.current
    var bounds by remember { mutableStateOf<Rect?>(null) }
    PictureThumbnail(
        uri = picture.file.toUri().toString(),
        onEdit = {
            val output = File(context.cacheDir, "edited/${UUID.randomUUID()}.jpg")
            // Out of its thumbnail and back into the same place, edited or not
            val place = { bounds?.let { EditorPlace(it, Radius.sm) } }
            imageEditor?.open(EditRequest(picture.file.toUri(), output), from = place, back = { place() }) { written ->
                if (written) onEdited(Uri.fromFile(output))
            }
        },
        onRemove = onRemove,
        onPlaced = { bounds = it },
        modifier = Modifier.padding(start = 12.dp, top = 12.dp),
    )
}

/** The send button: grey and still while there is nothing to send, the accent's once there is. */
@Composable
private fun SendButton(enabled: Boolean, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    val press = remember { MutableInteractionSource() }
    val tint by animateColorAsState(if (enabled) colors.accent else colors.textDisabled, Motion.fadeIn(), label = "sendTint")
    Box(
        modifier = Modifier
            .pressScale(press)
            .size(44.dp)
            .floatingGlass(CircleShape, barButton = false)
            .clickable(
                interactionSource = press,
                indication = PressFeedback.overlay(CircleShape),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Symbols.Send,
            contentDescription = stringResource(R.string.private_message_send),
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun TextBubble(text: String, fromMe: Boolean) {
    val context = LocalContext.current
    val colors = ExtendedTheme.colors
    val copy = stringResource(R.string.menu_copy)
    EmoticonText(
        text = text,
        modifier = Modifier
            .background(if (fromMe) colors.accent else colors.chip, Corners.lg)
            .longPressMenu(items = { listOf(ContextMenuItem(Symbols.ContentCopy, copy, onClick = { TiebaUtil.copyText(context, text) })) })
            .padding(horizontal = 14.dp, vertical = 9.dp),
        color = if (fromMe) colors.onAccent else colors.text,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    )
}

/** The conversation's pictures as the viewer pages through them, and where each is saved once shown. */
private class PictureView(
    val pictures: List<Pair<Long, PrivateMessage.Content.Picture>>,
    val saved: MutableMap<String, String>,
    val load: suspend (String) -> File?,
)

@Composable
private fun PictureBubble(
    id: Long,
    picture: PrivateMessage.Content.Picture,
    view: PictureView,
) {
    val ratio = if (picture.width > 0 && picture.height > 0) picture.width.toFloat() / picture.height else 1f
    // Shown from its saved file, saved the first time; from its address only when that fails
    // Once sent, its address changes: what shows stays until the new one is ready
    val shown by produceState(view.saved[picture.url], picture.url) {
        value = view.saved[picture.url]
            ?: (view.load(picture.url)?.toUri()?.toString() ?: picture.url).also { view.saved[picture.url] = it }
    }
    val modifier = Modifier
        .widthIn(max = 220.dp)
        .aspectRatio(ratio.coerceIn(0.5f, 2f))
    val uri = shown
    if (uri == null) {
        Box(modifier = modifier.background(ExtendedTheme.colors.chip, Corners.lg))
        return
    }
    NetworkImage(
        imageUri = uri,
        contentDescription = stringResource(R.string.private_message_picture),
        modifier = modifier,
        photoViewData = PhotoViewData(
            picItems = view.pictures.mapIndexed { index, (messageId, it) ->
                val at = view.saved[it.url] ?: it.url
                PicItem(
                    picId = "pm_$messageId",
                    picIndex = index + 1,
                    url = at,
                    originUrl = at,
                    showOriginBtn = false,
                    originSize = 0,
                )
            }.toImmutableList(),
            index = view.pictures.indexOfFirst { it.first == id }.coerceAtLeast(0),
        ),
        contentScale = ContentScale.Crop,
        skipNetworkCheck = true,
        shape = Corners.lg,
    )
}

/**
 * Calls [onTap] for any tap inside, on a message or a picture as well, which still get theirs;
 * a drag, as when scrolling, is no tap.
 */
private fun Modifier.onTap(onTap: () -> Unit): Modifier = pointerInput(onTap) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
            if (!change.pressed) {
                onTap()
                break
            }
        }
    }
}

/** The field's height on one line, which the send button's matches. */
private val FieldHeight = 44.dp
