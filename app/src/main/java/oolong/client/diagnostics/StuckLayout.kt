package oolong.client.diagnostics

import android.os.Build
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.runtime.collection.MutableVector
import androidx.compose.ui.Modifier

/**
 * Where a "layout state is not idle" crash happened. Compose throws it on a node an earlier
 * measure left behind, and its trace shows nothing of which node that was; this finds the nodes
 * in the app's windows that are not idle, by their measure policy and modifiers.
 *
 * Compose's own classes are read by field names that proguard-rules.pro keeps. Class names come
 * out as the build has them, one per `Layout class:` line, for the crash server to retrace.
 */
internal object StuckLayout {
    /** The nodes left mid-measure or mid-layout when [error] is that crash, or null; [stuck] tells by a node's state. */
    fun describe(error: Throwable, stuck: (Any) -> Boolean = { it.toString() != "Idle" }): String? {
        if (error.message?.contains("not idle") != true) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Looper.myLooper() != Looper.getMainLooper()) return null
        return runCatching {
            val found = mutableListOf<String>()
            WindowInspector.getGlobalWindowViews().forEach { view -> composeViews(view) { root -> walk(root, 0, emptyList(), stuck, found) } }
            buildString {
                appendLine("Layout nodes not idle: ${found.size}")
                found.take(MaxNodes).forEach(::append)
            }
        }.getOrElse { "Layout nodes not idle: unreadable (${it.javaClass.name})\n" }
    }

    private fun composeViews(view: View, onRoot: (Any) -> Unit) {
        // AndroidComposeView, whose name the build may change; its root node comes by an interface's method
        val root = runCatching { view.javaClass.getMethod("getRoot").invoke(view) }.getOrNull()
        if (root != null && root.javaClass.findField("layoutDelegate") != null) onRoot(root)
        if (view is ViewGroup) for (i in 0 until view.childCount) composeViews(view.getChildAt(i), onRoot)
    }

    private fun walk(node: Any, depth: Int, path: List<Any>, stuck: (Any) -> Boolean, found: MutableList<String>) {
        if (found.size >= MaxNodes) return
        val delegate = node.read("layoutDelegate")
        val state = delegate?.read("layoutState")
        if (state != null && stuck(state)) found += describeNode(node, depth, state, path)
        val vector = node.read("_foldedChildren")?.read("vector") as? MutableVector<*> ?: return
        val inner = (path + node).takeLast(Ancestors)
        for (i in 0 until vector.size) vector[i]?.let { walk(it, depth + 1, inner, stuck, found) }
    }

    private fun describeNode(node: Any, depth: Int, state: Any, path: List<Any>) = buildString {
        val ordinal = (state as? Enum<*>)?.ordinal
        appendLine("  depth $depth: $state${ordinal?.let { " ($it)" }.orEmpty()}")
        appendClasses(node, "    ")
        path.asReversed().forEachIndexed { i, ancestor ->
            appendLine("    ${i + 1} up:")
            appendClasses(ancestor, "      ")
        }
    }

    private fun StringBuilder.appendClasses(node: Any, indent: String) {
        node.read("measurePolicy")?.let { appendLine("${indent}Layout class: ${it.javaClass.name} policy") }
        val modifier = node.read("_modifier") as? Modifier ?: return
        val elements = modifier.foldIn(mutableListOf<String>()) { list, element -> list.apply { add(element.javaClass.name) } }
        elements.take(MaxElements).forEach { appendLine("${indent}Layout class: $it") }
    }

    private fun Any.read(field: String): Any? = javaClass.findField(field)?.get(this)

    private fun Class<*>.findField(name: String): java.lang.reflect.Field? {
        var type: Class<*>? = this
        while (type != null) {
            val current = type
            runCatching { current.getDeclaredField(name) }.getOrNull()?.let { return it.apply { isAccessible = true } }
            type = current.superclass
        }
        return null
    }

    private const val MaxNodes = 4
    private const val MaxElements = 16
    private const val Ancestors = 3
}
