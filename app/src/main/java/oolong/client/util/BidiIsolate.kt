package oolong.client.util

/**
 * [this] kept to itself when it holds characters that turn text around, as some users put in
 * their names: inside an isolate, which ends what they turn at its end, so the text after it reads
 * as it was written. Text without them is returned as it is.
 */
fun String.bidiIsolated(): String = if (any { it.isBidiControl() }) "$FirstStrongIsolate$this$PopIsolate" else this

// Embeddings and overrides, U+202A to U+202E, and isolates, U+2066 to U+2069
private fun Char.isBidiControl() = code in 0x202A..0x202E || code in 0x2066..0x2069

private val FirstStrongIsolate = Char(0x2068)
private val PopIsolate = Char(0x2069)
