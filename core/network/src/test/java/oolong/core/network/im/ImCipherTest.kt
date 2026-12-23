package oolong.core.network.im

import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ImCipherTest {
    @Test
    fun `pbkdf2 matches the published vectors`() {
        assertEquals(
            "ea6c014dc72d6f8ccd1ed92ace1d41f0d8de8957",
            pbkdf2HmacSha1("password".toByteArray(), "salt".toByteArray(), 2, 20).toByteString().hex(),
        )
        assertEquals(
            "3d2eec4fe41c849b80c8d83662c0e44a8b291a964cf2f07038",
            pbkdf2HmacSha1("passwordPASSWORDpassword".toByteArray(), "saltSALTsaltSALTsaltSALTsaltSALTsalt".toByteArray(), 4096, 25)
                .toByteString().hex(),
        )
    }

    @Test
    fun `encrypts with the key derived from the secret`() {
        val cipher = ImCipher(ByteArray(31) { (it + 1).toByte() })

        // AES-256-ECB under PBKDF2-HMAC-SHA1(secret, salt, 5, 32), computed independently
        assertEquals("24a0aac8b50262c8fda6ce52e91206c8".decodeHex(), cipher.encrypt("hello tieba im".toByteArray()).toByteString())
        assertEquals("hello tieba im", String(cipher.decrypt(cipher.encrypt("hello tieba im".toByteArray()))))
    }

    @Test
    fun `a new secret is random and seals to the key's size`() {
        val a = ImCipher()
        val b = ImCipher()

        assertEquals(31, a.secret.size)
        assertNotEquals(a.secret.toByteString(), b.secret.toByteString())
        assertEquals(256, a.sealedSecret().size)
    }
}
