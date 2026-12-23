package oolong.core.network.im

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImPictureTest {
    @Test
    fun `reads a picture message's addresses and size`() {
        val content = """[{"bsize":"640,480","big_src":"http:\/\/p\/big.jpg?tbpicau=x","type":"3","src":"http:\/\/p\/small.jpg"}]"""

        assertEquals(ImPicture("http://p/big.jpg?tbpicau=x", "http://p/small.jpg", 640, 480), ImPicture.parse(content))
    }

    @Test
    fun `a picture with only one address uses it for both`() {
        assertEquals(ImPicture("http://p/a.jpg", "http://p/a.jpg", 0, 0), ImPicture.parse("""[{"src":"http://p/a.jpg"}]"""))
    }

    @Test
    fun `what a sent picture holds reads back as that picture`() {
        val content = ImPicture.content(id = 5, url = "http://p/b.jpg", width = 675, height = 900)

        assertEquals("""[{"bsize":"480,640","big_src":"http://p/b.jpg","type":"3","src":"http://p/b.jpg","picId":5,"big_size":"675,900"}]""", content)
        assertEquals(ImPicture("http://p/b.jpg", "http://p/b.jpg", 480, 640), ImPicture.parse(content))
    }

    @Test
    fun `no address or no JSON is no picture`() {
        assertNull(ImPicture.parse("""[{"bsize":"1,1"}]"""))
        assertNull(ImPicture.parse("hi"))
    }
}
