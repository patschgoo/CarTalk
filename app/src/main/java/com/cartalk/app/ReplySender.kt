package com.cartalk.app

import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle

object ReplySender {
    /** Sends [text] through the chat app's own "Reply" notification button. */
    fun send(ctx: Context, m: IncomingMessage, text: String): Boolean {
        // Never send from a locked phone: someone else could be holding it.
        if (ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
        val reply = ReplyStore.freshestReply(m) ?: return false
        val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        val results = Bundle()
        reply.remoteInputs.forEach { results.putCharSequence(it.resultKey, text) }
        RemoteInput.addResultsToIntent(reply.remoteInputs, intent, results)
        if (Build.VERSION.SDK_INT >= 28) RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
        return try {
            reply.pendingIntent.send(ctx, 0, intent)
            ReplyStore.markSent(m.conversationKey, text)
            true
        } catch (e: PendingIntent.CanceledException) {
            false
        }
    }

    /** Opens the conversation in the chat app. */
    fun openChat(ctx: Context, m: IncomingMessage): Boolean {
        val pi = m.openChat ?: return false
        val options: Bundle? = if (Build.VERSION.SDK_INT >= 34) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
        } else null
        return try {
            pi.send(ctx, 0, null, null, null, null, options)
            true
        } catch (e: PendingIntent.CanceledException) {
            false
        }
    }
}
