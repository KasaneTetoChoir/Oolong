package oolong.client.local

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GatewayUpdateTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `toRelease maps gateway payload and filters blank changelog lines`() {
        val raw = """
            {
              "repo": "KasaneTetoChoir/Oolong",
              "tagName": "v1.0.0-beta.5-dehydrated.1",
              "versionName": "1.0.0-beta.5-dehydrated.1",
              "versionCode": 10234,
              "publishedAt": "2026-11-27T12:00:00Z",
              "isPrerelease": false,
              "downloadUrl": "https://example.com/app.apk",
              "changelog": "First change\n\n  Second change  \n   "
            }
        """.trimIndent()

        val release = json.decodeFromString<GatewayRelease>(raw).toRelease()

        assertEquals(10234, release.versionCode)
        assertEquals("1.0.0-beta.5-dehydrated.1", release.versionName)
        assertEquals("2026-11-27T12:00:00Z", release.publishedAt)
        assertEquals("https://example.com/app.apk", release.url)
        assertEquals(0L, release.size)
        assertEquals("", release.sha256)
        assertEquals(
            mapOf("zh" to mapOf("更新内容" to listOf("First change", "Second change"))),
            release.notes,
        )
    }

    @Test
    fun `toRelease produces empty notes when changelog is blank`() {
        val release = GatewayRelease(
            versionName = "1.0.0-dehydrated.1",
            versionCode = 10001,
            downloadUrl = "https://example.com/app.apk",
            changelog = "   \n\n  ",
        ).toRelease()

        assertTrue(release.notes.isEmpty())
    }
}
