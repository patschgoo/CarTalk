package com.cartalk.app

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class MessageListenerService : NotificationListenerService() {

    private var lastConversation: String? = null
    private var lastSpokenAt = 0L

    override fun onListenerConnected() {
        Notifications.updateStatus(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!Prefs.isEnabled(this)) return
        val pkg = sbn.packageName
        if (pkg == packageName) return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return

        val isChat = MessageParser.isChatNotification(n)
        if (isChat) Prefs.markSeenChatApp(this, pkg)
        val wanted = pkg in Prefs.selectedApps(this) || (isChat && Prefs.autoDetect(this))
        if (!wanted) return

        val messages = MessageParser.parse(this, sbn)
        if (messages.isEmpty()) return

        val speaker = Speaker.get(this)
        var lastId = -1
        for (m in messages) {
            val now = System.currentTimeMillis()
            val sameChat = m.conversationKey + m.sender == lastConversation && now - lastSpokenAt < 60_000
            speaker.announce(m, includeHeader = !sameChat)
            lastConversation = m.conversationKey + m.sender
            lastSpokenAt = now
            lastId = ReplyStore.put(m)
        }
        val newest = messages.last()
        if (newest.canReply || newest.openChat != null) {
            Notifications.showPrompt(this, lastId, newest)
            FloatingButton.show(this, lastId, newest.sender)
        }
    }
}
