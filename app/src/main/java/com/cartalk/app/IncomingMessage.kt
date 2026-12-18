package com.cartalk.app

import android.app.PendingIntent
import android.app.RemoteInput

class ReplyAction(val pendingIntent: PendingIntent, val remoteInputs: Array<RemoteInput>)

class IncomingMessage(
    val pkg: String,
    val appLabel: String,
    val sender: String,
    /** Group or conversation name, only set for group chats. */
    val group: String?,
    val text: String,
    val conversationKey: String,
    val reply: ReplyAction?,
    val openChat: PendingIntent?,
) {
    val canReply get() = reply != null
}
