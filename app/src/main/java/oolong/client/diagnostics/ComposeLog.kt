package oolong.client.diagnostics

import android.os.Process
import java.util.concurrent.TimeUnit

/**
 * What Compose logged of the exceptions it caught and went on from. A frame's work that throws is
 * caught by Compose, which logs it under [Tag] and carries on, and the crash that comes of what it
 * left half done says nothing of it. An app may read its own process's log, which this does.
 */
internal object ComposeLog {
    const val Tag = "ComposeInternal"

    /** Each entry: its time as the log has it, and its lines, the message and then the trace. */
    class Entry(val time: String, val lines: List<String>)

    /** The last [max] entries in this process's log, oldest first; empty when the log can't be read. */
    fun read(max: Int = Max): List<Entry> = runCatching {
        val process = ProcessBuilder(
            "logcat", "-d", "-v", "threadtime", "-t", "$Lines", "--pid", "${Process.myPid()}", "$Tag:E", "*:S",
        ).redirectErrorStream(true).start()
        var output = ""
        val reader = Thread { output = process.inputStream.bufferedReader().use { it.readText() } }.apply { start() }
        // Run while crashing: give up rather than hold up the crash
        if (!process.waitFor(Timeout, TimeUnit.MILLISECONDS)) process.destroy()
        reader.join(Timeout)
        parse(output).takeLast(max)
    }.getOrDefault(emptyList())

    /** The entries in [log], logcat's `threadtime` lines; one entry's lines share its time. */
    internal fun parse(log: String): List<Entry> {
        val entries = mutableListOf<Entry>()
        var time: String? = null
        var lines = mutableListOf<String>()
        log.lineSequence().forEach { line ->
            val match = Line.find(line) ?: return@forEach
            val (lineTime, text) = match.destructured
            if (lineTime != time) {
                time?.let { entries += Entry(it, lines) }
                time = lineTime
                lines = mutableListOf()
            }
            lines += text
        }
        time?.let { entries += Entry(it, lines) }
        return entries
    }

    // "12-07 15:04:05.123  1234  1234 E ComposeInternal: text"
    private val Line = Regex("""^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})\s+\d+\s+\d+\s+\w\s+$Tag\s*: ?(.*)$""")
    private const val Lines = 400
    private const val Max = 3
    private const val Timeout = 1_000L
}
