package oolong.client.ui.newthread

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** A picture picked for the thread; [id] tells copies of one file apart and survives edits. */
@Immutable
data class BodyPicture(val id: Long, val uri: String)

/** A piece of the body: text, or a picture placed among it. */
@Immutable
sealed interface BodyBlock {
    val id: Long

    @Immutable
    data class Text(override val id: Long, val text: String) : BodyBlock

    @Immutable
    data class Picture(override val id: Long, val picture: BodyPicture) : BodyBlock
}

/** Where the cursor goes after a change: a text block and an offset in it. */
data class BodyCursor(val blockId: Long, val offset: Int)

/**
 * What the thread says: text with some pictures placed in it, and the rest of the pictures after
 * it, in [grid], as most threads have them. Text and pictures alternate in [blocks], which starts
 * and ends with text (empty where nothing was written), so there is always text to type before
 * and after a picture. [selected] is the placed picture a backspace has picked, about to go back
 * to the grid.
 */
@Immutable
data class ThreadBody(
    val blocks: ImmutableList<BodyBlock> = persistentListOf(BodyBlock.Text(0, "")),
    val grid: ImmutableList<BodyPicture> = persistentListOf(),
    val selected: Long? = null,
    /** The next id to hand out, for blocks and pictures alike. */
    val nextId: Long = 1,
) {
    val pictureCount: Int get() = grid.size + blocks.count { it is BodyBlock.Picture }

    /** Whether there is anything worth sending: text, or a picture. */
    val hasContent: Boolean get() = pictureCount > 0 || blocks.any { it is BodyBlock.Text && it.text.isNotBlank() }

    /** Every picture, placed ones in their order first, then the grid's: the order they are uploaded in. */
    val pictures: List<BodyPicture>
        get() = blocks.mapNotNull { (it as? BodyBlock.Picture)?.picture } + grid

    /** The text of block [blockId], as typed. */
    fun withText(blockId: Long, text: String): ThreadBody {
        val block = blocks.firstOrNull { it.id == blockId } as? BodyBlock.Text ?: return this
        if (block.text == text) return this
        return copy(blocks = blocks.map { if (it.id == blockId) block.copy(text = text) else it }.toImmutableList(), selected = null)
    }

    /** Pictures [uris] added at the end of the grid. */
    fun addToGrid(uris: List<String>): ThreadBody {
        var id = nextId
        val added = uris.map { BodyPicture(id++, it) }
        return copy(grid = (grid + added).toImmutableList(), nextId = id)
    }

    /** The picture [pictureId], wherever it is, now showing [uri], as after an edit. */
    fun replace(pictureId: Long, uri: String): ThreadBody = copy(
        grid = grid.map { if (it.id == pictureId) it.copy(uri = uri) else it }.toImmutableList(),
        blocks = blocks.map {
            if (it is BodyBlock.Picture && it.picture.id == pictureId) it.copy(picture = it.picture.copy(uri = uri)) else it
        }.toImmutableList(),
    )

    /** The picture [pictureId] gone, from the grid or from the text, whose two sides then join. */
    fun remove(pictureId: Long): ThreadBody {
        if (grid.any { it.id == pictureId }) return copy(grid = grid.filter { it.id != pictureId }.toImmutableList(), selected = null)
        return takeOut(pictureId)?.body ?: this
    }

    /**
     * The picture [pictureId] placed in text block [blockId] at [offset], which splits it there:
     * the text before stays, the text after goes after the picture. A line break at the split is
     * the paragraph break the picture now stands for, so it is not kept on either side. The
     * picture may come from the grid or from elsewhere in the text; [blockId] and [offset] are
     * as the body is now, before it moves.
     *
     * @return the body, and where the cursor goes: the start of the text after the picture
     */
    fun place(pictureId: Long, blockId: Long, offset: Int): Pair<ThreadBody, BodyCursor>? {
        var target = blockId
        var at = offset
        val (from, picture) = when {
            grid.any { it.id == pictureId } ->
                copy(grid = grid.filter { it.id != pictureId }.toImmutableList()) to grid.first { it.id == pictureId }
            else -> {
                val out = takeOut(pictureId) ?: return null
                // Into the block that took in the text after the picture, which shifts it along
                if (target == out.joinedFrom) {
                    target = out.joinedInto
                    at += out.shift
                }
                out.body to out.picture
            }
        }
        val index = from.blocks.indexOfFirst { it.id == target }
        val text = from.blocks.getOrNull(index) as? BodyBlock.Text ?: return null
        at = at.coerceIn(0, text.text.length)
        val before = text.text.substring(0, at).removeSuffix("\n")
        val after = text.text.substring(at).removePrefix("\n")
        var id = from.nextId
        val pictureBlock = BodyBlock.Picture(id++, picture)
        val afterBlock = BodyBlock.Text(id++, after)
        val blocks = from.blocks.toMutableList().apply {
            set(index, text.copy(text = before))
            add(index + 1, pictureBlock)
            add(index + 2, afterBlock)
        }
        return from.copy(blocks = blocks.toImmutableList(), selected = null, nextId = id) to BodyCursor(afterBlock.id, 0)
    }

    /**
     * The placed picture [pictureId] back at the end of the grid, its two sides joined again.
     *
     * @return the body, and where the cursor goes: where the two sides met
     */
    fun moveToEnd(pictureId: Long): Pair<ThreadBody, BodyCursor>? {
        val out = takeOut(pictureId) ?: return null
        return out.body.copy(grid = (out.body.grid + out.picture).toImmutableList()) to BodyCursor(out.joinedInto, out.shift)
    }

    /**
     * A backspace at the very start of text block [blockId]: with a picture before it, the first
     * picks the picture and the second moves it back to the grid; otherwise nothing.
     *
     * @return the body, and where the cursor goes when it moves
     */
    fun backspaceAtStart(blockId: Long): Pair<ThreadBody, BodyCursor?> {
        val index = blocks.indexOfFirst { it.id == blockId }
        val before = blocks.getOrNull(index - 1) as? BodyBlock.Picture ?: return this to null
        if (selected != before.picture.id) return copy(selected = before.picture.id) to null
        return moveToEnd(before.picture.id) ?: (this to null)
    }

    fun select(pictureId: Long?): ThreadBody = if (selected == pictureId) this else copy(selected = pictureId)

    /**
     * The content as it is sent: each text block as written, each placed picture as its code on a
     * line of its own where it stands, then the grid's pictures, as [codes] gives them by picture.
     */
    fun content(codes: Map<Long, String>): String {
        val parts = blocks.map { block ->
            when (block) {
                is BodyBlock.Text -> block.text.trim('\n', ' ')
                is BodyBlock.Picture -> codes[block.picture.id].orEmpty()
            }
        } + grid.map { codes[it.id].orEmpty() }
        return parts.filter { it.isNotBlank() }.joinToString("\n")
    }

    /** A placed picture taken out: the body without it, and how its two sides were joined. */
    private class TakenOut(
        val body: ThreadBody,
        val picture: BodyPicture,
        /** The block after the picture, whose text went into [joinedInto]… */
        val joinedFrom: Long,
        val joinedInto: Long,
        /** …starting this far in. */
        val shift: Int,
    )

    /**
     * The placed picture [pictureId] taken out of the text, which joins its two sides with a line
     * break between them when both have text.
     */
    private fun takeOut(pictureId: Long): TakenOut? {
        val index = blocks.indexOfFirst { it is BodyBlock.Picture && it.picture.id == pictureId }
        if (index < 0) return null
        val picture = (blocks[index] as BodyBlock.Picture).picture
        val before = blocks[index - 1] as BodyBlock.Text
        val after = blocks[index + 1] as BodyBlock.Text
        val separator = if (before.text.isNotEmpty() && after.text.isNotEmpty()) "\n" else ""
        val list = blocks.toMutableList().apply {
            set(index - 1, before.copy(text = before.text + separator + after.text))
            removeAt(index + 1)
            removeAt(index)
        }
        return TakenOut(copy(blocks = list.toImmutableList(), selected = null), picture, after.id, before.id, before.text.length + separator.length)
    }
}
