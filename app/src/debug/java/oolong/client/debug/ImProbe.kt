package oolong.client.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import oolong.client.background.notify.PrivateMessageNotifier
import oolong.core.network.CommonParams
import oolong.core.network.identity.DeviceIdentity
import oolong.core.network.im.ImGroup
import oolong.core.network.im.ImMessage
import oolong.core.network.im.ImRemoteDataSource
import java.io.File

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface ImProbeEntryPoint {
    fun commonParams(): CommonParams

    fun device(): DeviceIdentity

    fun notifier(): PrivateMessageNotifier
}

/**
 * Reads the private message server with the signed-in account and logs what it answers, under
 * the tag `ImProbe`: the handshake's groups, each group's messages from the start, the contacts
 * the web page lists, and whether the connection stays up. Only reads.
 *
 * `adb shell am broadcast -n oolong.client/.debug.ImProbe [--ei minutes 5] [--ei ping 60]`, or
 * `--ez notify true` to pull and notify as the background check does; raw
 * messages land in the app's cache, `improbe/`.
 */
class ImProbe : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val entry = EntryPointAccessors.fromApplication(app, ImProbeEntryPoint::class.java)
        if (intent.getBooleanExtra("notify", false)) {
            // Only what the background check does when the server counts unread private messages
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                Log.i(Tag, "Notify: pulled ${entry.notifier().pullAndNotify()}")
            }
            return
        }
        val minutes = intent.getIntExtra("minutes", 0)
        val ping = intent.getIntExtra("ping", ImRemoteDataSource.PingIntervalSeconds.toInt()).toLong()
        // Not held with goAsync: a run of several minutes would count as a stuck broadcast
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                probe(app, entry, minutes, ping)
            } catch (e: Exception) {
                Log.e(Tag, "Probe failed", e)
            }
        }
    }

    private suspend fun probe(context: Context, entry: ImProbeEntryPoint, minutes: Int, ping: Long) {
        val out = File(context.cacheDir, "improbe").apply {
            deleteRecursively()
            mkdirs()
        }
        val im = ImRemoteDataSource(entry.commonParams(), entry.device(), pingIntervalSeconds = ping)
        val started = System.currentTimeMillis()
        val session = im.connect()
        Log.i(Tag, "Handshake in ${System.currentTimeMillis() - started} ms: groups ${session.groups}")
        for (group in session.groups) {
            for (getType in listOf(1, 0, 2)) {
                // The private message group starts at 1: 0 answers nothing there
                val from = if (group.type == ImGroup.PrivateMessages) ImGroup.FromStart else 0L
                val result = runCatching { im.messages(group.id, afterId = from, getType = getType) }
                result.onFailure { Log.w(Tag, "Group ${group.id} type ${group.type} gettype $getType: $it") }
                val messages = result.getOrNull() ?: continue
                Log.i(
                    Tag,
                    "Group ${group.id} type ${group.type} gettype $getType: ${messages.size} messages, " +
                        "ids ${messages.firstOrNull()?.id}..${messages.lastOrNull()?.id}, " +
                        "times ${messages.minOfOrNull { it.time }}..${messages.maxOfOrNull { it.time }}, " +
                        "msgTypes ${messages.groupingBy { it.type }.eachCount()}, " +
                        "senders ${messages.map { it.senderId }.distinct().size}",
                )
                if (getType == 1 && messages.size > 10) {
                    val rest = runCatching { im.messages(group.id, afterId = messages[9].id) }.getOrNull()
                    Log.i(Tag, "Group ${group.id} after its 10th message: ${rest?.size} of ${messages.size - 10}")
                }
                if (getType == 1 && group.type == ImGroup.PrivateMessages) {
                    // Kinds the app doesn't keep, read receipts among them, shown whole
                    messages.filter { it.type !in KeptTypes }.forEach {
                        Log.i(Tag, "Message ${it.id} type ${it.type} from ${it.senderId} to ${it.receiverId} at ${it.time}: ${it.content}")
                    }
                }
                messages.forEachIndexed { index, message ->
                    File(out, "g${group.id}-t$getType-$index.bin").writeBytes(message.raw.toByteArray())
                }
            }
            // From a message in the middle on, to see whether the cursor pages
            val tail = runCatching { im.messages(group.id, afterId = group.lastMessageId) }.getOrNull()
            Log.i(Tag, "Group ${group.id} after its last message: ${tail?.size}")
        }
        contacts(entry, out)
        if (minutes > 0) {
            val pushes = CoroutineScope(Dispatchers.IO).launch {
                im.pushes.collect { Log.i(Tag, "Push $it") }
            }
            repeat(minutes) { minute ->
                delay(60_000)
                Log.i(Tag, "Minute ${minute + 1}: ${im.lastFailure?.let { "ended: $it" } ?: "open"}")
                if (im.lastFailure != null) return@repeat
            }
            pushes.cancel()
        }
        im.close()
        Log.i(Tag, "Done")
    }

    private fun contacts(entry: ImProbeEntryPoint, out: File) {
        val session = entry.commonParams().session() ?: return
        val request = Request.Builder()
            .url("https://tieba.baidu.com/im/pcmsg/query/getContacts?offset=0&_=${System.currentTimeMillis()}")
            .header("Cookie", "BDUSS=${session.bduss}; STOKEN=${session.stoken.orEmpty()}")
            .header("Referer", "https://tieba.baidu.com/im/pcmsg")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("User-Agent", entry.device().webViewUserAgent)
            .build()
        runCatching {
            OkHttpClient().newCall(request).execute().use { response ->
                val body = response.body.string()
                File(out, "contacts.json").writeText(body)
                Log.i(Tag, "Contacts: HTTP ${response.code}, ${body.length} chars, starts ${body.take(120)}")
            }
        }.onFailure { Log.w(Tag, "Contacts failed: $it") }
    }

    private companion object {
        const val Tag = "ImProbe"
        val KeptTypes = setOf(ImMessage.Text, ImMessage.Picture, ImMessage.Tip)
    }
}
