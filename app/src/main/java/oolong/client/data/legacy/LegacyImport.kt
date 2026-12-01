package oolong.client.data.legacy

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import oolong.client.BuildConfig
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

/**
 * Bringing data over from the old app (贴吧 Lite, `com.huanchengfly.tieba.post`).
 *
 * Its last version is only an exporter: Oolong starts it for a result, it checks that the caller
 * is Oolong, asks the person, and returns a read grant to a zip of its raw files. Oolong checks in
 * turn that the zip came from the old app's key, unpacks it into a staging folder and starts again;
 * the next process moves the files into place before anything has opened them ([applyStaged]),
 * and the usual paths read them: Room's migrations or the old-database import, DataStore with
 * [LegacyPackageMigration], and preferences rewritten here.
 *
 * What Oolong held before is kept aside until the app has run a while on the imported data. If it
 * goes down twice soon after starting before that, the next start puts the earlier data back
 * ([restoreIfCrashing]) so the app opens again, and says so once ([consumeRestored]).
 */
object LegacyImport {
    const val PACKAGE = "com.huanchengfly.tieba.post"
    private const val ACTION_EXPORT = "$PACKAGE.action.EXPORT_DATA"

    /** The first version of the old app that can export. */
    private const val EXPORTER_VERSION = 390200L

    /** Certificates the old app is signed with: its release key, and in debug builds the debug key. */
    private val OLD_CERTIFICATES: Set<String> = buildSet {
        add("9292cc30b4e5e7d1fc0c485ced3afd5769fc25c77498570dcd28eedd96588589")
        if (BuildConfig.DEBUG) add("cbfebf02b64acc8ff13f92a716205bb706bdf18fda3bf543a4277c395d2b25a0")
    }

    enum class Source {
        /** No old app. */
        None,

        /** The old app, too old to export: it needs its last version first. */
        NeedsUpdate,

        /** The old app's exporter, ready. */
        Ready,
    }

    fun source(context: Context): Source {
        val info = try {
            context.packageManager.getPackageInfo(PACKAGE, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            return Source.None
        }
        if (!isOldApp(context)) return Source.None
        return if (PackageInfoCompat.getLongVersionCode(info) >= EXPORTER_VERSION) Source.Ready else Source.NeedsUpdate
    }

    /** Starts the exporter; the result is the export's URI, or null when nothing came back. */
    object Export : ActivityResultContract<Unit, Uri?>() {
        override fun createIntent(context: Context, input: Unit) = Intent(ACTION_EXPORT).setPackage(PACKAGE)

        override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
            intent?.data?.takeIf { resultCode == Activity.RESULT_OK }
    }

    /**
     * Reads the export at [uri] into the staging folder. Only files Oolong knows go in, by name;
     * anything else in the zip is skipped. Returns whether there is something to apply.
     */
    suspend fun receive(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        if (!isOldApp(context)) return@withContext false
        val staging = stagingDir(context).apply {
            deleteRecursively()
            mkdirs()
        }
        var count = 0
        context.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    if (entry.isDirectory || !ALLOWED.matches(name)) continue
                    val out = File(staging, name)
                    // Belt and braces against names climbing out of the folder
                    if (!out.canonicalPath.startsWith(staging.canonicalPath + File.separator)) continue
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                    count++
                }
            }
        } ?: return@withContext false
        if (count == 0) return@withContext false
        File(staging, READY).writeText("1")
        true
    }

    /** Starts the app again so [applyStaged] runs before anything opens the files. */
    fun restart(activity: Activity) {
        val launch = activity.packageManager.getLaunchIntentForPackage(activity.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity.startActivity(launch)
        activity.finishAffinity()
        Runtime.getRuntime().exit(0)
    }

    /**
     * Moves staged files into place. Call from [Application.attachBaseContext], in the main process
     * only: it runs before content providers, Hilt and anything that opens a database or
     * preferences file.
     */
    fun applyStaged(base: Context) {
        if (!isMainProcess(base)) return
        restoreIfCrashing(base)
        val staging = stagingDir(base)
        if (!File(staging, READY).exists()) return
        val dataDir = File(base.applicationInfo.dataDir)
        val backedUp = runCatching { backUp(base, staging) }.isSuccess
        runCatching {
            val databases = File(dataDir, "databases").apply { mkdirs() }
            val stagedRoom = File(staging, "databases/$ROOM_DB")
            val stagedLegacy = File(staging, "databases/$LEGACY_DB")
            if (stagedRoom.exists() || stagedLegacy.exists()) {
                // Whatever Oolong made of its own first run goes; without a Room file, the
                // old-database import runs when Room creates its database
                ROOM_FILES.forEach { File(databases, it).delete() }
                File(databases, LEGACY_DB).delete()
                if (stagedRoom.exists()) stagedRoom.copyTo(File(databases, ROOM_DB), overwrite = true)
                if (stagedLegacy.exists()) stagedLegacy.copyTo(File(databases, LEGACY_DB), overwrite = true)
            }
            val stagedDataStore = File(staging, "files/datastore").listFiles().orEmpty()
            val prefs = File(dataDir, "shared_prefs").apply { mkdirs() }
            File(staging, "shared_prefs").listFiles().orEmpty().forEach { xml ->
                // Settings already moved to DataStore would be moved again over newer values
                if (xml.name == "settings.xml" && stagedDataStore.isNotEmpty()) return@forEach
                File(prefs, xml.name).writeText(rewritePackage(xml.readText()))
            }
            if (stagedDataStore.isNotEmpty()) {
                val dir = File(base.filesDir, "datastore").apply { mkdirs() }
                stagedDataStore.forEach { it.copyTo(File(dir, it.name), overwrite = true) }
            }
            File(staging, "files").listFiles { f -> f.isFile }.orEmpty()
                .forEach { it.copyTo(File(base.filesDir, it.name), overwrite = true) }
            File(base.filesDir, IMPORTED).writeText(System.currentTimeMillis().toString())
        }
        if (backedUp) File(base.filesDir, GUARD).writeText("0") else File(base.filesDir, BACKUP).deleteRecursively()
        staging.deleteRecursively()
    }

    /** The folders an import writes over, by the name their copy is kept under. */
    private fun places(base: Context): Map<String, File> {
        val dataDir = File(base.applicationInfo.dataDir)
        return mapOf(
            "databases" to File(dataDir, "databases"),
            "shared_prefs" to File(dataDir, "shared_prefs"),
            "datastore" to File(base.filesDir, "datastore"),
        )
    }

    /** Keeps a copy of what the import in [staging] writes over, and notes the files it adds. */
    private fun backUp(base: Context, staging: File) {
        val backup = File(base.filesDir, BACKUP).apply {
            deleteRecursively()
            mkdirs()
        }
        places(base).forEach { (name, dir) -> if (dir.exists()) dir.copyRecursively(File(backup, name)) }
        val (replaced, added) = File(staging, "files").listFiles { f -> f.isFile }.orEmpty()
            .map { File(base.filesDir, it.name) }
            .partition { it.exists() }
        replaced.forEach { it.copyTo(File(backup, "files/${it.name}")) }
        File(backup, ADDED).writeText(added.joinToString("\n") { it.name })
    }

    /**
     * Puts back what Oolong held before an import once the app has gone down [MAX_CRASHES] times
     * soon after starting since it, before it ever ran a while.
     */
    private fun restoreIfCrashing(base: Context) {
        val guard = File(base.filesDir, GUARD)
        if (!guard.exists()) return
        val crashes = runCatching { guard.readText().trim().toInt() }.getOrDefault(0)
        if (crashes < MAX_CRASHES) return
        val backup = File(base.filesDir, BACKUP)
        runCatching {
            places(base).forEach { (name, dir) ->
                dir.deleteRecursively()
                File(backup, name).takeIf { it.exists() }?.copyRecursively(dir)
            }
            File(backup, ADDED).takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }
                ?.forEach { File(base.filesDir, it).delete() }
            File(backup, "files").listFiles().orEmpty().forEach { it.copyTo(File(base.filesDir, it.name), overwrite = true) }
            File(base.filesDir, RESTORED).writeText(System.currentTimeMillis().toString())
        }
        File(base.filesDir, IMPORTED).delete()
        backup.deleteRecursively()
        guard.delete()
    }

    /** Counts a crash against the data just imported, when it comes soon after the app started. */
    fun crashed(base: Context) {
        val guard = File(base.filesDir, GUARD)
        if (!guard.exists() || !isMainProcess(base)) return
        if (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() > SETTLE_MILLIS) return
        val crashes = runCatching { guard.readText().trim().toInt() }.getOrDefault(0)
        guard.writeText((crashes + 1).toString())
    }

    /**
     * Once the app has run a while on imported data, it is taken as good: the copy of what was
     * there before goes. Call as the main process starts.
     */
    fun settle(context: Context) {
        val guard = File(context.filesDir, GUARD)
        if (!guard.exists() || !isMainProcess(context)) return
        Handler(Looper.getMainLooper()).postDelayed({
            thread {
                guard.delete()
                File(context.filesDir, BACKUP).deleteRecursively()
            }
        }, SETTLE_MILLIS)
    }

    /** Whether the data before an import was put back since the last time this was asked; asks only once. */
    fun consumeRestored(context: Context): Boolean {
        val marker = File(context.filesDir, RESTORED)
        return marker.exists().also { if (it) marker.delete() }
    }

    /** Whether an import finished since the last time this was asked; asks only once. */
    fun consumeImported(context: Context): Boolean {
        val marker = File(context.filesDir, IMPORTED)
        return marker.exists().also { if (it) marker.delete() }
    }

    /**
     * The old app's names in stored text: its package in class names (the launcher icon chosen)
     * and in absolute paths (the translucent theme's wallpaper). Both forms map to Oolong's, and
     * the old main activity to Oolong's, which dropped its "V2".
     */
    fun rewritePackage(text: String): String =
        text.replace(PACKAGE, NEW_PACKAGE).replace("$NEW_PACKAGE.MainActivityV2", "$NEW_PACKAGE.MainActivity")

    private const val NEW_PACKAGE = "oolong.client"
    private const val ROOM_DB = "app.db"
    private const val LEGACY_DB = "tblite.db"
    private val ROOM_FILES = listOf(ROOM_DB, "$ROOM_DB-wal", "$ROOM_DB-shm", "$ROOM_DB-journal")
    private const val READY = ".ready"
    private const val IMPORTED = "legacy-imported"
    private const val GUARD = "legacy-guard"
    private const val BACKUP = "legacy-backup"
    private const val ADDED = "added"
    private const val RESTORED = "legacy-restored"
    private const val MAX_CRASHES = 2
    private const val SETTLE_MILLIS = 20_000L
    private val ALLOWED = Regex("""databases/(app|tblite)\.db|shared_prefs/[\w.-]+\.xml|files/datastore/[\w.-]+\.preferences_pb|files/[\w.-]+\.(jpg|jpeg|png|webp)""")

    private fun stagingDir(context: Context) = File(context.filesDir, "legacy-import")

    private fun isMainProcess(context: Context): Boolean {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            runCatching { File("/proc/${Process.myPid()}/cmdline").readText().trim('\u0000', ' ', '\n') }.getOrNull()
        }
        return name == null || name == context.packageName
    }

    @SuppressLint("PackageManagerGetSignatures")
    @Suppress("DEPRECATION")
    private fun isOldApp(context: Context): Boolean {
        val pm = context.packageManager
        val signatures = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return false
                if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
            } else {
                pm.getPackageInfo(PACKAGE, PackageManager.GET_SIGNATURES).signatures
            }
        } catch (e: PackageManager.NameNotFoundException) {
            return false
        }
        return signatures.orEmpty().any { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) } in OLD_CERTIFICATES
        }
    }
}
