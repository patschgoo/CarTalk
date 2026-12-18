package com.cartalk.app

/** Keeps recent messages in memory (never on disk) so the reply screen can answer them. */
object ReplyStore {
    private val items = LinkedHashMap<Int, IncomingMessage>()
    // Start ids from the clock so ids from a previous run of the app never match a new message.
    private var next = ((System.currentTimeMillis() / 1000) % 1_000_000_000).toInt()
    private val sent = ArrayDeque<Triple<String, String, Long>>()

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
    fun latest(): Pair<Int, IncomingMessage>? = items.entries.lastOrNull()?.let { it.key to it.value }

    /** The newest reply button for a conversation; older ones can stop working once the app updates its notification. */
    @Synchronized
    fun freshestReply(m: IncomingMessage): ReplyAction? =
        items.values.lastOrNull { it.conversationKey == m.conversationKey && it.reply != null }?.reply ?: m.reply

    @Synchronized
    fun markSent(conversationKey: String, text: String) {
        sent.addLast(Triple(conversationKey, text.trim(), System.currentTimeMillis()))
        while (sent.size > 20) sent.removeFirst()
    }

    /** True if we sent exactly this text in the last few minutes, so our own reply isn't read back to us. */
    @Synchronized
    fun wasJustSent(text: String): Boolean {
        val now = System.currentTimeMillis()
        return sent.any { it.second == text.trim() && now - it.third < 3 * 60_000 }
    }

    @Synchronized
    fun clear() = items.clear()
}
