package oolong.client.diagnostics

import android.os.SystemClock
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.Constraints
import java.io.PrintWriter
import java.io.StringWriter

/**
 * The last exceptions thrown while measuring a list. A measure that throws leaves its node not
 * idle, and when nothing reports the exception, as when the frame that ran it was cancelled, a
 * later "layout state is not idle" crash is all that shows; this keeps what came before it, to go
 * with that crash's record. An exception still goes on as it would.
 */
internal object MeasureFailures {
    private class Failure(val time: Long, val error: Throwable)

    private val failures = ArrayDeque<Failure>()

    fun record(error: Throwable): Unit = synchronized(this) {
        // Lookahead and the measure after it, or lists inside lists, pass one exception on
        if (failures.any { it.error === error }) return
        failures.addLast(Failure(SystemClock.uptimeMillis(), error))
        while (failures.size > Max) failures.removeFirst()
    }

    /**
     * The failures kept, newest first, then the exceptions Compose [logged], as a note after a
     * crash's trace: a `Measure failures before this:` line, then each one's age or log time and
     * its trace, indented. Null when there are none.
     */
    fun describe(logged: List<ComposeLog.Entry> = emptyList(), now: Long = SystemClock.uptimeMillis()): String? = synchronized(this) {
        if (failures.isEmpty() && logged.isEmpty()) return null
        buildString {
            appendLine("$NoteStart ${failures.size + logged.size}")
            failures.asReversed().forEach { failure ->
                appendLine("  ${now - failure.time} ms before:")
                val trace = StringWriter().also { failure.error.printStackTrace(PrintWriter(it)) }.toString()
                trace.lines().take(MaxLines).filter { it.isNotEmpty() }.forEach { appendLine("    $it") }
            }
            logged.asReversed().forEach { entry ->
                appendLine("  logged by Compose at ${entry.time}:")
                entry.lines.take(MaxLines).filter { it.isNotEmpty() }.forEach { appendLine("    $it") }
            }
        }
    }

    internal fun clear() = synchronized(this) { failures.clear() }

    /** The line a note of these starts with; the crash server reads what follows as a note, not as the crash. */
    const val NoteStart = "Measure failures before this:"

    private const val Max = 3
    private const val MaxLines = 60
}

/** Keeps an exception thrown while measuring what this modifies in [MeasureFailures], and lets it go on. */
internal fun Modifier.recordMeasureFailures(): Modifier = this then RecordMeasureFailuresElement

private data object RecordMeasureFailuresElement : ModifierNodeElement<RecordMeasureFailuresNode>() {
    override fun create() = RecordMeasureFailuresNode()

    override fun update(node: RecordMeasureFailuresNode) = Unit
}

private class RecordMeasureFailuresNode :
    Modifier.Node(),
    LayoutModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = try {
            measurable.measure(constraints)
        } catch (error: Throwable) {
            MeasureFailures.record(error)
            throw error
        }
        return layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    // Straight through, as if this weren't here
    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) = measurable.minIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) = measurable.maxIntrinsicWidth(height)

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) = measurable.minIntrinsicHeight(width)

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) = measurable.maxIntrinsicHeight(width)
}
