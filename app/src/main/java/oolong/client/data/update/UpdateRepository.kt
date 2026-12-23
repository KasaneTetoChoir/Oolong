package oolong.client.data.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.Request
import oolong.client.BuildConfig
import oolong.client.arch.ApplicationScope
import oolong.client.arch.IoDispatcher
import oolong.client.data.settings.Setting
import oolong.client.data.settings.SettingKeys
import oolong.client.data.settings.Settings
import oolong.client.local.GatewayRelease
import oolong.client.local.ReleaseGatewayLatestUrl
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.days

/** Where releases are published: each channel's manifest under `update/`, the APKs under `apk/`. Crash reports go to `crash`. */
internal const val UpdateHost = "https://oolong.huanchengfly.top"

/** A release as a channel's manifest describes it. */
@Serializable
data class Release(
    val versionCode: Int,
    val versionName: String,
    val publishedAt: String,
    val url: String,
    val size: Long,
    val sha256: String,
    /**
     * What changed, by language and then by group (新增, 修复…) in the order shown. An item may be a
     * title and, after a line break, what it does for the reader.
     */
    val notes: Map<String, Map<String, List<String>>> = emptyMap(),
    /** Versions below this one no longer work, and may not skip this release. */
    val minSupported: Int = 0,
) {
    val isNewer: Boolean get() = versionCode > BuildConfig.VERSION_CODE
    val required: Boolean get() = BuildConfig.VERSION_CODE < minSupported

    /** The notes in the language the app is shown in, else Chinese. */
    fun notesFor(locale: Locale): Map<String, List<String>> = notes.notesFor(locale)
}

/** Release notes by language: those in [locale]'s language, else Chinese. */
fun Map<String, Map<String, List<String>>>.notesFor(locale: Locale): Map<String, List<String>> =
    this[locale.language] ?: this["zh"] ?: values.firstOrNull().orEmpty()

/**
 * Stable has releases only; beta has the alpha, beta and rc builds too, and always offers the newest
 * of everything, a release included.
 */
enum class UpdateChannel(val key: String) {
    Stable("stable"),
    Beta("beta"),
    ;

    companion object {
        /** A pre-release build (named 1.0.0-alpha.1 and the like) is on beta until the user says otherwise. */
        val default: UpdateChannel get() = if (InstalledIsPreRelease) Beta else Stable

        fun of(key: String): UpdateChannel = entries.firstOrNull { it.key == key } ?: default
    }
}

/** Whether the build installed is a pre-release, which stable releases may be older than. */
val InstalledIsPreRelease: Boolean = BuildConfig.VERSION_NAME.substringBefore('+').contains('-')

sealed interface UpdateCheck {
    data object Idle : UpdateCheck

    data object Checking : UpdateCheck

    data class Failed(val error: Throwable) : UpdateCheck

    /** The channel's [latest] release, which may be the one installed. */
    data class Done(val latest: Release) : UpdateCheck
}

sealed interface UpdateDownload {
    data object Idle : UpdateDownload

    data class Running(val release: Release, val progress: Float) : UpdateDownload

    data class Failed(val release: Release, val error: Throwable) : UpdateDownload

    /** Downloaded and checked: [file] is [release], signed as the app installed is. */
    data class Ready(val release: Release, val file: File) : UpdateDownload
}

/** Thrown when a downloaded package is not the release, or not signed as the app installed is. */
class UpdateVerificationException(message: String) : IOException(message)

/**
 * Checks the chosen channel for a newer release, downloads it and hands it to the system installer.
 * Downloads go on in the application's scope, so leaving the update page doesn't stop them.
 */
@Singleton
class UpdateRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: Settings,
    @IoDispatcher private val io: CoroutineDispatcher,
    @ApplicationScope private val scope: CoroutineScope,
) {
    // Its own client: the app's clients carry Tieba's cookies and parameters, which have no
    // business going to the release host; still shares the root ConnectionPool & Dispatcher
    private val client by lazy {
        oolong.client.data.identity.SharedOkHttp.client.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
    private val json = Json { ignoreUnknownKeys = true }

    private val _check = MutableStateFlow<UpdateCheck>(UpdateCheck.Idle)
    val check: StateFlow<UpdateCheck> = _check.asStateFlow()

    private val _download = MutableStateFlow<UpdateDownload>(UpdateDownload.Idle)
    val download: StateFlow<UpdateDownload> = _download.asStateFlow()

    private val _installing = MutableStateFlow(false)

    /** Whether an install session is on, from handing it over until it fails or replaces the app. */
    val installing: StateFlow<Boolean> = _installing.asStateFlow()

    private var checkJob: Job? = null

    /**
     * What changed in the version installed, from the release notes it was built with; empty when
     * none were written. Read on first use, where it is asked for: a few kilobytes in the APK, so
     * the update page can open with them already in place rather than growing them a frame later.
     */
    val installedNotes: Map<String, Map<String, List<String>>> by lazy {
        try {
            context.assets.open("release-notes.json").use { json.decodeFromString(it.readBytes().decodeToString()) }
        } catch (_: IOException) {
            emptyMap()
        }
    }
    private var downloadJob: Job? = null

    val autoCheck: Flow<Boolean> = settings.flow(SettingKeys.UpdateAutoCheck)
    val channel: Flow<UpdateChannel> = settings.flow(SettingKeys.UpdateChannel).map(UpdateChannel::of)

    /** A newer release the user hasn't skipped, for the About page's row and the launch hint. */
    val available: Flow<Release?> = combine(check, settings.flow(Skipped)) { check, skipped ->
        (check as? UpdateCheck.Done)?.latest
            ?.takeIf { it.isNewer && (it.required || it.versionCode != skipped) }
    }

    /** Whether the launch hint for [release] has been shown, which happens once per release. */
    suspend fun hinted(release: Release): Boolean = settings[Hinted] == release.versionCode

    suspend fun markHinted(release: Release) {
        settings[Hinted] = release.versionCode
    }

    suspend fun setAutoCheck(enabled: Boolean) {
        settings[SettingKeys.UpdateAutoCheck] = enabled
    }

    suspend fun setChannel(channel: UpdateChannel) {
        settings[SettingKeys.UpdateChannel] = channel.key
        checkNow()
    }

    suspend fun skip(release: Release) {
        settings[Skipped] = release.versionCode
    }

    /** Checks unless a check is running. */
    fun checkNow() {
        if (checkJob?.isActive == true) return
        checkJob = scope.launch {
            _check.value = UpdateCheck.Checking
            _check.value = try {
                UpdateCheck.Done(fetch(channel.first())).also {
                    settings[LastCheck] = System.currentTimeMillis()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UpdateCheck.Failed(e)
            }
        }
    }

    /** Checks if checking by itself is on and the last check was a day or more ago. */
    fun checkIfDue() {
        scope.launch {
            if (!autoCheck.first()) return@launch
            val last = settings[LastCheck]
            if (System.currentTimeMillis() - last >= 1.days.inWholeMilliseconds) checkNow()
        }
    }

    /** Fetches the latest release from release-gateway. */
    private suspend fun fetch(@Suppress("UNUSED_PARAMETER") channel: UpdateChannel): Release = withContext(io) {
        val request = Request.Builder()
            .url(ReleaseGatewayLatestUrl)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            json.decodeFromString<GatewayRelease>(response.body.string()).toRelease()
        }
    }

    /** Downloads [release], unless it is downloading or downloaded already. */
    fun download(release: Release) {
        val current = _download.value
        if (current is UpdateDownload.Running || (current is UpdateDownload.Ready && current.release == release)) return
        downloadJob?.cancel()
        downloadJob = scope.launch {
            _download.value = UpdateDownload.Running(release, 0f)
            _download.value = try {
                UpdateDownload.Ready(release, fetchApk(release))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UpdateDownload.Failed(release, e)
            }
        }
    }

    private suspend fun fetchApk(release: Release): File = withContext(io) {
        val dir = File(context.cacheDir, UpdateDir).apply { mkdirs() }
        // Only the release being fetched is kept
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "oolong-${release.versionName}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        val request = Request.Builder().url(release.url).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body
            val total = body.contentLength().takeIf { it > 0 } ?: release.size
            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var read = 0L
                    var shown = 0f
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        read += n
                        val progress = (read.toFloat() / total).coerceIn(0f, 1f)
                        if (progress - shown >= 0.005f) {
                            shown = progress
                            _download.value = UpdateDownload.Running(release, progress)
                        }
                    }
                }
            }
        }
        try {
            verify(file, release, digest.digest().toHex())
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        file
    }

    /** The package must be the release, the same app, and signed by the key the installed app is. */
    private fun verify(file: File, release: Release, sha256: String) {
        if (release.sha256.isNotBlank() && !sha256.equals(release.sha256, ignoreCase = true)) {
            throw UpdateVerificationException("checksum")
        }
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(file.path, SignatureFlags)
            ?: throw UpdateVerificationException("unreadable")
        if (archive.packageName != context.packageName) throw UpdateVerificationException("package")
        val installed = pm.getPackageInfo(context.packageName, SignatureFlags)
        val theirs = archive.signerDigests()
        if (theirs.isEmpty() || theirs.none { it in installed.signerDigests() }) {
            throw UpdateVerificationException("signature")
        }
    }

    /**
     * Installs [file] in a session. From Android 12 an app updating itself, once it is its own
     * installer, needs no confirmation; the first time, before Android 12, or without leave to
     * install apps, the system asks, which [UpdateInstallReceiver] passes on.
     */
    fun install(download: UpdateDownload.Ready) {
        if (_installing.value) return
        val file = download.file
        // The package lives in the cache, which the system or the user may have cleared since
        if (!file.exists()) {
            _download.value = UpdateDownload.Idle
            download(download.release)
            return
        }
        _installing.value = true
        scope.launch(io) {
            try {
                commit(file, download.release)
            } catch (e: IOException) {
                installEnded()
                _download.value = if (file.exists()) UpdateDownload.Failed(download.release, e) else UpdateDownload.Idle
            }
        }
    }

    /** Writes [file] into an install session and commits it; a session left half written is dropped. */
    private suspend fun commit(file: File, release: Release) {
        // For the notice once the app is replaced: this update is the app's own doing
        settings.save(PendingUpdate, release.versionName)
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) setRequestUpdateOwnership(true)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("oolong.apk", 0, file.length()).use { output ->
                    file.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val intent = Intent(context, UpdateInstallReceiver::class.java)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
            }
        } catch (e: IOException) {
            installer.abandonSession(id)
            throw e
        }
    }

    /**
     * Hands the downloaded package to the system's installer, for when the install session can't
     * ask the user itself. True when the installer opened; the app no longer hears how it went.
     */
    fun installWithSystem(): Boolean {
        val file = (_download.value as? UpdateDownload.Ready)?.file?.takeIf(File::exists) ?: return false
        val uri = FileProvider.getUriForFile(context, context.packageName + ".share.FileProvider", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (!context.tryStart(intent)) return false
        // The notice after the update still comes, from the package being replaced
        _installing.value = false
        return true
    }

    /** The install session ended without replacing the app: it failed or was turned down. */
    fun installEnded() {
        _installing.value = false
        settings.remove(PendingUpdate)
    }

    /** The version the app updated itself to, once, if this start follows an update it installed. */
    suspend fun takeUpdated(): String? {
        val version = settings[PendingUpdate] ?: return null
        settings.remove(PendingUpdate)
        return version
    }

    private fun PackageInfo.signerDigests(): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = signingInfo ?: return emptySet()
            if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
        } else {
            @Suppress("DEPRECATION")
            this.signatures
        }
        return signatures.orEmpty().map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex() }.toSet()
    }

    companion object {
        /** Under the cache, where the package being downloaded is kept. */
        const val UpdateDir = "update"

        @Suppress("DEPRECATION")
        private val SignatureFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }

        // What the checks keep track of, rather than settings the user makes

        /** The release the user skipped, -1 for none. */
        private val Skipped = Setting.int("update_skipped_version", -1)
        private val Hinted = Setting.int("update_hinted_version", -1)
        private val LastCheck = Setting.long("update_last_check", 0L)

        /** The version an install was started for, to tell on the next launch whether it went through. */
        private val PendingUpdate = Setting.optionalString("update_pending_version")
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

@EntryPoint
@InstallIn(SingletonComponent::class)
interface UpdateEntryPoint {
    fun updateRepository(): UpdateRepository
}

/** For the update receivers, which can't be injected. */
internal val Context.updateRepository: UpdateRepository
    get() = EntryPointAccessors.fromApplication(applicationContext, UpdateEntryPoint::class.java).updateRepository()
