package oolong.core.network.im

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** One message on the connection: a command, the request it answers, and its protobuf bytes. */
internal class ImFrame(val cmd: Int, val requestId: Int, val payload: ByteArray) {
    companion object {
        private const val Base = 0x08
        private const val Compressed = 0x40
        private const val Encrypted = 0x80
        private const val HeaderLength = 9

        /** The frame's bytes: a flag byte, the command and request id big-endian, then the payload. */
        fun encode(frame: ImFrame, cipher: ImCipher?, compress: Boolean = false): ByteArray {
            var flag = Base
            var data = frame.payload
            if (compress) {
                flag = flag or Compressed
                data = gzip(data)
            }
            if (cipher != null) {
                flag = flag or Encrypted
                data = cipher.encrypt(data)
            }
            return ByteBuffer.allocate(HeaderLength + data.size)
                .put(flag.toByte())
                .putInt(frame.cmd)
                .putInt(frame.requestId)
                .put(data)
                .array()
        }

        fun decode(bytes: ByteArray, cipher: ImCipher?): ImFrame {
            require(bytes.size >= HeaderLength) { "Frame of ${bytes.size} bytes" }
            val buffer = ByteBuffer.wrap(bytes)
            val flag = buffer.get().toInt() and 0xff
            val cmd = buffer.getInt()
            val requestId = buffer.getInt()
            var data = bytes.copyOfRange(HeaderLength, bytes.size)
            if (flag and Encrypted != 0) data = checkNotNull(cipher) { "Encrypted frame before the handshake" }.decrypt(data)
            if (flag and Compressed != 0) data = GZIPInputStream(data.inputStream()).use { it.readBytes() }
            return ImFrame(cmd, requestId, data)
        }

        private fun gzip(data: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            GZIPOutputStream(out).use { it.write(data) }
            return out.toByteArray()
        }
    }
}
