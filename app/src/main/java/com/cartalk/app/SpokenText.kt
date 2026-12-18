package com.cartalk.app

import java.net.URI

/**
 * Makes message text pleasant and safe to hear: hides login/verification codes, says "a link to x"
 * instead of spelling URLs, drops repeated emoji and formatting marks, and shortens very long messages.
 */
object SpokenText {
    private const val MAX_CHARS = 300

    private val url = Regex("""(https?://|www\.)\S+""", RegexOption.IGNORE_CASE)
    private val codeContext = Regex(
        """(code|otp|passcode|password|passwort|kennwort|pin\b|tan\b|verif|bestätigung|login|sign.?in|anmelde|인증|비밀번호|验证码|驗證碼|校验码|認証|確認コード)""",
        RegexOption.IGNORE_CASE
    )
    private val codeDigits = Regex("""(?<!\d)\d(?:[ \-]?\d){3,9}(?!\d)""")
    private val formatting = Regex("""(?<![\p{L}\p{N}])[*_~]+|[*_~]+(?![\p{L}\p{N}])""")

    fun clean(text: String): String {
        var t = url.replace(text) { m -> host(m.value)?.let { "a link to $it" } ?: "a link" }
        if (codeContext.containsMatchIn(t)) t = codeDigits.replace(t, "a code")
        t = formatting.replace(t, "")
        t = tameEmoji(t)
        t = t.replace(Regex("""\s+"""), " ").trim()
        if (t.length > MAX_CHARS) {
            val cut = t.lastIndexOf(' ', MAX_CHARS).takeIf { it > MAX_CHARS / 2 } ?: MAX_CHARS
            t = t.substring(0, cut) + "… The message continues. Open the chat to read the rest."
        }
        return t
    }

    /** True if the text looks like a login or verification code message. */
    fun looksLikeCode(text: String) = codeContext.containsMatchIn(text) && codeDigits.containsMatchIn(text)

    private fun host(link: String): String? = try {
        val withScheme = if (link.startsWith("www.", ignoreCase = true)) "https://$link" else link
        URI(withScheme.trimEnd('.', ',', ')', '!', '?')).host?.removePrefix("www.")
    } catch (e: Exception) {
        null
    }

    private fun isEmoji(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x2B00..0x2BFF ||
            Character.getType(cp) == Character.OTHER_SYMBOL.toInt()

    /** Keeps at most 3 emoji, never the same one twice in a row, and drops joiners and skin tones. */
    private fun tameEmoji(text: String): String {
        val out = StringBuilder()
        var lastEmoji = -1
        var count = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp == 0x200D || cp == 0xFE0F || cp in 0x1F3FB..0x1F3FF -> {}
                isEmoji(cp) -> {
                    if (cp != lastEmoji && count < 3) {
                        out.append(' ').appendCodePoint(cp).append(' ')
                        count++
                    }
                    lastEmoji = cp
                }
                else -> {
                    if (!Character.isWhitespace(cp)) lastEmoji = -1
                    out.appendCodePoint(cp)
                }
            }
        }
        return out.toString()
    }
}
