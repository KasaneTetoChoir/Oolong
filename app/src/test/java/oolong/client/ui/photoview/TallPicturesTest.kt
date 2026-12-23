package oolong.client.ui.photoview

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TallPicturesTest {
    private val tall = TallPictures(Density(3f))
    private val phone = Size(1080f, 2400f)

    @Test
    fun `one screenshot shows whole and a few joined are read down`() {
        assertFalse(tall.readsDown(phone, 2.22f))
        assertFalse(tall.readsDown(phone, 3f))
        assertTrue(tall.readsDown(phone, 4.4f))
        assertTrue(tall.readsDown(phone, 20f))
    }

    @Test
    fun `wide and unknown shapes show whole`() {
        assertFalse(tall.readsDown(phone, 0f))
        assertFalse(tall.readsDown(phone, 0.1f))
    }

    @Test
    fun `a low window does not read a photo or a screenshot down`() {
        val sideways = Size(2400f, 1080f)
        assertFalse(tall.readsDown(sideways, 16f / 9))
        assertFalse(tall.readsDown(sideways, 2.22f))
        assertTrue(tall.readsDown(sideways, 4.4f))
    }

    @Test
    fun `a wide window judges by a phone's width`() {
        val tablet = Size(1920f, 2400f)
        assertFalse(tall.readsDown(tablet, 2.6f))
        assertTrue(tall.readsDown(tablet, 4.4f))
    }

    @Test
    fun `a crop shows from the share it is given`() {
        val rect = Rect(0f, 0f, 100f, 200f)
        assertEquals(-1f, cropBias(rect, aspect = 4f, share = 0f))
        assertEquals(0f, cropBias(rect, aspect = 4f, share = 0.25f))
        assertEquals(1f, cropBias(rect, aspect = 4f, share = 0.5f))
        assertEquals(0f, cropBias(rect, aspect = 1f, share = 0.5f))
    }
}
