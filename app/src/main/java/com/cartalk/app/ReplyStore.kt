package com.cartalk.app

/** Keeps recent messages in memory so the reply screen can answer them. */
object ReplyStore {
    private val items = LinkedHashMap<Int, IncomingMessage>()
    private var next = 1
    private val sent = ArrayDeque<Pair<String, Long>>()

    @Synchronized
    fun put(m: IncomingMessage): Int {
        val id = next++
        items[id] = m
        while (items.size > 30) items.remove(items.keys.first())
        return id
    }

    @Synchronized
    fun get(id: Int): IncomingMessage? = items[id]

    @Synchronized
    fun latestId(): Int? = items.keys.lastOrNull()

    /** The newest reply action for a conversation; older ones can stop working once the app updates its notification. */
    @Synchronized
    fun freshestReply(m: IncomingMessage): ReplyAction? =
        items.values.lastOrNull { it.conversationKey == m.conversationKey && it.reply != null }?.reply ?: m.reply

    @Synchronized
    fun markSent(text: String) {
        sent.addLast(text.trim() to System.currentTimeMillis())
        while (sent.size > 20) sent.removeFirst()
    }

    @Synchronized
    fun wasJustSent(text: String): Boolean {
        val now = System.currentTimeMillis()
        return sent.any { it.first == text.trim() && now - it.second < 5 * 60_000 }
    }
}
