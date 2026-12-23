package oolong.client.ui.drafts

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import oolong.client.R
import oolong.client.data.draft.Draft
import oolong.client.data.draft.DraftContent
import oolong.client.data.draft.DraftRepository
import oolong.client.database.DraftKinds
import oolong.client.navigation.LocalNavigator
import oolong.client.navigation.Navigator
import oolong.client.navigation.NewThreadKey
import oolong.client.navigation.ThreadKey
import oolong.client.ui.components.ContentImage
import oolong.client.ui.components.relativeTime
import oolong.client.ui.designsystem.BackNavigationIcon
import oolong.client.ui.designsystem.ConfirmDialog
import oolong.client.ui.designsystem.ContextMenuItem
import oolong.client.ui.designsystem.GlassScaffold
import oolong.client.ui.designsystem.GlassTopBar
import oolong.client.ui.designsystem.GlassTopBarTitle
import oolong.client.ui.designsystem.MyLazyColumn
import oolong.client.ui.designsystem.longPressMenu
import oolong.client.ui.designsystem.motionItem
import oolong.client.ui.designsystem.rememberDialogState
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.designsystem.theme.Symbols
import oolong.client.ui.reply.MentionCode
import oolong.core.designsystem.theme.SmoothCornerShape
import oolong.core.designsystem.theme.Spacing
import oolong.core.designsystem.theme.TextStyles
import javax.inject.Inject

@HiltViewModel
class DraftsViewModel @Inject constructor(private val drafts: DraftRepository) : ViewModel() {
    /** The account's drafts, the latest first; null until read. */
    val list: StateFlow<List<Draft>?> = drafts.drafts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun delete(key: String) = drafts.deleteLater(key)
}

/**
 * The account's drafts, the latest first: replies and new threads, each saying where it goes. A
 * tap takes it up where it was written; a long press offers that or deleting it.
 */
@Composable
fun DraftsPage(
    navigator: Navigator = LocalNavigator.current,
    viewModel: DraftsViewModel = hiltViewModel(),
) {
    val drafts by viewModel.list.collectAsStateWithLifecycle()
    val deleteDialog = rememberDialogState()
    var deleting by remember { mutableStateOf<String?>(null) }
    ConfirmDialog(
        dialogState = deleteDialog,
        onConfirm = { deleting?.let(viewModel::delete) },
        confirmText = stringResource(id = R.string.title_delete),
    ) {
        Text(text = stringResource(id = R.string.drafts_delete_title))
    }
    GlassScaffold(
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { GlassTopBarTitle(text = stringResource(id = R.string.title_drafts)) },
                navigationIcon = { BackNavigationIcon(onBackPressed = { navigator.navigateUp() }) },
            )
        },
    ) { padding ->
        val list = drafts ?: return@GlassScaffold
        if (list.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(text = stringResource(id = R.string.drafts_empty), style = TextStyles.label, color = ExtendedTheme.colors.textSecondary)
            }
            return@GlassScaffold
        }
        val keepEditing = stringResource(id = R.string.editor_keep_editing)
        val deleteLabel = stringResource(id = R.string.title_delete)
        MyLazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = padding) {
            items(list, key = { it.key }) { draft ->
                val open = { navigator.navigate(draft.destination()) }
                DraftRow(
                    draft = draft,
                    onOpen = open,
                    menu = {
                        listOf(
                            ContextMenuItem(Symbols.Edit, keepEditing) { open() },
                            ContextMenuItem(Symbols.Delete, deleteLabel) {
                                deleting = draft.key
                                deleteDialog.show()
                            },
                        )
                    },
                    modifier = Modifier.motionItem(this),
                )
            }
        }
    }
}

/** Where a draft is taken up: the new thread's page, or the thread at the floor it replies to. */
private fun Draft.destination() = when (kind) {
    DraftKinds.Thread -> {
        val thread = content as? DraftContent.Thread
        NewThreadKey(
            forumId = forumId,
            forumName = forumName,
            tabs = thread?.tabs.orEmpty().map { NewThreadKey.Tab(it.id, it.name) },
            draft = key,
        )
    }

    else -> ThreadKey(threadId = threadId, forumId = forumId, postId = postId, replyDraft = key)
}

@Composable
private fun DraftRow(
    draft: Draft,
    onOpen: () -> Unit,
    menu: () -> List<ContextMenuItem>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = ExtendedTheme.colors
    val content = draft.content
    val image = content.images.firstOrNull()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .longPressMenu(items = menu, onClick = onOpen)
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = place(context, draft),
                style = TextStyles.caption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val title = (content as? DraftContent.Thread)?.title.orEmpty()
            if (title.isNotBlank()) {
                Text(text = title, style = TextStyles.nameCompact, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val text = shownText(content.text)
            if (text.isNotBlank()) {
                Text(
                    text = text,
                    fontSize = if (title.isNotBlank()) 14.sp else 15.sp,
                    color = if (title.isNotBlank()) colors.textSecondary else colors.text,
                    maxLines = if (title.isNotBlank()) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(text = relativeTime(draft.updatedAt / 1000), style = TextStyles.caption, color = colors.textSecondary)
        }
        if (image != null) {
            Box(contentAlignment = Alignment.BottomEnd) {
                ContentImage(
                    imageUri = image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    shape = SmoothCornerShape(12.dp),
                    modifier = Modifier.size(64.dp),
                )
                if (content.images.size > 1) {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(content.images.size.toString()) }
                        },
                        fontSize = 11.sp,
                        color = Color.White,
                        modifier = Modifier
                            .padding(4.dp)
                            .background(Color.Black.copy(alpha = 0.45f), SmoothCornerShape(8.dp))
                            .padding(horizontal = 6.dp),
                    )
                }
            }
        }
    }
}

/** Mentions as the text shows them, `@name`, rather than as they are sent. */
private fun shownText(text: String): String =
    MentionCode.Pattern.replace(text) { "@" + it.groupValues[2] }.replace('\n', ' ').trim()

/** Where a draft goes, in words: the forum of a new thread, or what a reply answers and in which thread. */
private fun place(context: Context, draft: Draft): String {
    val parts = buildList {
        when (draft.kind) {
            DraftKinds.Thread -> {
                add(context.getString(R.string.drafts_new_thread))
                add(context.getString(R.string.title_forum, draft.forumName))
            }

            DraftKinds.ReplyToSubPost -> {
                add(context.getString(R.string.drafts_reply_to, draft.replyTo))
                if (draft.floor > 0) add(context.getString(R.string.tip_post_floor, draft.floor))
            }

            DraftKinds.ReplyToPost -> add(context.getString(R.string.drafts_reply_to_floor, draft.floor))
            else -> add(context.getString(R.string.drafts_reply_to_thread))
        }
        if (draft.kind != DraftKinds.Thread) add(draft.threadTitle.ifBlank { context.getString(R.string.title_forum, draft.forumName) })
    }
    return parts.joinToString(" · ")
}
