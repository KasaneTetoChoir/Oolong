package oolong.client.ui.thread

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.collections.immutable.persistentListOf
import oolong.client.media.ImageUtil
import oolong.client.model.PostContent
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SavePicturesItemTest {
    private val context = mockk<Context>()

    private fun image(id: String, sticker: Boolean = false) = PostContent.Image(
        id = id, urls = persistentListOf(), originUrl = id, width = 1, height = 1,
        showOriginButton = false, originSize = 0, sticker = sticker,
    )

    @AfterTest
    fun tearDown() = unmockkObject(ImageUtil)

    @Test
    fun `several pictures are saved at once in order, without stickers`() {
        mockkObject(ImageUtil)
        every { ImageUtil.downloadAll(any(), any()) } returns Unit
        val item = assertNotNull(savePicturesItem(context, "", listOf(image("a"), image("s", sticker = true), image("b"))))
        item.onClick()
        verify { ImageUtil.downloadAll(context, listOf("a", "b")) }
    }

    @Test
    fun `one picture alone has no such item`() {
        assertNull(savePicturesItem(context, "", listOf(image("a"), image("s", sticker = true))))
    }
}
