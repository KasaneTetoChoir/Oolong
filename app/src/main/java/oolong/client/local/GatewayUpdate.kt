package oolong.client.local

import kotlinx.serialization.Serializable
import oolong.client.data.update.Release

/** Release gateway endpoint for Oolong Dehydrated self-update. */
internal const val ReleaseGatewayLatestUrl =
    "https://kasane-release-gateway.von-412.workers.dev/app/Oolong/latest"

/** Payload returned by `release-gateway` `/app/Oolong/latest`. */
@Serializable
data class GatewayRelease(
    val repo: String = "",
    val tagName: String = "",
    val versionName: String,
    val versionCode: Int,
    val publishedAt: String = "",
    val isPrerelease: Boolean = false,
    val downloadUrl: String,
    val changelog: String = "",
) {
    fun toRelease(): Release {
        val lines = changelog.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val notes = if (lines.isNotEmpty()) {
            mapOf("zh" to mapOf("更新内容" to lines))
        } else {
            emptyMap()
        }
        return Release(
            versionCode = versionCode,
            versionName = versionName,
            publishedAt = publishedAt,
            url = downloadUrl,
            size = 0L,
            sha256 = "",
            notes = notes,
        )
    }
}
