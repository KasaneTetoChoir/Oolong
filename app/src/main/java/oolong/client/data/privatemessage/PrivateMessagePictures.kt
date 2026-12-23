package oolong.client.data.privatemessage

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import oolong.client.media.image.downloadImage
import oolong.client.media.pictureName
import oolong.client.media.upload.ImageUploader
import oolong.client.media.upload.UploadPicture
import oolong.client.media.upload.preparePictureForUpload
import java.io.File
import java.util.UUID

/**
 * Private messages' pictures, each saved once as a file by its name, apart from the database:
 * their addresses expire and the server is not counted on to keep them. A picture is saved the
 * first time it is shown, and once cleared is saved again from its address while that still works.
 */
class PrivateMessagePictures(private val context: Context) {
    private val root get() = File(context.filesDir, Root)

    private fun dir(owner: Long) = File(File(root, owner.toString()), Pictures)

    /** Where the picture at [url] is or would be saved for account [owner]. */
    fun file(owner: Long, url: String): File = File(dir(owner), pictureName(url) ?: "u" + url.hashCode().toUInt().toString(16))

    /** The saved picture at [url], saving it first if it isn't yet; null when it can't be had. */
    suspend fun get(owner: Long, url: String): File? = withContext(Dispatchers.IO) {
        val file = file(owner, url)
        if (file.exists()) return@withContext file
        val bytes = context.downloadImage(url) ?: return@withContext null
        file.parentFile?.mkdirs()
        val partial = File(file.parentFile, file.name + ".part")
        partial.writeBytes(bytes)
        if (partial.renameTo(file)) file else null
    }

    /**
     * Makes the picture at [uri] ready to send, in a temporary file: read now, as the right to
     * read a picked one doesn't last.
     */
    suspend fun prepare(uri: Uri): UploadPicture = withContext(Dispatchers.IO) {
        val source = File.createTempFile("picked", ".tmp", context.cacheDir)
        val output = File.createTempFile("private", ".tmp", context.cacheDir)
        try {
            checkNotNull(context.contentResolver.openInputStream(uri)).use { input -> source.outputStream().use { input.copyTo(it) } }
            preparePictureForUpload(source, output, ImageUploader.IMAGE_MAX_SIZE.toLong(), ImageUploader.IMAGE_MAX_PIXELS)
        } catch (e: Throwable) {
            output.delete()
            throw e
        } finally {
            source.delete()
        }
    }

    /** Where the picture named [name] waits while account [owner] sends it. */
    fun waiting(owner: Long, name: String): File = File(File(File(root, owner.toString()), Waiting), name)

    /** Moves [picture] to where it waits to be sent, and gives the name it waits under. */
    suspend fun wait(owner: Long, picture: File): String = withContext(Dispatchers.IO) {
        val name = UUID.randomUUID().toString()
        val file = waiting(owner, name)
        file.parentFile?.mkdirs()
        if (!picture.renameTo(file)) {
            picture.copyTo(file)
            picture.delete()
        }
        name
    }

    /** Deletes account [owner]'s pictures that waited under [names]. */
    suspend fun deleteWaiting(owner: Long, names: Collection<String>) = withContext(Dispatchers.IO) {
        names.forEach { waiting(owner, it).delete() }
    }

    /** Deletes account [owner]'s saved pictures of [urls], other than those still in [kept]. */
    suspend fun delete(owner: Long, urls: Collection<String>, kept: Collection<String>) = withContext(Dispatchers.IO) {
        val keep = kept.map { file(owner, it).name }.toSet()
        urls.map { file(owner, it) }.filter { it.name !in keep }.forEach { it.delete() }
    }

    /** Every account's saved pictures, in bytes. */
    suspend fun bytes(): Long = withContext(Dispatchers.IO) {
        root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /** Deletes every saved picture; the messages stay, and their pictures are saved again when shown. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        root.listFiles().orEmpty().forEach { File(it, Pictures).deleteRecursively() }
    }

    /** Deletes account [owner]'s saved pictures, for an account removed from the device. */
    suspend fun deleteOwner(owner: Long) = withContext(Dispatchers.IO) {
        File(root, owner.toString()).deleteRecursively()
    }

    private companion object {
        const val Root = "messages"
        const val Pictures = "pictures"
        const val Waiting = "waiting"
    }
}
