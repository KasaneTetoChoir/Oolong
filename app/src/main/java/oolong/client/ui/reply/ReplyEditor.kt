package oolong.client.ui.reply

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.webkit.MimeTypeMap
import androidx.appcompat.widget.AppCompatEditText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import oolong.client.data.emoticon.EmoticonSpanV2
import oolong.client.model.User
import oolong.client.ui.designsystem.theme.ExtendedTheme
import oolong.client.util.StringUtil
import oolong.client.util.hideKeyboard
import oolong.client.util.showKeyboard
import java.io.File
import java.util.UUID

/**
 * The reply's text, and the keyboard, driven from Compose. The text keeps emoticons as their
 * `#(name)` codes, which is how they are sent; the field shows them as pictures.
 */
@Stable
class ReplyEditorState {
    internal var view: ReplyEditText? = null
        set(value) {
            field = value
            pending?.let { text -> value?.let { show(it, text) } }
            pending = null
            pendingCursor?.let { offset -> value?.setSelection(offset.coerceIn(0, value.length())) }
            pendingCursor = null
            if (focusPending && value != null) {
                focusPending = false
                value.post { showKeyboard(value.context, value) }
            }
        }
    private var pending: String? = null
    private var pendingCursor: Int? = null
    private var focusPending = false

    /**
     * Takes pictures dropped on the field or sent by the keyboard, copied into the app; null
     * where the reply can't have pictures, which leaves them to the field as usual.
     */
    var onImages: ((List<Uri>) -> Unit)? = null

    /** Sends the reply, as Ctrl+Enter on a keyboard asks; null while it can't be sent. */
    var onSend: (() -> Unit)? = null

    /**
     * A backspace with the cursor at the very start, where there is nothing to delete; null
     * where that means nothing, as in a reply.
     */
    var onBackspaceAtStart: (() -> Unit)? = null

    /** Where the cursor is, or the end of the text before the field is there. */
    val cursor: Int get() = view?.selectionStart?.coerceAtLeast(0) ?: text.length

    /** Whether the field has the keyboard's focus. */
    val focused: Boolean get() = view?.hasFocus() == true

    /** Puts the cursor at [offset], focused, with the keyboard up. */
    fun focusAt(offset: Int) {
        val view = view
        if (view == null) {
            pendingCursor = offset
            focusPending = true
            return
        }
        view.requestFocus()
        view.setSelection(offset.coerceIn(0, view.length()))
        showKeyboard(view.context, view)
    }

    /**
     * The offset in the text nearest to [windowX], [windowY], a point in the window, and the
     * window y where something put in there would start: the top of its line at the line's start,
     * else the line's bottom, as what follows on the line moves below it. Null before the field
     * is there.
     */
    fun offsetAt(windowX: Float, windowY: Float): Pair<Int, Float>? {
        val view = view ?: return null
        val location = IntArray(2).also(view::getLocationInWindow)
        val layout = view.layout ?: return null
        val y = (windowY - location[1] - view.totalPaddingTop).coerceIn(0f, (layout.height - 1).coerceAtLeast(0).toFloat())
        val line = layout.getLineForVertical(y.toInt())
        val offset = layout.getOffsetForHorizontal(line, windowX - location[0] - view.totalPaddingLeft)
        return offset to (insertionY(offset) ?: return null)
    }

    /** Where something put in at [offset] would start, in the window y; see [offsetAt]. */
    fun insertionY(offset: Int): Float? {
        val view = view ?: return null
        val layout = view.layout ?: return null
        val location = IntArray(2).also(view::getLocationInWindow)
        val at = offset.coerceIn(0, view.length())
        val line = layout.getLineForOffset(at)
        val y = if (at == layout.getLineStart(line)) layout.getLineTop(line) else layout.getLineBottom(line)
        return (location[1] + view.totalPaddingTop + y).toFloat()
    }

    /** The window y of the top of the line [offset] is on. */
    fun lineTop(offset: Int): Float? {
        val view = view ?: return null
        val layout = view.layout ?: return null
        val location = IntArray(2).also(view::getLocationInWindow)
        return (location[1] + view.totalPaddingTop + layout.getLineTop(layout.getLineForOffset(offset.coerceIn(0, view.length())))).toFloat()
    }

    /** What is written, emoticons and mentions as their codes. */
    var text by mutableStateOf("")
        internal set

    /** The `@` being typed at the cursor, while one is. */
    var mention by mutableStateOf<MentionQuery?>(null)
        private set

    internal fun updateMention() {
        val view = view ?: return
        mention = if (view.selectionStart == view.selectionEnd) mentionQuery(view.text ?: "", view.selectionStart) else null
    }

    /**
     * Puts [user] in place of the `@` being typed, as a mention followed by a space, or, when
     * nothing is being typed, where the cursor is.
     */
    fun mention(user: User) {
        val code = (MentionCode.of(user) ?: "@${user.displayName}") + " "
        val view = view ?: return setText(text + code)
        val editable = view.text ?: return
        val query = mention
        val end = view.selectionStart.coerceAtLeast(0)
        val start = query?.start?.takeIf { it <= end } ?: end
        editable.replace(start, end, code)
        view.setSelection((start + code.length).coerceAtMost(view.length()))
        mention = null
    }

    /** Types an `@` at the cursor, which starts a mention. */
    fun startMention() {
        val view = view ?: return
        val start = view.selectionStart.coerceAtLeast(0)
        val before = view.text?.getOrNull(start - 1)
        // Typed after a letter or digit, it would read as part of an address
        insert(if (before != null && before.isLetterOrDigit()) " @" else "@")
        view.requestFocus()
        updateMention()
    }

    fun setText(value: String) {
        text = value
        val view = view
        if (view == null) pending = value else show(view, value)
    }

    /** Inserts [code], such as an emoticon's `#(name)`, where the cursor is. */
    fun insert(code: String) {
        val view = view ?: return setText(text + code)
        val start = view.selectionStart.coerceAtLeast(0)
        val end = view.selectionEnd.coerceAtLeast(start)
        val editable = view.text ?: return
        editable.replace(start, end, code)
        view.setText(StringUtil.getEmoticonContent(view, editable))
        view.setSelection((start + code.length).coerceAtMost(view.length()))
    }

    /** Shows the keyboard for the field, once the field is there if it is not yet. */
    fun showKeyboard() {
        val view = view
        if (view == null) focusPending = true else showKeyboard(view.context, view)
    }

    fun hideKeyboard() {
        focusPending = false
        view?.let {
            hideKeyboard(it.context, it)
            it.clearFocus()
        }
    }

    private fun show(view: ReplyEditText, value: String) {
        view.setText(StringUtil.getEmoticonContent(view, value))
        view.setSelection(view.length())
    }
}

@Composable
fun rememberReplyEditorState(): ReplyEditorState = remember { ReplyEditorState() }

/**
 * The reply's text field. [onFocus] fires when it is tapped, so a panel shown in place of the
 * keyboard can give way to it.
 */
@Composable
fun ReplyEditor(
    state: ReplyEditorState,
    hint: String,
    enabled: Boolean,
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    AndroidView(
        factory = { context ->
            ReplyEditText(context).also { view ->
                view.onChange = {
                    state.text = it
                    state.updateMention()
                }
                view.onSelection = { state.updateMention() }
                view.onFocused = onFocus
                view.onImages = { uris -> state.onImages?.invoke(uris) }
                view.takesImages = { state.onImages != null }
                view.onSend = { state.onSend?.invoke() != null }
                view.onBackspaceAtStart = { state.onBackspaceAtStart?.invoke() != null }
                state.view = view
            }
        },
        update = { view ->
            view.hint = hint
            view.enableLater(enabled)
            view.onFocused = onFocus
            view.setTextColor(colors.text.toArgb())
            view.setHintTextColor(colors.textSecondary.toArgb())
            view.setCursorColor(colors.accent.toArgb())
            view.mentionColor = colors.accent.toArgb()
        },
        onRelease = { if (state.view === it) state.view = null },
        modifier = modifier,
    )
}

/**
 * A plain multi-line field that shows emoticon codes as pictures and deletes a picture as a
 * whole: a backspace that would leave half of `#(name)` removes all of it.
 */
internal class ReplyEditText(context: Context) : AppCompatEditText(context) {
    var onChange: (String) -> Unit = {}
    var onSelection: () -> Unit = {}

    /** The colour mentions show in. */
    var mentionColor: Int = 0
    var onFocused: () -> Unit = {}
    var onImages: (List<Uri>) -> Unit = {}
    var takesImages: () -> Boolean = { false }

    /** Sends the reply; false when it can't be sent. */
    var onSend: () -> Boolean = { false }

    private var enabledWanted = true

    /**
     * Turns the field on or off once the frame's work is done. Turning it on or off restarts the
     * keyboard's connection, which looks for the next field to move to and so measures the page;
     * done while Compose applies a change to the page, that measure fails and later ones crash.
     */
    fun enableLater(enabled: Boolean) {
        if (enabled == enabledWanted) return
        enabledWanted = enabled
        post { if (isEnabled != enabledWanted) isEnabled = enabledWanted }
    }

    /** A backspace at the very start; false when that means nothing here. */
    var onBackspaceAtStart: () -> Boolean = { false }
    private var fixing = false

    init {
        background = null
        gravity = Gravity.TOP or Gravity.START
        setPadding(0, 0, 0, 0)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setLineSpacing(0f, 1.35f)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        setOnFocusChangeListener { _, hasFocus -> if (hasFocus) onFocused() }
        // Pictures dragged in from another app, or sent by the keyboard, become the reply's
        // pictures rather than an address in its text
        ViewCompat.setOnReceiveContentListener(this, arrayOf("image/*")) { _, payload ->
            if (!takesImages()) return@setOnReceiveContentListener payload
            val split = payload.partition { item -> item.uri != null && payload.clip.description.hasMimeType("image/*") }
            val images = split.first?.clip
            val uris = images?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } }.orEmpty()
            if (uris.isNotEmpty()) copyIn(uris)
            split.second
        }
        setOnClickListener { onFocused() }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable) {
                if (fixing) return
                fixing = true
                removeBrokenEmoticons(s)
                removeBrokenMentions(s)
                spanMentions(s, mentionColor)
                fixing = false
                onChange(s.toString())
            }
        })
    }

    /**
     * Copies [uris] into the app before taking them: the right to read what another app hands
     * over ends with the drop, and the reply may be sent much later.
     */
    private fun copyIn(uris: List<Uri>) {
        val scope = findViewTreeLifecycleOwner()?.lifecycleScope ?: return
        val resolver = context.contentResolver
        val folder = File(context.cacheDir, "dropped").apply { mkdirs() }
        scope.launch {
            val copies = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    runCatching {
                        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(resolver.getType(uri)) ?: "jpg"
                        val file = File(folder, "${UUID.randomUUID()}.$extension")
                        resolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: return@runCatching null
                        Uri.fromFile(file)
                    }.getOrNull()
                }
            }
            if (copies.isNotEmpty()) onImages(copies)
        }
    }

    // Ctrl+Enter sends, as in other apps' message fields; Enter alone starts a new line
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) && event.isCtrlPressed && onSend()) return true
        if (keyCode == KeyEvent.KEYCODE_DEL && atStart() && onBackspaceAtStart()) return true
        return super.onKeyDown(keyCode, event)
    }

    private fun atStart() = selectionStart == 0 && selectionEnd == 0

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        // Called from the constructor, before the fields are set
        @Suppress("SENSELESS_COMPARISON")
        if (onSelection != null) onSelection()
    }

    // Keyboards delete through the connection, which at the very start has nothing to delete and
    // so tells nobody; a delete asked there is the backspace at the start
    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val connection = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(connection, true) {
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0 && afterLength == 0 && atStart() && onBackspaceAtStart()) return true
                return super.deleteSurroundingText(beforeLength, afterLength)
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_DEL && event.action == KeyEvent.ACTION_DOWN && atStart() && onBackspaceAtStart()) return true
                return super.sendKeyEvent(event)
            }
        }
    }

    fun setCursorColor(color: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            textCursorDrawable = GradientDrawable().apply {
                setColor(color)
                setSize((2 * resources.displayMetrics.density).toInt(), 0)
            }
        }
    }

    /** Removes what is left of an emoticon whose code lost a character, along with its picture. */
    private fun removeBrokenEmoticons(text: Editable) {
        text.getSpans(0, text.length, EmoticonSpanV2::class.java).forEach { span ->
            val start = text.getSpanStart(span)
            val end = text.getSpanEnd(span)
            if (start < 0 || end <= start) return@forEach
            val code = text.subSequence(start, end).toString()
            if (!EmoticonCode.matches(code)) {
                text.removeSpan(span)
                text.delete(start, end)
            }
        }
        // Spans are exclusive, so text typed right after one is not swallowed by it
        text.getSpans(0, text.length, EmoticonSpanV2::class.java).forEach { span ->
            if (text.getSpanFlags(span) and Spanned.SPAN_EXCLUSIVE_EXCLUSIVE != Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) {
                val start = text.getSpanStart(span)
                val end = text.getSpanEnd(span)
                text.removeSpan(span)
                text.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    /** Removes what is left of a mention whose code lost a character. */
    private fun removeBrokenMentions(text: Editable) {
        text.getSpans(0, text.length, MentionSpan::class.java).forEach { span ->
            val start = text.getSpanStart(span)
            val end = text.getSpanEnd(span)
            text.removeSpan(span)
            if (start >= 0 && end > start && !MentionCode.Pattern.matches(text.subSequence(start, end))) text.delete(start, end)
        }
    }

    private companion object {
        val EmoticonCode = Regex("""#\([^()]+\)""")
    }
}
