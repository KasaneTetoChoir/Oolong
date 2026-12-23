package oolong.client.ui.user.member

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import oolong.client.R
import oolong.client.arch.LoadStatus
import oolong.client.model.ThreadSummary
import oolong.client.navigation.ForumMemberSheetKey
import oolong.client.navigation.LocalNavigator
import oolong.client.navigation.Navigator
import oolong.client.navigation.ThreadKey
import oolong.client.navigation.UserProfileKey
import oolong.client.ui.components.EmoticonText
import oolong.client.ui.components.LoadMoreEffect
import oolong.client.ui.components.NetworkImage
import oolong.client.ui.components.loadMoreFooter
import oolong.client.ui.components.relativeTime
import oolong.client.ui.designsystem.Avatar
import oolong.client.ui.designsystem.IconButton
import oolong.client.ui.designsystem.MyLazyColumn
import oolong.client.ui.designsystem.placeholder.PlaceholderHighlight
import oolong.client.ui.designsystem.placeholder.fade
import oolong.client.ui.designsystem.placeholder.placeholder
import oolong.client.ui.designsystem.rememberNumeralFontFamily
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.ui.designsystem.theme.Symbols
import oolong.client.ui.designsystem.trimToCharacters
import oolong.client.ui.forum.LevelProgress
import oolong.client.util.StringUtil
import oolong.client.util.StringUtil.getShortNumString
import oolong.client.util.Util.getIconColorByLevel
import oolong.core.designsystem.theme.Corners
import oolong.core.designsystem.theme.TextStyles

@Composable
fun ForumMemberSheet(
    key: ForumMemberSheetKey,
    navigator: Navigator = LocalNavigator.current,
    viewModel: ForumMemberViewModel = hiltViewModel<ForumMemberViewModel, ForumMemberViewModel.Factory> { it.create(key) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ForumMemberContent(
        state = state,
        onClose = { navigator.navigateUp() },
        onOpenUser = { navigator.navigate(UserProfileKey(key.uid)) },
        onOpenThread = { navigator.navigate(ThreadKey(threadId = it.id, forumId = key.forumId)) },
        onLoadMore = viewModel::loadMore,
        onRetry = viewModel::retry,
    )
}

/** Who the user is, how they stand in the forum, then the threads they started there. */
@Composable
fun ForumMemberContent(
    state: ForumMemberState,
    onClose: () -> Unit,
    onOpenUser: () -> Unit,
    onOpenThread: (ThreadSummary) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    val listState = rememberLazyListState()
    val threads = state.threads
    val refreshError = threads.refresh as? LoadStatus.Error
    LoadMoreEffect(listState, enabled = threads.hasMore && threads.append == LoadStatus.Idle, onLoadMore = onLoadMore)
    Column(modifier = Modifier.fillMaxSize()) {
        MemberHeader(state, onClose, onOpenUser)
        MyLazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 8.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            item(key = "Standing") {
                Column(modifier = Modifier.padding(horizontal = SheetMargin)) {
                    MemberLevel(state)
                    Spacer(modifier = Modifier.height(16.dp))
                    MemberFigures(state)
                    Spacer(modifier = Modifier.height(20.dp))
                    Text(
                        text = stringResource(id = R.string.forum_stat_threads),
                        style = TextStyles.name,
                        fontWeight = FontWeight.Bold,
                        color = ExtendedTheme.colors.text,
                    )
                }
            }
            items(items = threads.items, key = { it.id }) { thread ->
                MemberThread(thread, onClick = { onOpenThread(thread) })
            }
            when {
                threads.items.isNotEmpty() -> loadMoreFooter(threads.append, threads.hasMore, onRetry = onRetry)
                refreshError != null -> loadMoreFooter(refreshError, hasMore = true, onRetry = onRetry)
                threads.waiting -> loadMoreFooter(LoadStatus.Loading, hasMore = true, onRetry = onRetry)
                else -> item(key = "Empty") {
                    Text(
                        text = stringResource(
                            id = when {
                                state.threadsHidden -> R.string.title_user_hide_post
                                // Counted, yet not listed
                                (state.member?.threadCount ?: 0) > 0 -> R.string.title_empty
                                else -> R.string.forum_member_no_threads
                            }
                        ),
                        style = TextStyles.label,
                        color = ExtendedTheme.colors.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = SheetMargin, vertical = 36.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MemberHeader(state: ForumMemberState, onClose: () -> Unit, onOpenUser: () -> Unit) {
    val colors = ExtendedTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = SheetMargin - HeaderPress, end = 4.dp, top = 4.dp, bottom = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .weight(1f)
                .clip(Corners.md)
                .clickable(onClick = onOpenUser)
                .padding(HeaderPress),
        ) {
            Avatar(data = StringUtil.getAvatarUrl(state.portrait), size = 48.dp, contentDescription = null)
            Column {
                Text(
                    text = state.name,
                    fontSize = 18.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(id = R.string.forum_member_in, state.forumName),
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onClose) {
            Icon(imageVector = Symbols.Close, contentDescription = stringResource(id = R.string.btn_close), tint = colors.text)
        }
    }
}

/** Their title and level in the forum, in the level's colour, over the way to the next level. */
@Composable
private fun MemberLevel(state: ForumMemberState) {
    val member = state.member
    val level = member?.level?.takeIf { it > 0 } ?: state.level
    val color = levelColor(level)
    val numerals = rememberNumeralFontFamily()
    val waiting = state.load == LoadStatus.Loading
    Column(modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Row {
            Text(
                text = member?.levelName ?: if (waiting) PlaceholderTitle else "",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.alignByBaseline().waiting(waiting),
            )
            Spacer(modifier = Modifier.weight(1f).width(12.dp))
            Text(text = "LV", fontFamily = numerals, fontSize = 16.sp, color = color, modifier = Modifier.alignByBaseline())
            Spacer(modifier = Modifier.width(2.dp))
            Text(text = "$level", fontFamily = numerals, fontSize = 34.sp, lineHeight = 34.sp, color = color, modifier = Modifier.alignByBaseline())
        }
        Spacer(modifier = Modifier.height(4.dp))
        LevelProgress(member?.score ?: 0, member?.levelUpScore ?: 0, color)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (member != null) stringResource(id = R.string.forum_member_score, member.score, member.levelUpScore) else if (waiting) PlaceholderScore else "",
            style = TextStyles.footnote,
            color = ExtendedTheme.colors.textSecondary,
            modifier = Modifier.waiting(waiting),
        )
    }
}

@Composable
private fun MemberFigures(state: ForumMemberState) {
    val member = state.member
    val waiting = state.load == LoadStatus.Loading
    Row(modifier = Modifier.fillMaxWidth()) {
        val followed = member?.followedDays
        if (member != null && followed == null) {
            MemberFigure(stringResource(id = R.string.forum_member_not_followed), stringResource(id = R.string.forum_member_this_forum), waiting = false)
        } else {
            MemberFigure(followed?.let { days(it) }, stringResource(id = R.string.forum_member_followed), waiting)
        }
        MemberFigure(member?.let { days(it.signedDays) }, stringResource(id = R.string.forum_member_signed), waiting)
        MemberFigure(
            member?.threadCount?.takeUnless { state.threadsHidden }?.getShortNumString(),
            stringResource(id = R.string.forum_stat_threads),
            waiting,
        )
    }
}

@Composable
private fun days(count: Int) = pluralStringResource(id = R.plurals.forum_member_days, count = count, count)

/** One [value] over its [label]; a dash stands for one not known. */
@Composable
private fun RowScope.MemberFigure(value: String?, label: String, waiting: Boolean) {
    Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
        Text(
            text = value ?: if (waiting) PlaceholderFigure else "—",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = ExtendedTheme.colors.text,
            maxLines = 1,
            // Figures alone stand in a lower line than figures with Chinese after them
            modifier = Modifier.waiting(waiting).trimToCharacters(18.sp),
        )
        Text(text = label, style = TextStyles.footnote, color = ExtendedTheme.colors.textSecondary, modifier = Modifier.padding(top = 6.dp))
    }
}

/** A thread without its author or forum, which the sheet names. */
@Composable
private fun MemberThread(thread: ThreadSummary, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = SheetMargin, vertical = 12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            // Its lines run on in one
            val abstract = remember(thread.abstract) { thread.abstract.trim().replace(LineBreaks, " ") }
            EmoticonText(
                text = thread.title.ifBlank { abstract },
                style = TextStyles.name,
                color = colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (thread.title.isNotBlank() && abstract.isNotEmpty()) {
                EmoticonText(
                    text = abstract,
                    style = TextStyles.label,
                    fontWeight = FontWeight.Normal,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val likes = thread.agree.count
            Text(
                text = listOfNotNull(
                    relativeTime(thread.createTime),
                    pluralStringResource(id = R.plurals.forum_member_thread_replies, count = thread.replyCount, thread.replyCount.getShortNumString())
                        .takeIf { thread.replyCount > 0 },
                    pluralStringResource(id = R.plurals.forum_member_thread_likes, count = likes.toInt(), likes.getShortNumString()).takeIf { likes > 0 },
                ).joinToString(" · "),
                style = TextStyles.footnote,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        val picture = thread.images.firstOrNull()?.small ?: thread.video?.cover
        if (!picture.isNullOrEmpty()) {
            NetworkImage(
                imageUri = picture,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(64.dp),
                shape = Corners.sm,
            )
        }
    }
}

/** The colour of a level's badge, a little deeper on a light sheet, where it colours thin text. */
@Composable
private fun levelColor(level: Int): Color {
    val color = Color(getIconColorByLevel("$level"))
    return if (ExtendedTheme.colors.isNightMode) color else color.run { copy(red = red * Deeper, green = green * Deeper, blue = blue * Deeper) }
}

@Composable
private fun Modifier.waiting(waiting: Boolean): Modifier =
    if (waiting) placeholder(visible = true, shape = Corners.xs, highlight = PlaceholderHighlight.fade()) else this

private val SheetMargin = 20.dp

/** How far the press on the name reaches past it. */
private val HeaderPress = 8.dp

private const val Deeper = 0.9f

private val LineBreaks = Regex("\\s*\\n\\s*")

private const val PlaceholderTitle = "000000"
private const val PlaceholderScore = "0000000000"
private const val PlaceholderFigure = "0000"
