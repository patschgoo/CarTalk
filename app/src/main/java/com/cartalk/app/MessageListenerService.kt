package com.cartalk.app

import android.app.Notification
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class MessageListenerService : NotificationListenerService() {

    companion object {
        @Volatile var connected = false
            private set
        @Volatile private var instance: MessageListenerService? = null

        /** Looks for a chat's current notification to get a working Reply button again. */
        fun findLive(conversationKey: String): IncomingMessage? {
            val svc = instance ?: return null
            val active = try { svc.activeNotifications } catch (e: Exception) { null } ?: return null
            return active.asSequence()
                .filter { conversationKey.startsWith(it.packageName + "|") }
                .mapNotNull { MessageParser.latest(svc, it) }
                .firstOrNull { it.conversationKey == conversationKey }
        }
    }

    private var lastSpeaker: String? = null
    private var lastSpokenAt = 0L

    override fun onListenerConnected() {
        instance = this
        connected = true
        // Remember what is already in the notification shade, so it isn't read out again.
        try {
            activeNotifications?.forEach { if (isRelevant(it)) MessageParser.parse(this, it) }
        } catch (_: Exception) {
        }
        Notifications.cancelAllPrompts(this)
        Notifications.updateStatus(this)
    }

    override fun onListenerDisconnected() {
        instance = null
        connected = false
        Notifications.updateStatus(this)
        // Ask Android to connect us again (phones with aggressive battery savers drop the connection).
        requestRebind(ComponentName(this, MessageListenerService::class.java))
    }

    private fun isRelevant(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName
        if (pkg == packageName) return false
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return false
        val isChat = MessageParser.isChatNotification(n)
        if (isChat) Prefs.markSeenChatApp(this, pkg)
        return pkg in Prefs.selectedApps(this) || (isChat && Prefs.autoDetect(this))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!isRelevant(sbn)) return
        // Parse even while off, so switching on later doesn't read old messages.
        val messages = MessageParser.parse(this, sbn)
        if (messages.isEmpty() || !Prefs.isEnabled(this)) return

        val speaker = Speaker.get(this)
        var lastId = -1
        for (m in messages) {
            val now = System.currentTimeMillis()
            val who = m.conversationKey + "|" + m.sender
            speaker.announce(m, includeHeader = !(who == lastSpeaker && now - lastSpokenAt < 60_000))
            lastSpeaker = who
            lastSpokenAt = now
            lastId = ReplyStore.put(m)
        }
        val newest = messages.last()
        if (ReplyActivity.visible) {
            // Don't pull you away from the reply you're dictating; the panel shows a hint instead.
            ReplyActivity.onNewMessage(lastId, newest)
            return
        }
        if (newest.canReply || newest.openChat != null) {
            Notifications.showPrompt(this, lastId, newest)
            FloatingButton.show(this, lastId, newest)
        }
    }
}
