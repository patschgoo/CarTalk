package com.cartalk.app

import java.util.Locale

/** Picks a voice language from the writing system, so Korean or Chinese messages aren't read with an English voice. */
object LanguageGuess {
    fun localeFor(text: String): Locale? {
        var hangul = 0; var han = 0; var kana = 0; var cyrillic = 0; var arabic = 0
        var thai = 0; var greek = 0; var hebrew = 0; var latin = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val script = try { Character.UnicodeScript.of(cp) } catch (e: IllegalArgumentException) { continue }
            when (script) {
                Character.UnicodeScript.HANGUL -> hangul++
                Character.UnicodeScript.HAN -> han++
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> kana++
                Character.UnicodeScript.CYRILLIC -> cyrillic++
                Character.UnicodeScript.ARABIC -> arabic++
                Character.UnicodeScript.THAI -> thai++
                Character.UnicodeScript.GREEK -> greek++
                Character.UnicodeScript.HEBREW -> hebrew++
                Character.UnicodeScript.LATIN -> latin++
                else -> {}
            }
        }
        val counts = mapOf(
            "ko" to hangul, "zh" to han, "ja" to kana, "ru" to cyrillic, "ar" to arabic,
            "th" to thai, "el" to greek, "he" to hebrew,
        )
        if (kana > 0) return Locale.JAPANESE
        val best = counts.maxByOrNull { it.value } ?: return null
        if (best.value == 0 || best.value < latin) return null
        return when (best.key) {
            "ko" -> Locale.KOREAN
            "zh" -> Locale.SIMPLIFIED_CHINESE
            else -> Locale.forLanguageTag(best.key)
        }
    }
}
