package com.cartalk.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object Notifications {
    private const val CH_STATUS = "status"
    private const val CH_PROMPT = "reply_prompt"
    private const val STATUS_ID = 1
    private val promptIds = mutableSetOf<Int>()

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_STATUS, "CarTalk on/off", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows while CarTalk is reading your messages"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_PROMPT, "Reply buttons", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Pops up with a Reply button after a message is read"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
            }
        )
    }

    private fun allowed(ctx: Context) =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun hasListenerAccess(ctx: Context) =
        NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

    fun updateStatus(ctx: Context) {
        val nm = NotificationManagerCompat.from(ctx)
        if (!Prefs.isEnabled(ctx)) { nm.cancel(STATUS_ID); return }
        if (!allowed(ctx)) return
        ensureChannels(ctx)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = when {
            !hasListenerAccess(ctx) -> "Needs notification access. Tap to set up."
            !MessageListenerService.connected -> "Connecting… if this stays, open CarTalk."
            else -> "Reading new messages out loud"
        }
        val n = NotificationCompat.Builder(ctx, CH_STATUS)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("CarTalk is on")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            // Android 14+ lets people swipe this away; put it back so the buttons stay reachable.
            .setDeleteIntent(ActionReceiver.intent(ctx, ActionReceiver.REPOST_STATUS))
            .addAction(
                R.drawable.ic_mic, "New message",
                PendingIntent.getActivity(ctx, 3, ComposeActivity.intent(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
            .addAction(R.drawable.ic_replay, "Reply to last", replyIntent(ctx, -1, null))
            .addAction(R.drawable.ic_power, "Turn off", ActionReceiver.intent(ctx, ActionReceiver.TURN_OFF))
            .build()
        nm.notify(STATUS_ID, n)
    }

    /** One pop-up per chat, so ten messages don't stack ten pop-ups on top of the map. */
    private fun promptId(conversationKey: String) = 1000 + (conversationKey.hashCode() and 0x0FFFFFFF)

    fun showPrompt(ctx: Context, msgId: Int, m: IncomingMessage) {
        if (!allowed(ctx)) return
        ensureChannels(ctx)
        val title = if (m.group != null) "${m.sender} in ${m.group}" else m.sender
        // What shows on the lock screen: no name, no text.
        val publicVersion = NotificationCompat.Builder(ctx, CH_PROMPT)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("New message")
            .setContentText("Unlock to reply")
            .build()
        val b = NotificationCompat.Builder(ctx, CH_PROMPT)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("$title · ${m.appLabel}")
            .setContentText(m.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(m.text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setAutoCancel(true)
            .setTimeoutAfter(5 * 60_000L)
            .setContentIntent(replyIntent(ctx, msgId, m.conversationKey))
        if (m.canReply) b.addAction(R.drawable.ic_mic, "Reply", replyIntent(ctx, msgId, m.conversationKey))
        m.openChat?.let { b.addAction(R.drawable.ic_open, "Open chat", it) }
        val id = promptId(m.conversationKey)
        synchronized(promptIds) { promptIds.add(id) }
        NotificationManagerCompat.from(ctx).notify(id, b.build())
    }

    fun cancelPrompt(ctx: Context, conversationKey: String) {
        val id = promptId(conversationKey)
        synchronized(promptIds) { promptIds.remove(id) }
        NotificationManagerCompat.from(ctx).cancel(id)
    }

    /** Removes every reply pop-up (e.g. after a restart, when their buttons may be stale). */
    fun cancelAllPrompts(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.activeNotifications
            .filter { it.notification.channelId == CH_PROMPT }
            .forEach { nm.cancel(it.id) }
        synchronized(promptIds) { promptIds.clear() }
    }

    fun replyIntent(ctx: Context, msgId: Int, conversationKey: String?): PendingIntent =
        PendingIntent.getActivity(
            ctx,
            conversationKey?.hashCode() ?: -1,
            ReplyActivity.intent(ctx, msgId, conversationKey),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
}
