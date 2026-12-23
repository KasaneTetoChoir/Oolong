package oolong.client.ui.newthread

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import oolong.client.arch.Actions
import oolong.client.data.draft.DraftBlock
import oolong.client.data.draft.DraftContent
import oolong.client.data.draft.DraftPicture
import oolong.client.data.draft.DraftRepository
import oolong.client.data.error.getErrorCode
import oolong.client.data.post.CaptchaAnswer
import oolong.client.data.post.NewThread
import oolong.client.data.post.PostRepository
import oolong.client.data.post.PostResultUnknownException
import oolong.client.data.post.PostedThread
import oolong.client.navigation.CaptchaKey
import oolong.client.ui.captcha.CaptchaResults
import oolong.client.ui.captcha.inApp
import oolong.core.network.VerificationChallenge
import oolong.core.network.VerificationRequiredException
import java.util.UUID
import javax.inject.Inject

/** Why the last attempt to post did not go through, shown above what was written, which stays. */
sealed interface NewThreadError {
    /** The server wants the account verified first; with [canVerify], by a captcha done in the app. */
    data class Verification(val canVerify: Boolean) : NewThreadError

    data class Upload(val message: String) : NewThreadError

    data class Send(val code: Int, val message: String) : NewThreadError

    /** No answer came, and the thread was not found among the account's: it may be sent again. */
    data object Unknown : NewThreadError
}

@Immutable
data class NewThreadState(
    /** The text and its pictures, placed among it or after it. */
    val body: ThreadBody = ThreadBody(),
    /** Whether the pictures go up at their original size. */
    val originalImages: Boolean = false,
    val uploading: Boolean = false,
    val sending: Boolean = false,
    /** Looking among the account's threads for one whose sending got no answer. */
    val checking: Boolean = false,
    val error: NewThreadError? = null,
) {
    val busy: Boolean get() = uploading || sending || checking
}

/**
 * Starting a thread: uploads the pictures, then sends it once. A captcha the app can show is
 * answered and the same thread sent again; a send that got no answer is looked for among the
 * account's threads before it may be sent again, so it is not posted twice.
 */
@HiltViewModel
class NewThreadViewModel @Inject constructor(
    private val repository: PostRepository,
    private val drafts: DraftRepository,
) : ViewModel() {
    /** The key the thread's draft is saved under: the draft's taken up, or a new one. */
    private var draftKey: String? = null

    fun draftKey(draft: String?): String = draftKey ?: (draft ?: drafts.newThreadKey()).also { draftKey = it }

    /** Takes up the draft under [key]: its body here, the rest returned for the page's fields. */
    suspend fun restore(key: String): DraftContent.Thread? {
        val draft = drafts.get(key)?.content as? DraftContent.Thread ?: return null
        _state.update { it.copy(body = draft.toBody(), originalImages = draft.originalImages) }
        return draft
    }

    /** Saves what is written as a draft, with the page's [fields]. */
    suspend fun saveDraft(key: String, forumId: Long, forumName: String, fields: DraftContent.Thread) {
        val body = _state.value.body
        drafts.saveThread(
            key, forumId, forumName,
            fields.copy(
                blocks = body.blocks.map { it.toDraft() },
                grid = body.grid.map { DraftPicture(it.id, it.uri) },
                nextId = body.nextId,
                originalImages = _state.value.originalImages,
            ),
        )
    }

    private val actions = Actions(viewModelScope)
    private val _state = MutableStateFlow(NewThreadState())
    val state: StateFlow<NewThreadState> = _state.asStateFlow()

    private val _posted = Channel<PostedThread>(Channel.BUFFERED)

    /** The thread once it went through. */
    val posted: Flow<PostedThread> = _posted.receiveAsFlow()

    /** The thread as sent last, with its pictures in its content, and the tbs it went with. */
    private var last: Pair<NewThread, String?>? = null

    /** The captcha the last send ran into, while it waits on it. */
    private var waiting: Pair<String, VerificationChallenge.Captcha>? = null

    init {
        viewModelScope.launch {
            CaptchaResults.results.collect { passed ->
                val (request, captcha) = waiting?.takeIf { it.first == passed.request } ?: return@collect
                waiting = null
                val (thread, tbs) = last ?: return@collect
                post(thread, tbs, CaptchaAnswer(passed.vcode, captcha.vcodeMd5, captcha.vcodeType))
            }
        }
    }

    fun addImages(uris: List<String>) = updateBody { it.addToGrid(uris) }

    fun removeImage(pictureId: Long) = updateBody { it.remove(pictureId) }

    fun replaceImage(pictureId: Long, uri: String) = updateBody { it.replace(pictureId, uri) }

    fun setText(blockId: Long, text: String) = updateBody { it.withText(blockId, text) }

    fun selectImage(pictureId: Long?) = updateBody { it.select(pictureId) }

    /** Places picture [pictureId] in text block [blockId] at [offset]; null when it can't go there. */
    fun placeImage(pictureId: Long, blockId: Long, offset: Int): BodyCursor? = changeBody { it.place(pictureId, blockId, offset) }

    fun moveImageToEnd(pictureId: Long): BodyCursor? = changeBody { it.moveToEnd(pictureId) }

    /** A backspace at the start of text block [blockId]; where the cursor goes, if it moves. */
    fun backspaceAtStart(blockId: Long): BodyCursor? = changeBody { it.backspaceAtStart(blockId) }

    private fun updateBody(change: (ThreadBody) -> ThreadBody) = _state.update { it.copy(body = change(it.body)) }

    private fun changeBody(change: (ThreadBody) -> Pair<ThreadBody, BodyCursor?>?): BodyCursor? {
        var cursor: BodyCursor? = null
        _state.update { state ->
            val (body, to) = change(state.body) ?: return@update state
            cursor = to
            state.copy(body = body)
        }
        return cursor
    }

    fun setOriginalImages(original: Boolean) = _state.update { it.copy(originalImages = original) }

    fun dismissError() = _state.update { it.copy(error = null) }

    /** The captcha the thread waits on, to open; null when it waits on none the app can show. */
    fun captcha(): CaptchaKey? = waiting?.let { (request, captcha) -> CaptchaKey(captcha.picUrl, request) }

    /**
     * Uploads the pictures, if any, and sends [thread] with the body as its content, the pictures
     * placed in the text where they stand and the rest after it, once.
     */
    fun send(thread: NewThread, tbs: String?) = actions.launch("send") {
        _state.update { it.copy(error = null) }
        val body = _state.value.body
        val images = body.pictures
        val content = if (images.isEmpty()) {
            body.content(emptyMap())
        } else {
            _state.update { it.copy(uploading = true) }
            val pictures = try {
                repository.uploadPictures(thread.forumName, images.map { it.uri }, original = _state.value.originalImages)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.update { it.copy(error = NewThreadError.Upload(e.message.orEmpty())) }
                null
            } finally {
                _state.update { it.copy(uploading = false) }
            }
            pictures ?: return@launch
            body.content(images.map { it.id }.zip(pictures).toMap())
        }
        post(thread.copy(content = content), tbs, captcha = null)
    }

    private suspend fun post(thread: NewThread, tbs: String?, captcha: CaptchaAnswer?) {
        last = thread to tbs
        val since = System.currentTimeMillis() / 1000
        _state.update { it.copy(sending = true, error = null) }
        try {
            val posted = repository.startThread(thread, tbs, captcha)
            _state.update { it.copy(sending = false) }
            draftKey?.let(drafts::deleteLater)
            _posted.send(posted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: VerificationRequiredException) {
            val page = (e.challenge as? VerificationChallenge.Captcha)?.takeIf { it.inApp }
            waiting = page?.let { UUID.randomUUID().toString() to it }
            _state.update { it.copy(sending = false, error = NewThreadError.Verification(canVerify = page != null)) }
        } catch (e: PostResultUnknownException) {
            _state.update { it.copy(sending = false, checking = true) }
            val found = runCatching { repository.findPosted(thread, since) }.getOrNull()
            _state.update { it.copy(checking = false, error = if (found == null) NewThreadError.Unknown else null) }
            if (found != null) {
                draftKey?.let(drafts::deleteLater)
                _posted.send(found)
            }
        } catch (e: Throwable) {
            _state.update { it.copy(sending = false, error = NewThreadError.Send(e.getErrorCode(), e.message.orEmpty())) }
        }
    }
}

private fun BodyBlock.toDraft(): DraftBlock = when (this) {
    is BodyBlock.Text -> DraftBlock.Text(id, text)
    is BodyBlock.Picture -> DraftBlock.Picture(id, DraftPicture(picture.id, picture.uri))
}

private fun DraftContent.Thread.toBody(): ThreadBody = ThreadBody(
    blocks = blocks.map { block ->
        when (block) {
            is DraftBlock.Text -> BodyBlock.Text(block.id, block.text)
            is DraftBlock.Picture -> BodyBlock.Picture(block.id, BodyPicture(block.picture.id, block.picture.uri))
        }
    }.ifEmpty { listOf(BodyBlock.Text(0, "")) }.toImmutableList(),
    grid = grid.map { BodyPicture(it.id, it.uri) }.toImmutableList(),
    nextId = nextId,
)
