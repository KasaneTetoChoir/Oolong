package oolong.client.background.notify

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.edit
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.withTimeoutOrNull
import oolong.client.R
import oolong.client.data.privatemessage.PrivateMessageRepository
import oolong.client.media.image.loadBitmap
import oolong.client.model.PrivateMessage
import oolong.client.model.User
import oolong.client.ui.designsystem.theme.currentColors
import oolong.client.util.StringUtil
import oolong.client.util.pendingIntentFlagImmutable
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tells of private messages that came while nobody was looking: one notification a conversation,
 * holding what the other side wrote since it was last read. Each message is told of once; a
 * conversation's notification goes when it is read.
 */
@Singleton
class PrivateMessageNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: PrivateMessageRepository,
) {
    private val prefs = context.getSharedPreferences(Prefs, Context.MODE_PRIVATE)

    /** Pulls the account's messages and tells of the new ones; false when they could not be pulled. */
    suspend fun pullAndNotify(): Boolean {
        if (!repository.pullOnce()) return false
        val (uid, chats) = repository.unread() ?: return true
        val key = "$NotifiedUpTo$uid"
        val newest = chats.maxOfOrNull { (_, messages) -> messages.last().id } ?: return true
        // The first time, what came before the last check is old news, not something to tell of
        val told = if (prefs.contains(key)) {
            prefs.getLong(key, 0)
        } else {
            val since = System.currentTimeMillis() / 1000 - FirstTimeSeconds
            chats.flatMap { it.second }.filter { it.time < since }.maxOfOrNull { it.id } ?: 0
        }
        if (newest > told) {
            createChannel(context)
            val manager = NotificationManagerCompat.from(context)
            if (manager.areNotificationsEnabled()) {
                chats.filter { (_, messages) -> messages.last().id > told }.forEach { (peer, messages) -> notify(manager, uid, peer, messages) }
            }
        }
        prefs.edit { putLong(key, newest) }
        return true
    }

    @SuppressLint("MissingPermission") // Checked by areNotificationsEnabled
    private suspend fun notify(manager: NotificationManagerCompat, uid: Long, peer: User, messages: List<PrivateMessage>) {
        val avatar = StringUtil.getAvatarUrl(peer.portrait).takeIf { it.isNotEmpty() }?.let { url ->
            withTimeoutOrNull(AvatarTimeoutMillis) {
                context.loadBitmap(url) {
                    size(256)
                    precision(coil3.size.Precision.INEXACT)
                    memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
                }
            }
        }
        val sender = Person.Builder()
            .setKey(peer.id.toString())
            .setName(peer.displayName)
            .apply { if (avatar != null) setIcon(IconCompat.createWithBitmap(avatar)) }
            .build()
        val me = Person.Builder().setName(context.getString(R.string.private_message_me)).build()
        val style = NotificationCompat.MessagingStyle(me)
        messages.takeLast(MaxShown).forEach { style.addMessage(it.preview(), it.time * 1000, sender) }
        val open = Intent(Intent.ACTION_VIEW, "oolong://chat/${peer.id}".toUri()).setPackage(context.packageName)
        val notification = NotificationCompat.Builder(context, Channel)
            .setSmallIcon(R.drawable.ic_round_drafts)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setWhen(messages.last().time * 1000)
            .setNumber(messages.size)
            .setAutoCancel(true)
            .setColor(currentColors(context).accent.toArgb())
            .setContentIntent(PendingIntent.getActivity(context, peer.id.toInt(), open, pendingIntentFlagImmutable()))
            .build()
        manager.notify(tag(uid, peer.id), Id, notification)
    }

    private fun PrivateMessage.preview(): String = when (val content = content) {
        is PrivateMessage.Content.Text -> content.text.replace(EmoticonCode, "[$1]")
        is PrivateMessage.Content.Picture -> context.getString(R.string.private_message_picture)
        is PrivateMessage.Content.Voice -> context.getString(R.string.private_message_voice)
        PrivateMessage.Content.Unsupported -> context.getString(R.string.private_message_unsupported)
        is PrivateMessage.Content.Tip -> content.text
    }

    companion object {
        const val Channel = "4"
        private const val Id = 22
        private const val Prefs = "private_message_notifications"
        private const val NotifiedUpTo = "notified_up_to_"
        private const val FirstTimeSeconds = 3600L
        private const val MaxShown = 8
        private const val AvatarTimeoutMillis = 5_000L

        /** An emoticon as written in a message, `#(name)`. */
        private val EmoticonCode = Regex("""#\(([^()]{1,16})\)""")

        private fun tag(uid: Long, peerId: Long) = "pm:$uid:$peerId"

        /** Takes away the notification of the conversation of account [uid] with [peerId], as when it is read. */
        fun cancel(context: Context, uid: Long, peerId: Long) {
            NotificationManagerCompat.from(context).cancel(tag(uid, peerId), Id)
        }

        fun createChannel(context: Context) {
            val channel = NotificationChannel(Channel, context.getString(R.string.title_private_chats), NotificationManager.IMPORTANCE_HIGH)
            channel.group = NotifyJobService.CHANNEL_GROUP
            channel.setShowBadge(true)
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
