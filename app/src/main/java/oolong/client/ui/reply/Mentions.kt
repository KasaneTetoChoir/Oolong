package oolong.client.ui.reply

import android.graphics.Canvas
import android.graphics.Paint
import android.text.Spannable
import android.text.style.ReplacementSpan
import androidx.compose.runtime.Immutable
import oolong.client.model.User

/** Someone the text can mention, with what they are to the thread, such as 「楼主」, or nothing. */
@Immutable
data class MentionCandidate(val user: User, val role: String = "")

/**
 * The people of a page in the order they are listed, each once with the first role given them,
 * leaving out [viewerId], who doesn't mention themselves.
 */
fun participants(people: Sequence<Pair<User, String>>, viewerId: Long?): List<MentionCandidate> {
    val seen = HashSet<Long>()
    return people.filter { (user, _) -> user.id != 0L && user.id != viewerId && seen.add(user.id) }
        .map { (user, role) -> MentionCandidate(user, role) }
        .toList()
}

/** An `@` being typed: where it is in the text, and what follows it up to the cursor. */
@Immutable
data class MentionQuery(val start: Int, val word: String)

/** How a mention of a user is written in what is sent. */
object MentionCode {
    /** A mention as sent: `#(at, portrait, name)`. */
    val Pattern = Regex("""#\(at, ([^,()\n]+), ([^,()\n]+)\)""")

    /** [user]'s mention, or null when their name or portrait would break it. */
    fun of(user: User): String? {
        val name = user.displayName
        // Without the version some answers append, `?t=…`
        val portrait = user.portrait.substringBefore('?')
        if (portrait.isEmpty() || name.isEmpty() || name.any { it in Unsafe } || portrait.any { it in Unsafe }) return null
        return "#(at, $portrait, $name)"
    }

    private const val Unsafe = ",()\n"
}

/**
 * The `@` being typed before [cursor] in [text], if any: an `@` at the start or after something
 * that is not a letter or digit, so an address is not taken for one, followed by no space.
 */
internal fun mentionQuery(text: CharSequence, cursor: Int): MentionQuery? {
    if (cursor <= 0 || cursor > text.length) return null
    var index = cursor - 1
    while (index >= 0 && cursor - index <= MaxQueryLength) {
        val char = text[index]
        if (char == '@') {
            val before = text.getOrNull(index - 1)
            if (before != null && before.isLetterOrDigit()) return null
            return MentionQuery(index, text.substring(index + 1, cursor))
        }
        if (char.isWhitespace() || char == ')' || char == '#') return null
        index--
    }
    return null
}

private const val MaxQueryLength = 24

/** Shows each mention code in [text] as `@name`, coloured [color], to be deleted as a whole. */
internal fun spanMentions(text: Spannable, color: Int) {
    MentionCode.Pattern.findAll(text).forEach { match ->
        if (text.getSpans(match.range.first, match.range.last + 1, MentionSpan::class.java).isNotEmpty()) return@forEach
        text.setSpan(MentionSpan("@" + match.groupValues[2], color), match.range.first, match.range.last + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** A mention code drawn as its [label]. */
internal class MentionSpan(private val label: String, private val color: Int) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) paint.getFontMetricsInt(fm)
        return paint.measureText(label).toInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val previous = paint.color
        paint.color = color
        canvas.drawText(label, x, y.toFloat(), paint)
        paint.color = previous
    }
}
