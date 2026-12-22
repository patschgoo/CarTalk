package com.cartalk.app

import java.text.Normalizer

/** Where a new message or call should go. */
enum class Channel(val label: String) { PHONE("phone"), WHATSAPP("WhatsApp"), TELEGRAM("Telegram") }

enum class Action { MESSAGE, CALL }

/**
 * Understands spoken commands like "Message Sebastian on WhatsApp",
 * "Send a Telegram message to Anna saying I'm late" or "Schreib Sebastian auf WhatsApp".
 */
object ComposeCommand {

    class Parsed(val action: Action, val name: String, val channel: Channel?, val message: String?)

    private val appPattern = Regex(
        """\b(?:on|in|via|over|with|using|über|auf|per|mit|bei|in|a|an)?\s*(?:(?:her|his|their|the|my|ihr(?:em)?|sein(?:em)?|dem|das)\s+)?(whats\s?app|what's\s?app|whatsapp|telegram|normal(?:ly)?|regular|mobile|cell|phone|handy|telefon|sms)\b""",
        RegexOption.IGNORE_CASE
    )
    private val leading = Regex(
        """^(?:(?:please|bitte|hey|ok|okay)\s+)*(?:""" +
            """send\s+(?:a\s+)?(?:new\s+)?(?:message|text|note)\s+to|send\s+(?:a\s+)?to|send\s+(?:a\s+)?(?:message|text)|""" +
            """write\s+(?:a\s+)?(?:message\s+)?to|write|message|text|tell|ask|""" +
            """sende?\s+(?:eine\s+)?(?:neue\s+)?nachricht\s+an|schreib(?:e)?\s+(?:eine\s+)?(?:nachricht\s+)?an|""" +
            """schreib(?:e)?|nachricht\s+an|sag(?:e)?|""" +
            """call|ring|phone|dial|ruf(?:e)?|anrufen|telefoniere\s+mit""" +
            """)\s+""",
        RegexOption.IGNORE_CASE
    )
    private val sayingSplit = Regex(
        """\s+(?:saying|that says|and say|and tell (?:him|her|them)|und sag(?:e)?(?: ihm| ihr)?|dass)\s+""",
        RegexOption.IGNORE_CASE
    )
    private val fillerAfterName = Regex("""\s+(?:a\s+)?(?:message|nachricht|call|anruf|an|anrufen)$""", RegexOption.IGNORE_CASE)
    private val callWords = Regex("""\b(call|ring|dial|anrufen|ruf|rufe|anruf|telefoniere)\b""", RegexOption.IGNORE_CASE)

    fun parse(spoken: String): Parsed? {
        var t = spoken.trim().trimEnd('.', '!', '?')
        if (t.isEmpty()) return null

        var message: String? = null
        sayingSplit.find(t)?.let { m ->
            message = t.substring(m.range.last + 1).trim().ifEmpty { null }
            t = t.substring(0, m.range.first)
        }

        val isCall = callWords.containsMatchIn(t) || t.startsWith("phone ", ignoreCase = true)
        val action = if (isCall && message == null) Action.CALL else Action.MESSAGE
        var channel: Channel? = null
        appPattern.find(t)?.let { m ->
            val w = m.groupValues[1].lowercase()
            channel = when {
                w.contains("telegram") -> Channel.TELEGRAM
                w.contains("app") -> Channel.WHATSAPP
                // "phone" right after "call" is the verb, not the channel ("phone Anna").
                m.range.first == 0 && w == "phone" -> null
                else -> Channel.PHONE
            }
            if (channel != null) {
                // "Message Sebastian on WhatsApp, hello how are you": everything after the app is the message.
                val after = t.substring(m.range.last + 1).trim().trimStart(',', ':', '-').trim()
                val nameBefore = cleanName(t.substring(0, m.range.first))
                val afterIsFiller = Regex("""^(?:a\s+|an\s+|eine\s+)?(?:message|text|nachricht|sprachnachricht|voice)\b""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(after)
                if (message == null && action == Action.MESSAGE && nameBefore.isNotEmpty() && !afterIsFiller &&
                    after.split(Regex("""\s+""")).size >= 2
                ) {
                    message = after
                    t = t.substring(0, m.range.first)
                } else {
                    t = t.removeRange(m.range)
                }
            }
        }
        t = cleanName(t)
        if (t.isEmpty()) return null
        return Parsed(action, t, channel, message)
    }

    private val wantPrefix = Regex(
        """^(?:(?:hey|ok|okay|please|bitte)\s+)*(?:i\s+want\s+to|i'd\s+like\s+to|i\s+would\s+like\s+to|can\s+you|could\s+you|ich\s+(?:möchte|will|würde\s+gern(?:e)?)|kannst\s+du)\s+""",
        RegexOption.IGNORE_CASE
    )

    /** Strips command words around the name: "send a  message to Anna" -> "Anna". */
    private fun cleanName(raw: String): String {
        var t = raw.replace(Regex("""\s+"""), " ").trim().trimEnd(',', ':')
        t = wantPrefix.replace(t, "")
        t = leading.replace("$t ", "").trim()
        if (Regex("""^(?:send|message|text|write|tell|schreib\w*|sende?|nachricht)$""", RegexOption.IGNORE_CASE).matches(t)) return ""
        t = fillerAfterName.replace(t, "").trim()
        // "to Anna" / "an Anna"
        t = t.replace(Regex("""^(?:to|an)\s+""", RegexOption.IGNORE_CASE), "").trim()
        // German word order: "Sebastian eine Nachricht schreiben/schicken"
        t = t.replace(Regex("""\s+(?:eine\s+)?(?:nachricht|sprachnachricht)?\s*(?:schreiben|schicken|senden)$""", RegexOption.IGNORE_CASE), "").trim()
        return t
    }

    /** Lowercase without accents, for comparing names ("Müller" == "muller"). */
    fun fold(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("""\p{Mn}+"""), "")

    private val numberWords = mapOf(
        1 to listOf("1", "one", "first", "won", "eins", "erste", "ersten", "erster", "ein"),
        2 to listOf("2", "two", "second", "too", "to", "zwei", "zweite", "zweiten", "zweiter"),
        3 to listOf("3", "three", "third", "drei", "dritte", "dritten", "dritter"),
        4 to listOf("4", "four", "fourth", "for", "vier", "vierte", "vierten", "vierter"),
        5 to listOf("5", "five", "fifth", "fünf", "funf", "fünfte", "fünften"),
        6 to listOf("6", "six", "sixth", "sechs", "sechste", "sechsten"),
    )

    /** Turns "number two" / "die zweite" / "2" into 2, or null. */
    fun choice(spoken: String): Int? {
        val words = fold(spoken).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
        for (w in words.reversed()) {
            numberWords.entries.firstOrNull { w in it.value }?.let { return it.key }
        }
        return null
    }

    /** "WhatsApp" / "Telegram" / "normal" spoken as an answer. */
    fun channelAnswer(spoken: String): Channel? {
        val t = fold(spoken)
        return when {
            t.contains("telegram") -> Channel.TELEGRAM
            Regex("""whats ?app|what's ?app|watts ?app|what sap""").containsMatchIn(t) -> Channel.WHATSAPP
            Regex("""\b(phone|normal|regular|mobile|cell|handy|telefon|sms|anruf)\b""").containsMatchIn(t) -> Channel.PHONE
            else -> choice(spoken)?.let { null }
        }
    }

    fun isYes(spoken: String) =
        Regex("""\b(yes|yeah|yep|answer|accept|take it|pick up|ja|annehmen|abnehmen|rangehen|okay|ok)\b""", RegexOption.IGNORE_CASE).containsMatchIn(spoken)

    fun isNo(spoken: String) =
        Regex("""\b(no|nope|decline|reject|ignore|later|nein|ablehnen|später|wegdrücken)\b""", RegexOption.IGNORE_CASE).containsMatchIn(spoken)

    fun isCancel(spoken: String): Boolean =
        Regex("""\b(cancel|stop|never ?mind|abbrechen|stopp|vergiss es|nein|no)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(spoken)
}
