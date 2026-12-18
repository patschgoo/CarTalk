package com.cartalk.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object Notifications {
    private const val CH_STATUS = "status"
    private const val CH_PROMPT = "reply_prompt"
    private const val STATUS_ID = 1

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
            }
        )
    }

    private fun allowed(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED ||
            android.os.Build.VERSION.SDK_INT < 33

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
        val text = if (hasListenerAccess(ctx)) "Reading new messages out loud" else "Needs notification access. Tap to set up."
        val n = NotificationCompat.Builder(ctx, CH_STATUS)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("CarTalk is on")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Reply to last", replyIntent(ctx, -1))
            .addAction(0, "Stop talking", ActionReceiver.intent(ctx, ActionReceiver.STOP_TALKING))
            .addAction(0, "Turn off", ActionReceiver.intent(ctx, ActionReceiver.TURN_OFF))
            .build()
        nm.notify(STATUS_ID, n)
    }

    fun promptId(msgId: Int) = 1000 + (msgId % 1000)

    fun showPrompt(ctx: Context, msgId: Int, m: IncomingMessage) {
        if (!allowed(ctx)) return
        ensureChannels(ctx)
        val title = if (m.group != null) "${m.sender} in ${m.group}" else m.sender
        val b = NotificationCompat.Builder(ctx, CH_PROMPT)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("$title · ${m.appLabel}")
            .setContentText(m.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(m.text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter(5 * 60_000L)
            .setContentIntent(replyIntent(ctx, msgId))
        if (m.canReply) b.addAction(0, "🎤 Reply", replyIntent(ctx, msgId))
        m.openChat?.let { b.addAction(0, "Open chat", it) }
        NotificationManagerCompat.from(ctx).notify(promptId(msgId), b.build())
    }

    fun cancelPrompt(ctx: Context, msgId: Int) =
        NotificationManagerCompat.from(ctx).cancel(promptId(msgId))

    fun replyIntent(ctx: Context, msgId: Int): PendingIntent =
        PendingIntent.getActivity(
            ctx,
            10_000 + msgId,
            ReplyActivity.intent(ctx, msgId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
}
