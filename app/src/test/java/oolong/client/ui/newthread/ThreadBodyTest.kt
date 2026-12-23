package oolong.client.ui.newthread

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ThreadBodyTest {
    private fun body(text: String, vararg uris: String) = ThreadBody().withText(0, text).addToGrid(uris.toList())

    private fun ThreadBody.texts() = blocks.map { (it as? BodyBlock.Text)?.text ?: "[${(it as BodyBlock.Picture).picture.uri}]" }

    private val codes = mapOf(1L to "#(pic,1,1,1)", 2L to "#(pic,2,1,1)", 3L to "#(pic,3,1,1)")

    @Test
    fun `pictures go after the text by default`() {
        val body = body("第一段\n第二段", "a", "b")

        assertEquals(2, body.pictureCount)
        assertEquals("第一段\n第二段\n#(pic,1,1,1)\n#(pic,2,1,1)", body.content(codes))
    }

    @Test
    fun `placing a picture mid-paragraph splits the text there`() {
        val (placed, cursor) = body("上半段下半段", "a").place(pictureId = 1, blockId = 0, offset = 3)!!

        assertEquals(listOf("上半段", "[a]", "下半段"), placed.texts())
        assertEquals(placed.blocks[2].id, cursor.blockId)
        assertEquals(0, cursor.offset)
        assertEquals("上半段\n#(pic,1,1,1)\n下半段", placed.content(codes))
        assertEquals(0, placed.grid.size)
    }

    @Test
    fun `the line break at a split becomes the picture's place`() {
        val (placed, _) = body("第一段\n第二段", "a").place(1, 0, offset = 4)!!

        assertEquals(listOf("第一段", "[a]", "第二段"), placed.texts())
    }

    @Test
    fun `placed pictures keep their places and the grid follows the text`() {
        val (placed, _) = body("甲乙", "a", "b", "c").place(2, 0, 1)!!

        assertEquals("甲\n#(pic,2,1,1)\n乙\n#(pic,1,1,1)\n#(pic,3,1,1)", placed.content(codes))
        assertEquals(listOf(2L, 1L, 3L), placed.pictures.map { it.id })
    }

    @Test
    fun `moving a picture back joins its two sides and puts it last in the grid`() {
        val (placed, _) = body("上下", "a", "b").place(1, 0, 1)!!

        val (back, cursor) = placed.moveToEnd(1)!!

        assertEquals(listOf("上\n下"), back.texts())
        assertEquals(listOf(2L, 1L), back.grid.map { it.id })
        assertEquals(BodyCursor(0, 2), cursor)
    }

    @Test
    fun `a picture at an edge joins without an extra line`() {
        val (placed, _) = body("全文", "a").place(1, 0, 2)!!

        assertEquals(listOf("全文"), placed.moveToEnd(1)!!.first.texts())
    }

    @Test
    fun `the first backspace after a picture picks it and the second moves it back`() {
        val (placed, cursor) = body("上下", "a").place(1, 0, 1)!!

        val (picked, none) = placed.backspaceAtStart(cursor.blockId)
        assertEquals(1L, picked.selected)
        assertNull(none)
        assertEquals(3, picked.blocks.size)

        val (back, to) = picked.backspaceAtStart(cursor.blockId)
        assertEquals(listOf("上\n下"), back.texts())
        assertEquals(listOf(1L), back.grid.map { it.id })
        assertEquals(BodyCursor(0, 2), to)
        assertNull(back.selected)
    }

    @Test
    fun `typing after picking a picture lets it go`() {
        val (placed, cursor) = body("上下", "a").place(1, 0, 1)!!
        val picked = placed.backspaceAtStart(cursor.blockId).first

        assertNull(picked.withText(cursor.blockId, "下了").selected)
    }

    @Test
    fun `a backspace with no picture before does nothing`() {
        val body = body("文字")

        assertEquals(body, body.backspaceAtStart(0).first)
    }

    @Test
    fun `a placed picture can be placed again elsewhere`() {
        val (first, cursor) = body("一二三", "a").place(1, 0, 1)!!
        // Into the text that came after it, which joins the text before when it leaves
        val (moved, _) = first.place(1, cursor.blockId, 1)!!

        assertEquals(listOf("一\n二", "[a]", "三"), moved.texts())
    }

    @Test
    fun `removing a placed picture joins the text`() {
        val (placed, _) = body("上下", "a").place(1, 0, 1)!!

        val removed = placed.remove(1)

        assertEquals(listOf("上\n下"), removed.texts())
        assertEquals(0, removed.pictureCount)
    }

    @Test
    fun `an edit keeps the picture where it is`() {
        val (placed, _) = body("上下", "a", "b").place(1, 0, 1)!!

        val edited = placed.replace(1, "a2").replace(2, "b2")

        assertEquals(listOf("上", "[a2]", "下"), edited.texts())
        assertEquals("b2", edited.grid.single().uri)
    }
}
