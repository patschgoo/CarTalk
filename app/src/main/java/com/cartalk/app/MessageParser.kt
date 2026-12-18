package com.cartalk.app

import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat

/**
 * Turns a chat app's notification into new messages. Chat apps re-post the whole recent
 * conversation every time a message arrives, so this remembers which messages it has already seen.
 */
object MessageParser {

    private class Conversation(var lastTimestamp: Long) {
        val seen = LinkedHashSet<String>()
        fun remember(sig: String) {
            seen.add(sig)
            if (seen.size > 200) seen.remove(seen.first())
        }
    }

    /** One message as it appears in a notification, before deduplication. */
    private class Raw(val timestamp: Long, val sender: String?, val text: String)

    private class Extracted(
        val key: String,
        val group: String?,
        val fallbackSender: String,
        val messages: List<Raw>,
        val me: String?,
        val reply: ReplyAction?,
        val openChat: android.app.PendingIntent?,
        val appLabel: String,
        val pkg: String,
    )

    private val conversations = HashMap<String, Conversation>()

    /** Notification categories that are never chat messages. */
    private val skipCategories = setOf(
        Notification.CATEGORY_CALL, "missed_call", Notification.CATEGORY_PROGRESS,
        Notification.CATEGORY_SERVICE, Notification.CATEGORY_SYSTEM, Notification.CATEGORY_STATUS,
        Notification.CATEGORY_SOCIAL, Notification.CATEGORY_PROMO, Notification.CATEGORY_EMAIL,
        Notification.CATEGORY_ERROR, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_ALARM,
        Notification.CATEGORY_EVENT, Notification.CATEGORY_RECOMMENDATION, Notification.CATEGORY_NAVIGATION,
        Notification.CATEGORY_REMINDER,
    )

    private val summaryText = Regex(
        """^\d+\s+(new\s+)?messages?(\s+from\s+\d+\s+chats?)?$""", RegexOption.IGNORE_CASE
    )

    fun isChatNotification(n: Notification): Boolean =
        n.category == Notification.CATEGORY_MESSAGE ||
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) != null

    /**
     * Returns only the messages not seen before. Always call this for every relevant notification,
     * even while CarTalk is off, so it knows what was already there when it is switched on.
     */
    fun parse(ctx: Context, sbn: StatusBarNotification): List<IncomingMessage> {
        val e = extract(ctx, sbn) ?: return emptyList()
        val sigs = e.messages.map { sigOf(it) }
        val conv = conversations[e.key]
        val fresh: List<Raw> = if (conv == null) {
            // First time we see this chat: everything in it is new (cap at 5).
            e.messages.takeLast(5)
        } else {
            e.messages.filterIndexed { i, m -> m.timestamp >= conv.lastTimestamp && sigs[i] !in conv.seen }
        }
        val state = conv ?: Conversation(0L).also { conversations[e.key] = it }
        e.messages.forEachIndexed { i, m ->
            state.remember(sigs[i])
            if (m.timestamp > state.lastTimestamp) state.lastTimestamp = m.timestamp
        }
        return fresh
            .filter { isFromSomeoneElse(it, e.me) }
            .takeLast(5)
            .map { toMessage(e, it) }
    }

    /** The newest message in a notification, ignoring what was seen. Used to find a live reply button again. */
    fun latest(ctx: Context, sbn: StatusBarNotification): IncomingMessage? {
        val e = extract(ctx, sbn) ?: return null
        val m = e.messages.lastOrNull { isFromSomeoneElse(it, e.me) } ?: return null
        return toMessage(e, m)
    }

    private fun sigOf(m: Raw) = "${m.timestamp}|${m.sender}|${m.text.hashCode()}"

    private fun isFromSomeoneElse(m: Raw, me: String?): Boolean =
        m.sender != null && m.sender != me && m.text.isNotBlank() &&
            (me != null || !ReplyStore.wasJustSent(m.text))

    private fun toMessage(e: Extracted, m: Raw) = IncomingMessage(
        pkg = e.pkg,
        appLabel = e.appLabel,
        sender = m.sender ?: e.fallbackSender,
        group = e.group,
        text = m.text,
        conversationKey = e.key,
        reply = e.reply,
        openChat = e.openChat,
    )

    private fun extract(ctx: Context, sbn: StatusBarNotification): Extracted? {
        val n = sbn.notification
        if (n.category in skipCategories) return null
        val extras = n.extras
        val pkg = sbn.packageName
        val reply = findReply(n)
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val appLabel = appLabel(ctx, pkg)
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)

        if (style != null && style.messages.isNotEmpty()) {
            val conv = style.conversationTitle?.toString()
            return Extracted(
                key = "$pkg|" + (n.shortcutId ?: conv ?: title ?: sbn.key),
                group = if (style.isGroupConversation) conv else null,
                fallbackSender = conv ?: title ?: appLabel,
                messages = style.messages.map {
                    Raw(it.timestamp, it.person?.name?.toString(), it.text?.toString().orEmpty())
                },
                me = style.user.name?.toString(),
                reply = reply,
                openChat = n.contentIntent,
                appLabel = appLabel,
                pkg = pkg,
            )
        }

        // Apps without the chat style: only real messages (marked as messages, or with a reply box).
        val isMessage = n.category == Notification.CATEGORY_MESSAGE || (n.category == null && reply != null)
        if (!isMessage) return null
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim()
        if (title.isNullOrBlank() || text.isNullOrBlank() || summaryText.matches(text)) return null
        return Extracted(
            key = "$pkg|${n.shortcutId ?: title}",
            group = null,
            fallbackSender = title,
            messages = listOf(Raw(n.`when`.takeIf { it > 0 } ?: sbn.postTime, title, text)),
            me = null,
            reply = reply,
            openChat = n.contentIntent,
            appLabel = appLabel,
            pkg = pkg,
        )
    }

    private fun findReply(n: Notification): ReplyAction? {
        val candidates = mutableListOf<Notification.Action>()
        n.actions?.let { candidates.addAll(it) }
        candidates.addAll(Notification.WearableExtender(n).actions)
        val withInput = candidates.filter { a ->
            a.actionIntent != null && a.remoteInputs?.any { it.allowFreeFormInput } == true
        }
        val best = withInput.firstOrNull {
            Build.VERSION.SDK_INT >= 28 && it.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY
        } ?: withInput.firstOrNull() ?: return null
        return ReplyAction(best.actionIntent, best.remoteInputs)
    }

    private fun appLabel(ctx: Context, pkg: String): String =
        KnownApps.packages[pkg] ?: try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        }
}
