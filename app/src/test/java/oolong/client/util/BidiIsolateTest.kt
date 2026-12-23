package oolong.client.util

import org.junit.Assert.assertEquals
import org.junit.Test

class BidiIsolateTest {
    @Test
    fun keepsANameThatTurnsTextAroundToItself() {
        val name = "噗～\u202E\u202E♡~鱼杂\u202D\u202D"
        assertEquals("\u2068$name\u2069", name.bidiIsolated())
    }

    @Test
    fun leavesOtherTextAsItIs() {
        assertEquals("回复 楼主 :好吧", "回复 楼主 :好吧".bidiIsolated())
    }
}
