package com.cartalk.app

import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat

/**
 * Turns a chat app's notification into new messages. Chat apps re-post the whole recent
 * conversation every time a message arrives, so this remembers what was already read.
 */
object MessageParser {
    private val lastSeen = HashMap<String, Long>()
    private val recentTexts = ArrayDeque<Pair<String, Long>>()
    private val summaryText = Regex("""^\d+\s+(new\s+)?messages?(\s+from\s+\d+\s+chats?)?$""", RegexOption.IGNORE_CASE)

    fun isChatNotification(n: Notification): Boolean =
        n.category == Notification.CATEGORY_MESSAGE ||
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) != null

    fun parse(ctx: Context, sbn: StatusBarNotification): List<IncomingMessage> {
        val n = sbn.notification
        val extras = n.extras
        val pkg = sbn.packageName
        val appLabel = appLabel(ctx, pkg)
        val reply = findReply(n)
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)

        if (style != null && style.messages.isNotEmpty()) {
            val conv = style.conversationTitle?.toString()
            val group = if (style.isGroupConversation) conv else null
            val key = "$pkg|" + (n.shortcutId ?: conv ?: title ?: sbn.key)
            val messages = style.messages
            val last = lastSeen[key]
            val newest = messages.maxOf { it.timestamp }
            val fresh = if (last == null) listOf(messages.last()) else messages.filter { it.timestamp > last }
            lastSeen[key] = maxOf(last ?: 0L, newest)
            val me = style.user.name?.toString()
            return fresh
                .filter { m ->
                    val from = m.person?.name?.toString()
                    val text = m.text?.toString().orEmpty()
                    from != null && from != me && text.isNotBlank() && !ReplyStore.wasJustSent(text)
                }
                .takeLast(5)
                .map { m ->
                    IncomingMessage(
                        pkg = pkg,
                        appLabel = appLabel,
                        sender = m.person?.name?.toString() ?: conv ?: title ?: appLabel,
                        group = group,
                        text = m.text.toString(),
                        conversationKey = key,
                        reply = reply,
                        openChat = n.contentIntent,
                    )
                }
        }

        // Apps without the chat notification style: use the plain title and text.
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim()
        if (title.isNullOrBlank() || text.isNullOrBlank()) return emptyList()
        if (summaryText.matches(text)) return emptyList()
        if (ReplyStore.wasJustSent(text)) return emptyList()
        val sig = "$pkg|$title|$text"
        val now = System.currentTimeMillis()
        while (recentTexts.isNotEmpty() && now - recentTexts.first().second > 10 * 60_000) recentTexts.removeFirst()
        if (recentTexts.any { it.first == sig }) return emptyList()
        recentTexts.addLast(sig to now)
        return listOf(
            IncomingMessage(
                pkg = pkg,
                appLabel = appLabel,
                sender = title,
                group = null,
                text = text,
                conversationKey = "$pkg|$title",
                reply = reply,
                openChat = n.contentIntent,
            )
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
