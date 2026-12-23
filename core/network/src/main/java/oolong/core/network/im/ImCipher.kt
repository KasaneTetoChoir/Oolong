package oolong.core.network.im

import okio.ByteString.Companion.decodeBase64
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The encryption of one connection's frames: AES in ECB mode with PKCS#7 padding, under a key
 * derived from a random [secret] that the handshake hands the server sealed with its public key.
 */
internal class ImCipher(val secret: ByteArray = newSecret()) {
    private val key = SecretKeySpec(pbkdf2HmacSha1(secret, Salt, Iterations, KeyLength), "AES")

    fun encrypt(data: ByteArray): ByteArray = cipher(Cipher.ENCRYPT_MODE).doFinal(data)

    fun decrypt(data: ByteArray): ByteArray = cipher(Cipher.DECRYPT_MODE).doFinal(data)

    /** [secret] encrypted with the server's public key, as the handshake sends it. */
    fun sealedSecret(): ByteArray {
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(checkNotNull(ServerPublicKey.decodeBase64()).toByteArray()))
        return Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.ENCRYPT_MODE, publicKey) }.doFinal(secret)
    }

    private fun cipher(mode: Int) = Cipher.getInstance("AES/ECB/PKCS5Padding").apply { init(mode, key) }

    companion object {
        private const val SecretLength = 31
        private const val Iterations = 5
        private const val KeyLength = 32
        private val Salt = byteArrayOf(0xa4.toByte(), 0x0b, 0xc8.toByte(), 0x34, 0xd6.toByte(), 0x95.toByte(), 0xf3.toByte(), 0x13)

        private const val ServerPublicKey =
            "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAwQpwBZxXJV/JVRF/uNfyMSdu7YWwRNLM8+2xbniGp2iIQHOikPpTYQjlQgMi1uvq1kZp" +
                "J32rHo3hkwjy2l0lFwr3u4Hk2Wk7vnsqYQjAlYlK0TCzjpmiI+OiPOUNVtbWHQiLiVqFtzvpvi4AU7C1iKGvc/4IS45WjHxeScHhnZZ7njS4S1Ug" +
                "NP/GflRIbzgbBhyZ9kEW5/OO5YfG1fy6r4KSlDJw4o/mw5XhftyIpL+5ZBVBC6E1EIiP/dd9AbK62VV1PByfPMHMixpxI3GM2qwcmFsXcCcgvUXJ" +
                "Ba9k6zP8dDQ3csCM2QNT+CQAOxthjtp/TFWaD7MzOdsIYb3THwIDAQAB"

        fun newSecret(): ByteArray = ByteArray(SecretLength).also { SecureRandom().nextBytes(it) }
    }
}

/**
 * PBKDF2 with HMAC-SHA1 over a password of raw bytes, which the platform's key factories take
 * only as characters.
 */
internal fun pbkdf2HmacSha1(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray {
    val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(password, "HmacSHA1")) }
    val out = ByteArray(length)
    var block = 1
    var offset = 0
    while (offset < length) {
        mac.update(salt)
        mac.update(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
        var u = mac.doFinal()
        val t = u.copyOf()
        repeat(iterations - 1) {
            u = mac.doFinal(u)
            for (i in t.indices) t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
        }
        val n = minOf(t.size, length - offset)
        System.arraycopy(t, 0, out, offset, n)
        offset += n
        block++
    }
    return out
}
