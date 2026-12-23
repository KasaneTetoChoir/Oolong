package oolong.client.ui.reply

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import oolong.client.data.user.UserRepository
import oolong.client.model.User
import oolong.client.ui.designsystem.Avatar
import oolong.client.ui.designsystem.Reveal
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.util.StringUtil
import oolong.core.designsystem.theme.Corners
import oolong.core.designsystem.theme.PressFeedback
import javax.inject.Inject

/**
 * Whom an `@` being typed may mean: the thread's people first, then those the account follows,
 * then anyone the server finds by the word typed, each once.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class MentionViewModel @Inject constructor(private val users: UserRepository) : ViewModel() {
    private val word = MutableStateFlow<String?>(null)
    private val participants = MutableStateFlow<List<MentionCandidate>>(emptyList())

    // Asked for the first time an @ is typed, then kept
    private val followed = MutableStateFlow<List<User>?>(null)

    private val found = word.transformLatest { word ->
        emit(emptyList())
        if (word.isNullOrEmpty()) return@transformLatest
        // Not on every key typed
        delay(SearchDelayMillis)
        emit(load(word))
    }

    val candidates: StateFlow<List<MentionCandidate>> = combine(word, participants, followed, found) { word, participants, followed, found ->
        if (word == null) return@combine emptyList()
        val seen = HashSet<Long>()
        val listed = participants + followed.orEmpty().map { MentionCandidate(it) } + found.map { MentionCandidate(it) }
        listed.filter { it.user.matches(word) && MentionCode.of(it.user) != null && seen.add(it.user.id) }.take(MaxShown)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun update(word: String?, participants: List<MentionCandidate>) {
        this.participants.value = participants
        this.word.value = word
        if (word != null && followed.value == null) {
            followed.value = emptyList()
            viewModelScope.launch { followed.value = load("") }
        }
    }

    private suspend fun load(word: String): List<User> = try {
        users.mentionable(word)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    private fun User.matches(word: String): Boolean =
        word.isEmpty() || displayName.contains(word, ignoreCase = true) || name.contains(word, ignoreCase = true)

    private companion object {
        const val SearchDelayMillis = 300L
        const val MaxShown = 30
    }
}

/**
 * The people an `@` being typed in [editor] may mean, opening under the text while one is and
 * there is anyone to show; picking one writes the mention. [listModifier] dresses the list
 * itself, as on glass, and is not there while it is closed.
 */
@Composable
fun MentionList(
    editor: ReplyEditorState,
    participants: () -> List<MentionCandidate>,
    modifier: Modifier = Modifier,
    listModifier: Modifier = Modifier,
    viewModel: MentionViewModel = hiltViewModel(key = "mentions"),
) {
    LaunchedEffect(editor, viewModel) {
        snapshotFlow { editor.mention?.word }.collect { viewModel.update(it, if (it == null) emptyList() else participants()) }
    }
    val candidates by viewModel.candidates.collectAsStateWithLifecycle()
    Reveal(candidates.takeIf { editor.mention != null && it.isNotEmpty() }, modifier = modifier) { shown ->
        LazyColumn(modifier = listModifier.fillMaxWidth().heightIn(max = MaxHeight)) {
            items(shown, key = { it.user.id }) { candidate ->
                MentionRow(candidate, onClick = { editor.mention(candidate.user) })
            }
        }
    }
}

@Composable
private fun MentionRow(candidate: MentionCandidate, onClick: () -> Unit) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = null, indication = PressFeedback.overlay(Corners.sm), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Avatar(data = StringUtil.getAvatarUrl(candidate.user.portrait), size = 28.dp, contentDescription = null)
        Text(
            text = candidate.user.displayName,
            fontSize = 15.sp,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (candidate.role.isNotEmpty()) {
            Text(text = candidate.role, fontSize = 12.sp, color = colors.textSecondary, maxLines = 1)
        }
    }
}

private val MaxHeight = 172.dp
