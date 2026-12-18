package com.cartalk.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ActionReceiver : BroadcastReceiver() {
    companion object {
        const val TURN_OFF = "com.cartalk.app.TURN_OFF"
        const val STOP_TALKING = "com.cartalk.app.STOP_TALKING"
        const val REPOST_STATUS = "com.cartalk.app.REPOST_STATUS"

        fun intent(ctx: Context, action: String): PendingIntent =
            PendingIntent.getBroadcast(
                ctx, action.hashCode(),
                Intent(ctx, ActionReceiver::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            TURN_OFF -> Prefs.setEnabled(context, false)
            STOP_TALKING -> Speaker.get(context).stop()
            REPOST_STATUS -> Notifications.updateStatus(context)
        }
    }
}
