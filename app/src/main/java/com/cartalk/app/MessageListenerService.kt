package com.cartalk.app

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.os.Build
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

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.notification.category == Notification.CATEGORY_CALL) {
            CallState.chatCallEnded(sbn.key)
            CallActivity.dismiss(sbn.key)
        }
    }

    private val answerWords = Regex("""(answer|accept|annehmen|abnehmen|antworten|接听|받기|応答)""", RegexOption.IGNORE_CASE)
    private val declineWords = Regex("""(decline|reject|dismiss|ablehnen|拒绝|거절|拒否)""", RegexOption.IGNORE_CASE)

    /** WhatsApp / Telegram calls: announce and offer answer/decline. Returns true if it was a call notification. */
    private fun handleCall(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        if (n.category != Notification.CATEGORY_CALL) return false
        val pkg = sbn.packageName
        if (pkg != packageName) CallState.chatCallStarted(sbn.key)
        // Only chat apps; normal phone calls are handled by PhoneCallReceiver.
        if (pkg == packageName || pkg !in KnownApps.packages) return true
        if (!Prefs.isEnabled(this) || !Prefs.announceCalls(this)) return true
        if (pkg !in Prefs.selectedApps(this) && !Prefs.autoDetect(this)) return true

        var answer: PendingIntent? = null
        var decline: PendingIntent? = null
        if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            answer = n.extras.getParcelable(Notification.EXTRA_ANSWER_INTENT) as? PendingIntent
            @Suppress("DEPRECATION")
            decline = n.extras.getParcelable(Notification.EXTRA_DECLINE_INTENT) as? PendingIntent
        }
        n.actions?.forEach { a ->
            val title = a.title?.toString().orEmpty()
            if (answer == null && answerWords.containsMatchIn(title)) answer = a.actionIntent
            if (decline == null && declineWords.containsMatchIn(title)) decline = a.actionIntent
        }
        // No answer button means it's an ongoing call, not a ringing one.
        val ans = answer ?: return true
        val caller = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() } ?: "someone"
        CallActivity.show(this, CallActivity.IncomingCall(sbn.key, caller, KnownApps.packages[pkg] ?: pkg, ans, decline))
        return true
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (handleCall(sbn)) return
        val pkg = sbn.packageName
        if (pkg == packageName) return
        val known = KnownApps.packages[pkg]
        if (!isRelevant(sbn)) {
            // Only explain skips for chat apps, so the list isn't full of other apps.
            if (known != null && sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                pkg !in Prefs.selectedApps(this)
            ) ActivityLog.add(this, known, "skipped, this app isn't ticked in CarTalk")
            return
        }
        val label = known ?: pkg
        // Parse even while off, so switching on later doesn't read old messages.
        val allMessages = MessageParser.parse(this, sbn)
        if (allMessages.isEmpty()) {
            if (MessageParser.isChatNotification(sbn.notification)) ActivityLog.add(this, label, "no new message in this update")
            return
        }
        if (!Prefs.isEnabled(this)) {
            ActivityLog.add(this, label, "new message, not read because CarTalk was switched off")
            return
        }
        if (!Prefs.readGroups(this) && allMessages.all { it.group != null }) {
            ActivityLog.add(this, label, "group message skipped (group chats are switched off)")
            return
        }
        val messages = if (Prefs.readGroups(this)) allMessages else allMessages.filter { it.group == null }
        ActivityLog.add(this, label, if (messages.size == 1) "new message, reading it" else "${messages.size} new messages, reading them")

        val speaker = Speaker.get(this)
        val ids = messages.map { ReplyStore.put(it) }
        val lastId = ids.last()
        val newest = messages.last()
        // After the last one is read, ask "Reply?" (hands-free mode).
        val askAfter = Prefs.askToReply(this) && newest.canReply && FloatingButton.canShow(this) &&
            !ReplyActivity.visible && !ComposeActivity.visible
        messages.forEachIndexed { i, m ->
            val now = System.currentTimeMillis()
            val who = m.conversationKey + "|" + m.sender
            val onDone: (() -> Unit)? = if (askAfter && i == messages.lastIndex) {
                { FloatingButton.askReply(this, lastId, newest) }
            } else null
            speaker.announce(m, includeHeader = !(who == lastSpeaker && now - lastSpokenAt < 60_000), onDone = onDone)
            lastSpeaker = who
            lastSpokenAt = now
        }
        if (ComposeActivity.visible) {
            ComposeActivity.onNewMessage(lastId, newest)
            return
        }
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
