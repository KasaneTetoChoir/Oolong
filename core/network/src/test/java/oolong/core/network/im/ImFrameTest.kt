package oolong.core.network.im

import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ImFrameTest {
    private val payload = "payload".repeat(20).toByteArray()

    @Test
    fun `a plain frame is a flag, the command and the request id, then the payload`() {
        val bytes = ImFrame.encode(ImFrame(cmd = 1001, requestId = 7, payload = byteArrayOf(1, 2)), cipher = null)

        assertEquals("08000003e9000000070102", bytes.toByteString().hex())
    }

    @Test
    fun `compressed and encrypted frames come back as they were`() {
        val cipher = ImCipher()
        val bytes = ImFrame.encode(ImFrame(202003, 42, payload), cipher, compress = true)

        assertEquals(0xc8, bytes[0].toInt() and 0xff)
        val frame = ImFrame.decode(bytes, cipher)
        assertEquals(202003, frame.cmd)
        assertEquals(42, frame.requestId)
        assertEquals(payload.toByteString(), frame.payload.toByteString())
    }

    @Test
    fun `an encrypted frame needs the cipher`() {
        val bytes = ImFrame.encode(ImFrame(202003, 1, payload), ImCipher())

        assertFailsWith<IllegalStateException> { ImFrame.decode(bytes, cipher = null) }
    }
}
