package oolong.client.ui.newthread

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import oolong.client.R
import oolong.client.data.draft.DraftContent
import oolong.client.data.draft.DraftTab
import oolong.client.data.post.NewThread
import oolong.client.data.post.ThreadStatement
import oolong.client.data.settings.SettingKeys
import oolong.client.data.settings.rememberSettings
import oolong.client.media.PickMediasContract
import oolong.client.model.ForumTab
import oolong.client.navigation.LocalNavigator
import oolong.client.navigation.Navigator
import oolong.client.navigation.NewThreadKey
import oolong.client.navigation.ThreadKey
import oolong.client.ui.designsystem.Button
import oolong.client.ui.designsystem.ConfirmDialog
import oolong.client.ui.designsystem.ContentSwap
import oolong.client.ui.designsystem.ContextMenuItem
import oolong.client.ui.designsystem.GlassScaffold
import oolong.client.ui.designsystem.GlassTopBar
import oolong.client.ui.designsystem.Reveal
import oolong.client.ui.designsystem.VerticalDivider
import oolong.client.ui.designsystem.WavyLoader
import oolong.client.ui.designsystem.choiceMenuItems
import oolong.client.ui.designsystem.clickMenu
import oolong.client.ui.designsystem.floatingGlass
import oolong.client.ui.designsystem.rememberDialogState
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.designsystem.theme.Symbols
import oolong.client.ui.designsystem.verticalScrollUnderBar
import oolong.client.ui.editor.EditRequest
import oolong.client.ui.editor.EditorPlace
import oolong.client.ui.editor.LocalImageEditor
import oolong.client.ui.reply.ComposerIconButton
import oolong.client.ui.reply.EmoticonPanel
import oolong.client.ui.reply.MentionList
import oolong.client.ui.reply.NoticeRow
import oolong.client.ui.reply.PanelButton
import oolong.client.ui.reply.RowButton
import oolong.client.ui.reply.ToggleChip
import oolong.client.ui.reply.rememberPanelDock
import oolong.client.util.toastShort
import oolong.core.designsystem.theme.Corners
import oolong.core.designsystem.theme.LocalReduceMotion
import oolong.core.designsystem.theme.Motion
import oolong.core.designsystem.theme.PressFeedback
import oolong.core.designsystem.theme.Radius
import java.io.File
import java.util.UUID

/** The most a title takes, in characters. */
private const val MaxTitleLength = 31

/** The title's length shows once this few characters are left. */
private const val TitleCountFrom = 10

/** The most pictures a thread carries. */
private const val MaxImages = 10

/**
 * Starting a thread, on paper like the thread it becomes: an optional title, the moderators' tab
 * to file it under when the forum has any, the content as a reply is written (text, emoticons,
 * pictures in a grid), and the tools on glass over the keyboard or the emoticons. Sent from the
 * bar's button; once it went through, the new thread opens in place of this page. Leaving with
 * something written asks first.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewThreadPage(
    key: NewThreadKey,
    navigator: Navigator = LocalNavigator.current,
    viewModel: NewThreadViewModel = hiltViewModel(),
) {
    val colors = ExtendedTheme.colors
    val context = LocalContext.current
    val density = LocalDensity.current
    val settings = rememberSettings()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val editors = remember { BodyEditors() }
    val drag = remember { PictureDrag() }
    val scroll = rememberScrollState()
    var origin by remember { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(Rect.Zero) }
    // The top of the tools over the keyboard, under which nothing of the page shows
    var toolsTop by remember { mutableStateOf(Float.MAX_VALUE) }
    var title by rememberSaveable { mutableStateOf("") }
    var tabId by rememberSaveable { mutableStateOf<Int?>(null) }
    var hidden by rememberSaveable { mutableStateOf(false) }
    var statement by rememberSaveable { mutableStateOf<ThreadStatement?>(null) }
    var panel by rememberSaveable { mutableStateOf(false) }
    // Whether the panel was left for the keyboard, which it then waits for, or put away
    var keyboardAsked by remember { mutableStateOf(false) }
    fun showPanel(show: Boolean, keyboard: Boolean) {
        keyboardAsked = keyboard
        panel = show
    }
    var showNotice by remember { mutableStateOf(settings[SettingKeys.PostOrReplyWarning]) }
    val saveDialog = rememberDialogState()
    val scope = rememberCoroutineScope()
    val draftKey = remember(viewModel) { viewModel.draftKey(key.draft) }
    // A draft taken up fills the page once
    var restored by rememberSaveable { mutableStateOf(key.draft == null) }
    // What the draft held when taken up: left unchanged, the page goes without asking
    var asRestored by remember { mutableStateOf<List<Any?>?>(null) }
    fun fields(): List<Any?> = listOf(title, tabId, hidden, statement, viewModel.state.value.body.copy(selected = null))
    LaunchedEffect(draftKey) {
        if (restored) return@LaunchedEffect
        viewModel.restore(draftKey)?.let { draft ->
            title = draft.title
            tabId = draft.tabId?.takeIf { id -> key.tabs.any { it.id == id } }
            hidden = draft.hidden
            statement = draft.statement?.let { name -> ThreadStatement.entries.firstOrNull { it.name == name } }
        }
        editors.follow(viewModel.state.value.body, null)
        asRestored = fields()
        restored = true
    }
    val picker = rememberLauncherForActivityResult(PickMediasContract) { uris -> viewModel.addImages(uris.map(Uri::toString)) }
    val imeBottom = WindowInsets.ime.getBottom(density)
    // The keyboard coming up, as when a field is tapped, takes the panel's place
    LaunchedEffect(imeBottom > 0) { if (imeBottom > 0 && panel) showPanel(false, keyboard = true) }
    val dock = rememberPanelDock(panelShown = panel, keyboardAsked = keyboardAsked)
    LaunchedEffect(viewModel) {
        viewModel.posted.collect { posted ->
            navigator.navigateUp()
            navigator.navigate(ThreadKey(threadId = posted.threadId, forumId = key.forumId))
        }
    }
    val body = state.body
    val written = title.isNotBlank() || body.hasContent
    val canSend = !state.busy && body.hasContent
    fun leave() {
        if (written && fields() != asRestored) saveDialog.show() else navigator.navigateUp()
    }
    fun saveAndLeave() {
        val fields = DraftContent.Thread(
            title = title, blocks = emptyList(), grid = emptyList(), nextId = 0,
            tabId = tabId, hidden = hidden, statement = statement?.name,
            tabs = key.tabs.map { DraftTab(it.id, it.name) },
        )
        scope.launch {
            viewModel.saveDraft(draftKey, key.forumId, key.forumName, fields)
            context.toastShort(R.string.toast_draft_saved)
            navigator.navigateUp()
        }
    }
    BackHandler(enabled = panel) { showPanel(false, keyboard = false) }
    BackHandler(enabled = !panel && written) { leave() }
    fun send() {
        showPanel(false, keyboard = false)
        editors.hideKeyboard()
        val tab = key.tabs.firstOrNull { it.id == tabId }?.let { ForumTab.Custom(it.id, it.name, CustomTabType) }
        // The content is the body's, which the view model builds with the pictures once uploaded
        viewModel.send(NewThread(key.forumId, key.forumName, title, content = "", tab = tab, hiddenFromProfile = hidden, statement = statement), key.tbs)
    }

    // The fields show what a change did to the text, and the cursor goes where it says, scrolled
    // into view a frame later, once the change is laid out
    fun follow(cursor: BodyCursor?) {
        editors.follow(viewModel.state.value.body, cursor)
        cursor ?: return
        scope.launch {
            // The block may be new: wait until it is laid out and placed
            var line: Float? = null
            var frames = 0
            while (line == null && frames++ < 20) {
                withFrameNanos { }
                // A frame more once placed, for the field's own layout
                if (drag.textBounds[cursor.blockId] != null) {
                    withFrameNanos { }
                    line = editors.lineTop(viewModel.state.value.body, cursor) ?: drag.textBounds[cursor.blockId]?.top
                }
            }
            val top = line ?: return@launch
            val visible = viewport.top + viewport.height * 0.15f..viewport.top + viewport.height * 0.45f
            if (top !in visible) scroll.animateScrollBy(top - (viewport.top + viewport.height * 0.3f), Motion.settle())
        }
    }

    // A lifted picture's target follows the finger, and the page scrolls when it nears an edge
    LaunchedEffect(drag.picture) {
        if (drag.picture == null) return@LaunchedEffect
        val edge = with(density) { 72.dp.toPx() }
        val speed = with(density) { 6.dp.toPx() }
        while (drag.picture != null) {
            withFrameNanos { }
            val y = drag.pointer.y
            val delta = when {
                y > minOf(viewport.bottom, toolsTop) - edge -> speed
                y < viewport.top + edge -> -speed
                else -> 0f
            }
            if (delta != 0f) scroll.scrollBy(delta)
            drag.target = drag.targetAt(drag.pointer, viewModel.state.value.body, editors)
        }
    }
    LaunchedEffect(drag.dropRequested) {
        if (!drag.dropRequested) return@LaunchedEffect
        val picture = drag.picture
        when (val target = drag.target) {
            is DropTarget.Text -> if (picture != null) {
                viewModel.placeImage(picture.id, target.blockId, target.offset)
                follow(null)
            }
            DropTarget.Grid -> if (picture != null && drag.fromText) {
                viewModel.moveImageToEnd(picture.id)
                follow(null)
            }
            null -> Unit
        }
        drag.end()
    }

    // Out of a picture's thumbnail into the editor, and back into the same place
    val thumbnails = remember { mutableStateMapOf<Long, Rect>() }
    val imageEditor = LocalImageEditor.current
    fun editImage(picture: BodyPicture) {
        imageEditor ?: return
        val output = File(context.cacheDir, "edited/${UUID.randomUUID()}.jpg")
        val place = { thumbnails[picture.id]?.let { EditorPlace(it, Radius.sm) } }
        imageEditor.open(EditRequest(picture.uri.toUri(), output), from = place, back = { place() }) { edited ->
            if (edited) viewModel.replaceImage(picture.id, Uri.fromFile(output).toString())
        }
    }
    val editLabel = stringResource(R.string.editor_edit_picture)
    val placeLabel = stringResource(R.string.new_thread_place_at_cursor)
    val endLabel = stringResource(R.string.new_thread_move_to_end)
    val removeLabel = stringResource(R.string.title_delete)

    // A picture in the grid: edited, placed where the cursor was, or removed
    fun gridMenu(picture: BodyPicture) = listOfNotNull(
        ContextMenuItem(Symbols.Edit, editLabel) { editImage(picture) },
        editors.lastFocused?.let { blockId ->
            ContextMenuItem(Symbols.MoveDown, placeLabel) {
                val offset = editors.current(viewModel.state.value.body)?.cursor ?: 0
                follow(viewModel.placeImage(picture.id, blockId, offset))
            }
        },
        ContextMenuItem(Symbols.Delete, removeLabel) { viewModel.removeImage(picture.id) },
    )

    // A picture in the text: edited, moved back after the text, or removed
    fun placedMenu(picture: BodyPicture) = listOf(
        ContextMenuItem(Symbols.Edit, editLabel) { editImage(picture) },
        ContextMenuItem(Symbols.VerticalAlignBottom, endLabel) { follow(viewModel.moveImageToEnd(picture.id)) },
        ContextMenuItem(Symbols.Delete, removeLabel) {
            viewModel.removeImage(picture.id)
            follow(null)
        },
    )

    // Left alone, the dialog goes and the page stays; a draft taken up and not saved stays as it was
    ConfirmDialog(
        dialogState = saveDialog,
        onConfirm = ::saveAndLeave,
        onCancel = { navigator.navigateUp() },
        confirmText = stringResource(R.string.button_save_draft),
        cancelText = stringResource(R.string.button_dont_save),
    ) {
        Text(text = stringResource(R.string.new_thread_save_draft_title))
    }
    Box(modifier = Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        GlassScaffold(
            backgroundColor = Color.Transparent,
            topBar = {
                GlassTopBar(
                    title = { BarTitle(forumName = key.forumName) },
                    navigationIcon = {
                        IconButton(onClick = ::leave) {
                            Icon(imageVector = Symbols.Close, contentDescription = stringResource(R.string.btn_close))
                        }
                    },
                    actionsInCapsule = false,
                    actions = { PublishButton(busy = state.busy, enabled = canSend, onClick = ::send) },
                )
            },
            bottomBar = {
                // The tools ride the keyboard frame by frame, or the panel in its place, as one piece;
                // the space under them is the keyboard's or the panel's, so the page above follows too
                Column(modifier = Modifier.fillMaxWidth().onGloballyPositioned { toolsTop = it.boundsInWindow().top }) {
                    editors.current(body)?.let { editor ->
                        MentionList(
                            editor = editor,
                            participants = { emptyList() },
                            modifier = Modifier.padding(horizontal = 10.dp),
                            listModifier = Modifier.floatingGlass(Corners.lg, barButton = false).padding(vertical = 6.dp),
                        )
                    }
                    ToolBar(
                        panel = panel,
                        enabled = !state.busy,
                        images = body.pictureCount,
                        original = state.originalImages,
                        onPanel = {
                            if (panel) {
                                showPanel(false, keyboard = true)
                                editors.current(body)?.showKeyboard()
                            } else {
                                editors.hideKeyboard()
                                showPanel(true, keyboard = false)
                            }
                        },
                        onPick = { picker.launch(MaxImages - body.pictureCount) },
                        onMention = {
                            if (panel) showPanel(false, keyboard = true)
                            editors.current(body)?.startMention()
                        },
                        onOriginal = viewModel::setOriginalImages,
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(with(density) { dock.top.toDp() })
                            .clipToBounds(),
                    ) {
                        if (dock.panelUp) {
                            EmoticonPanel(
                                onEmoticonClick = { editors.current(viewModel.state.value.body)?.insert("#(${it.name})") },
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
            },
            modifier = Modifier.fillMaxSize(),
        ) { padding ->
            // Locked and faded while it goes, so what is sent is what shows
            val faded by animateFloatAsState(if (state.busy) 0.5f else 1f, label = "newThreadBusy")
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { viewport = it.boundsInWindow() }
                    .verticalScrollUnderBar(scroll)
                    .padding(padding)
                    .padding(bottom = 16.dp),
            ) {
                // Notices open and close their space instead of shoving what follows
                Reveal(value = Unit.takeIf { showNotice }) {
                    NoticeRow(icon = Symbols.Warning, text = stringResource(R.string.new_thread_notice_risk)) {
                        RowButton(stringResource(R.string.reply_notice_dismiss)) {
                            showNotice = false
                            settings[SettingKeys.PostOrReplyWarning] = false
                        }
                    }
                }
                Reveal(value = state.error) { error ->
                    ErrorRow(error, viewModel, onVerify = { viewModel.captcha()?.let(navigator::navigate) }, onRetry = ::send)
                }
                Column(modifier = Modifier.alpha(faded)) {
                    TitleField(title = title, enabled = !state.busy, onTitle = { title = it.take(MaxTitleLength) }, onFocus = { if (panel) showPanel(false, keyboard = true) })
                    // The thread's settings, each a capsule opening its choices in place
                    Row(
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (key.tabs.isNotEmpty()) {
                            TabSelector(tabs = key.tabs, selected = tabId, enabled = !state.busy, onSelect = { tabId = it })
                        }
                        VisibilitySelector(hidden = hidden, enabled = !state.busy, onSelect = { hidden = it })
                        StatementSelector(statement = statement, enabled = !state.busy, onSelect = { statement = it })
                    }
                    VerticalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                    BodyBlocks(
                        body = body,
                        editors = editors,
                        drag = drag,
                        enabled = !state.busy,
                        hint = stringResource(R.string.new_thread_content_hint),
                        onText = viewModel::setText,
                        onFocus = { if (panel) showPanel(false, keyboard = true) },
                        onBackspaceAtStart = { blockId -> follow(viewModel.backspaceAtStart(blockId)) },
                        onPictureMenu = ::placedMenu,
                        onSelect = viewModel::selectImage,
                        onPlaced = { id, bounds -> thumbnails[id] = bounds },
                    )
                    // The pictures after the text; while one is dragged out of the text, where it can go back to
                    if (body.grid.isNotEmpty() || drag.fromText && drag.picture != null) {
                        PictureGrid(
                            images = body.grid,
                            count = body.pictureCount,
                            enabled = !state.busy,
                            drag = drag,
                            highlighted = drag.target == DropTarget.Grid && drag.fromText,
                            onAdd = { picker.launch(MaxImages - body.pictureCount) },
                            onRemove = { viewModel.removeImage(it.id) },
                            menu = ::gridMenu,
                            onPlaced = { id, bounds -> thumbnails[id] = bounds },
                        )
                    }
                }
            }
        }
        DragLayer(drag = drag, origin = origin)
    }
}

/** The type of the moderators' own tabs, as the forum page lists them. */
private const val CustomTabType = 15

/** 「发帖」, and under it the forum the thread goes to. */
@Composable
private fun BarTitle(forumName: String) {
    Column {
        Text(text = stringResource(R.string.title_new_thread), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            text = stringResource(R.string.title_forum, forumName),
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Normal,
            color = ExtendedTheme.colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The bar's primary button: muted with nothing to post, and the app's loader while it goes. */
@Composable
private fun PublishButton(busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    Button(
        onClick = onClick,
        enabled = enabled,
        minHeight = 34.dp,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        modifier = Modifier.padding(end = 4.dp),
    ) {
        // The spinner and the words swap in place, the button resizing with them rather than jumping
        ContentSwap(targetState = busy, contentAlignment = Alignment.Center) { sending ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (sending) {
                    WavyLoader(color = colors.onEmphasis, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.size(6.dp))
                }
                Text(text = stringResource(if (sending) R.string.new_thread_sending else R.string.new_thread_send))
            }
        }
    }
}

@Composable
private fun TitleField(title: String, enabled: Boolean, onTitle: (String) -> Unit, onFocus: () -> Unit) {
    val colors = ExtendedTheme.colors
    val style = TextStyle(color = colors.text, fontSize = 17.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.weight(1f)) {
            if (title.isEmpty()) {
                Text(text = stringResource(R.string.new_thread_title_hint), style = style.copy(color = colors.textDisabled))
            }
            BasicTextField(
                value = title,
                onValueChange = { onTitle(it.replace('\n', ' ')) },
                enabled = enabled,
                singleLine = true,
                textStyle = style,
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { if (it.isFocused) onFocus() },
            )
        }
        // Only near the limit, where it matters
        if (MaxTitleLength - title.length <= TitleCountFrom) {
            Text(text = "${title.length}/$MaxTitleLength", color = colors.textSecondary, fontSize = 11.sp, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** The tab chosen, or 「分区」 for none, opening the tabs as a menu in place. */
@Composable
private fun TabSelector(tabs: List<NewThreadKey.Tab>, selected: Int?, enabled: Boolean, onSelect: (Int?) -> Unit) {
    val colors = ExtendedTheme.colors
    val none = stringResource(R.string.new_thread_no_tab)
    val chosen = tabs.firstOrNull { it.id == selected }
    Row(
        modifier = Modifier
            .height(28.dp)
            // Its width follows the chosen tab's name instead of jumping to it
            .animateContentSize(animationSpec = Motion.settle())
            .clip(Corners.full)
            .background(colors.chip)
            .clickMenu(
                items = { choiceMenuItems(listOf<Pair<Int?, String>>(null to none) + tabs.map { it.id to it.name }, selected, onSelect) },
                enabled = enabled,
                indication = PressFeedback.overlay(Corners.full),
            )
            .padding(start = 10.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = "#", fontSize = 12.5.sp, color = colors.textSecondary)
        Text(
            text = chosen?.name ?: stringResource(R.string.new_thread_tab),
            fontSize = 12.5.sp,
            fontWeight = if (chosen != null) FontWeight.SemiBold else FontWeight.Normal,
            color = if (chosen != null) colors.text else colors.textSecondary,
        )
        Icon(imageVector = Symbols.UnfoldMore, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(14.dp))
    }
}

/** Who sees the thread: an eye while it shows everywhere, its name once hidden from the profile, the choices in place. */
@Composable
private fun VisibilitySelector(hidden: Boolean, enabled: Boolean, onSelect: (Boolean) -> Unit) {
    val colors = ExtendedTheme.colors
    val all = stringResource(R.string.new_thread_visibility_all)
    val allDetail = stringResource(R.string.new_thread_visibility_all_detail)
    val hiddenName = stringResource(R.string.new_thread_visibility_hidden)
    val hiddenDetail = stringResource(R.string.new_thread_visibility_hidden_detail)
    Row(
        modifier = Modifier
            .height(28.dp)
            .animateContentSize(animationSpec = Motion.settle())
            .clip(Corners.full)
            .background(colors.chip)
            .clickMenu(
                items = {
                    listOf(
                        ContextMenuItem(Symbols.Visibility, all, detail = allDetail, selected = !hidden) { onSelect(false) },
                        ContextMenuItem(Symbols.VisibilityOff, hiddenName, detail = hiddenDetail, selected = hidden) { onSelect(true) },
                    )
                },
                enabled = enabled,
                indication = PressFeedback.overlay(Corners.full),
            )
            .padding(horizontal = if (hidden) 10.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = if (hidden) Symbols.VisibilityOff else Symbols.Visibility,
            contentDescription = stringResource(R.string.new_thread_visibility),
            tint = if (hidden) colors.text else colors.textSecondary,
            modifier = Modifier.size(15.dp),
        )
        if (hidden) {
            Text(
                text = stringResource(R.string.new_thread_visibility_hidden_short),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )
        }
    }
}

/** What the author declares about the content: a seal while nothing is declared, its short name once chosen, the choices in place. */
@Composable
private fun StatementSelector(statement: ThreadStatement?, enabled: Boolean, onSelect: (ThreadStatement?) -> Unit) {
    val colors = ExtendedTheme.colors
    val none = stringResource(R.string.new_thread_statement_none)
    val ai = stringResource(R.string.new_thread_statement_ai)
    val original = stringResource(R.string.new_thread_statement_original)
    Row(
        modifier = Modifier
            .height(28.dp)
            .animateContentSize(animationSpec = Motion.settle())
            .clip(Corners.full)
            .background(colors.chip)
            .clickMenu(
                items = {
                    listOf(
                        ContextMenuItem(null, none, selected = statement == null) { onSelect(null) },
                        ContextMenuItem(null, ai, selected = statement == ThreadStatement.AiGenerated) { onSelect(ThreadStatement.AiGenerated) },
                        ContextMenuItem(null, original, selected = statement == ThreadStatement.Original) { onSelect(ThreadStatement.Original) },
                    )
                },
                enabled = enabled,
                indication = PressFeedback.overlay(Corners.full),
            )
            .padding(horizontal = if (statement != null) 10.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Symbols.Verified,
            contentDescription = stringResource(R.string.new_thread_statement),
            tint = if (statement != null) colors.text else colors.textSecondary,
            modifier = Modifier.size(15.dp),
        )
        if (statement != null) {
            Text(
                text = stringResource(
                    when (statement) {
                        ThreadStatement.AiGenerated -> R.string.new_thread_statement_ai_short
                        ThreadStatement.Original -> R.string.new_thread_statement_original_short
                    }
                ),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
            )
        }
    }
}

/**
 * The pictures after the text, three to a row: each removable, its menu on a tap, lifted to be
 * dragged into the text on a hold; the add tile after them while there is room. Lit while a
 * picture dragged out of the text would come back here.
 */
@Composable
private fun PictureGrid(
    images: ImmutableList<BodyPicture>,
    count: Int,
    enabled: Boolean,
    drag: PictureDrag,
    highlighted: Boolean,
    onAdd: () -> Unit,
    onRemove: (BodyPicture) -> Unit,
    menu: (BodyPicture) -> List<ContextMenuItem>,
    onPlaced: (pictureId: Long, bounds: Rect) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val reduceMotion = LocalReduceMotion.current
    val keys: List<Any> = buildList {
        images.forEach { add(it.id) }
        if (count < MaxImages) add(AddTile)
    }
    val lit by animateFloatAsState(if (highlighted) 1f else 0f, label = "pictureGridLit")
    BoxWithConstraints(
        modifier = Modifier
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .fillMaxWidth()
            .onGloballyPositioned { drag.gridBounds = it.boundsInWindow() }
            .background(colors.accent.copy(alpha = 0.08f * lit), Corners.md)
            .padding(horizontal = 6.dp, vertical = 6.dp),
    ) {
        val density = LocalDensity.current
        val gap = 6.dp
        val cellSize = (maxWidth - gap * 2) / 3
        val step = with(density) { (cellSize + gap).roundToPx() }
        val rows = (keys.size + 2) / 3
        // The block grows and shrinks with its rows instead of jumping
        val height by animateDpAsState(
            targetValue = cellSize * rows + gap * (rows - 1).coerceAtLeast(0),
            animationSpec = if (reduceMotion) snap() else Motion.settle(),
            label = "pictureGridHeight",
        )
        Box(modifier = Modifier.fillMaxWidth().height(height)) {
            keys.forEachIndexed { place, cellKey ->
                key(cellKey) {
                    val target = IntOffset(step * (place % 3), step * (place / 3))
                    // A cell glides to its new place when one before it goes or comes
                    val offset = remember { Animatable(target, IntOffset.VectorConverter) }
                    LaunchedEffect(target) {
                        if (reduceMotion) offset.snapTo(target) else offset.animateTo(target, Motion.settle())
                    }
                    // A new picture grows in where it lands
                    val appear = remember { Animatable(if (reduceMotion) 1f else 0f) }
                    LaunchedEffect(Unit) { appear.animateTo(1f, Motion.pop()) }
                    val cell = Modifier
                        .offset { offset.value }
                        .size(cellSize)
                        .graphicsLayer {
                            alpha = appear.value.coerceIn(0f, 1f)
                            val scale = lerp(0.85f, 1f, appear.value)
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(Corners.sm)
                        .background(colors.chip)
                    if (cellKey == AddTile) {
                        Box(
                            modifier = cell.clickable(
                                interactionSource = null,
                                indication = PressFeedback.overlay(Corners.sm),
                                enabled = enabled,
                                role = Role.Button,
                                onClick = onAdd,
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(imageVector = Symbols.Add, contentDescription = stringResource(R.string.desc_add_image), tint = colors.textSecondary)
                            Text(
                                text = "$count/$MaxImages",
                                fontSize = 10.5.sp,
                                color = colors.textDisabled,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
                            )
                        }
                    } else {
                        val picture = images[place]
                        var bounds by remember { mutableStateOf(Rect.Zero) }
                        val lifted by animateFloatAsState(if (drag.picture?.id == picture.id) 0.35f else 1f, label = "gridPictureLifted")
                        Box(modifier = cell.graphicsLayer { alpha = lifted }) {
                            AsyncImage(
                                model = picture.uri,
                                contentDescription = stringResource(R.string.desc_image),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned {
                                        bounds = it.boundsInWindow()
                                        onPlaced(picture.id, bounds)
                                    }
                                    .pictureDrag(enabled, drag, picture, fromText = false, bounds = { bounds })
                                    .clickMenu(items = { menu(picture) }, enabled = enabled, indication = PressFeedback.overlay(Corners.sm)),
                            )
                            // Taken in a larger corner than the mark shows, to be easy to hit
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(36.dp)
                                    .clickable(enabled = enabled, role = Role.Button) { onRemove(picture) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.45f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Symbols.Close,
                                        contentDescription = stringResource(R.string.desc_remove_image),
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The add tile's key among the pictures'. */
private const val AddTile = "add"

/** The tools on glass over the keyboard or the emoticons: emoticons, pictures, mentions, and with pictures the original-size choice. */
@Composable
private fun ToolBar(
    panel: Boolean,
    enabled: Boolean,
    images: Int,
    original: Boolean,
    onPanel: () -> Unit,
    onPick: () -> Unit,
    onMention: () -> Unit,
    onOriginal: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 8.dp)
            .fillMaxWidth()
            .height(44.dp)
            .floatingGlass(Corners.full, barButton = false)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        PanelButton(shown = panel, onClick = onPanel)
        ComposerIconButton(
            icon = Symbols.Image,
            contentDescription = stringResource(R.string.insert_photo),
            enabled = enabled && images < MaxImages,
            onClick = onPick,
        )
        ComposerIconButton(
            icon = Symbols.AlternateEmail,
            contentDescription = stringResource(R.string.insert_mention),
            enabled = enabled,
            onClick = onMention,
        )
        Spacer(modifier = Modifier.weight(1f))
        if (images > 0) {
            ToggleChip(
                text = stringResource(R.string.origin_image),
                icon = Symbols.Hd,
                checked = original,
                onCheckedChange = onOriginal,
            )
        }
    }
}

@Composable
private fun ErrorRow(error: NewThreadError, viewModel: NewThreadViewModel, onVerify: () -> Unit, onRetry: () -> Unit) {
    val unknown = stringResource(R.string.error_unknown)
    val text = when (error) {
        is NewThreadError.Verification -> stringResource(R.string.reply_error_verification)
        is NewThreadError.Upload -> stringResource(R.string.reply_error_upload, error.message.ifEmpty { unknown })
        is NewThreadError.Send -> stringResource(R.string.reply_error_send, error.message.ifEmpty { unknown })
        NewThreadError.Unknown -> stringResource(R.string.new_thread_unknown)
    }
    NoticeRow(icon = if (error is NewThreadError.Verification) Symbols.VerifiedUser else Symbols.Warning, text = text) {
        when {
            error is NewThreadError.Verification && error.canVerify -> RowButton(stringResource(R.string.reply_verify), onVerify)
            error == NewThreadError.Unknown -> RowButton(stringResource(R.string.new_thread_retry)) {
                viewModel.dismissError()
                onRetry()
            }
        }
    }
}
