package com.cartalk.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import java.util.Locale

/** Finds people in the phone's own contacts. Nothing leaves the phone. */
object Contacts {

    private const val WA_MIME = "vnd.android.cursor.item/vnd.com.whatsapp.profile"
    private const val TG_MIME = "vnd.android.cursor.item/vnd.org.telegram.messenger.android.profile"
    const val WA_CALL_MIME = "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
    const val TG_CALL_MIME = "vnd.android.cursor.item/vnd.org.telegram.messenger.android.call"

    class Candidate(
        val contactId: Long,
        val name: String,
        val digits: String,
        /** Number WhatsApp itself uses for this person, if WhatsApp shares it with the contacts app. */
        val whatsappDigits: String?,
        val hasWhatsApp: Boolean,
        val hasTelegram: Boolean,
        /** Contacts-app rows that start a WhatsApp / Telegram voice call directly. */
        val whatsappCallRow: Long?,
        val telegramCallRow: Long?,
    ) {
        /** Last 4 digits, to tell two people with the same name apart without showing the whole number. */
        val hint get() = "…" + digits.takeLast(4)

        fun has(channel: Channel) = when (channel) {
            Channel.PHONE -> true
            Channel.WHATSAPP -> hasWhatsApp
            Channel.TELEGRAM -> hasTelegram
        }
    }

    fun hasPermission(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /**
     * Finds contacts whose name matches what was said. If WhatsApp or Telegram share their contact list
     * with the phone, those tell us who has an account; otherwise we assume anyone might, if the app is installed.
     */
    fun search(ctx: Context, spokenName: String): List<Candidate> {
        if (!hasPermission(ctx)) return emptyList()
        val tokens = ComposeCommand.fold(spokenName).split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()

        val wa = appAccounts(ctx, WA_MIME)
        val tg = appAccounts(ctx, TG_MIME)
        val waCalls = callRows(ctx, WA_CALL_MIME)
        val tgCalls = callRows(ctx, TG_CALL_MIME)
        val waInstalled = AppCheck.installed(ctx, Channel.WHATSAPP) != null
        val tgInstalled = AppCheck.installed(ctx, Channel.TELEGRAM) != null

        val country = country(ctx)
        val best = HashMap<Long, Pair<Int, Candidate>>()
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE,
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1) ?: continue
                val score = matchScore(tokens, name)
                if (score <= 0) continue
                val digits = toDigits(c.getString(3), c.getString(2), country) ?: continue
                val mobileBonus = if (c.getInt(4) == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE) 1 else 0
                val total = score * 10 + mobileBonus
                val prev = best[id]
                if (prev == null || total > prev.first) {
                    best[id] = total to Candidate(
                        contactId = id,
                        name = name,
                        digits = digits,
                        whatsappDigits = wa[id]?.takeIf { it.isNotEmpty() },
                        hasWhatsApp = waInstalled && (wa.isEmpty() || id in wa),
                        hasTelegram = tgInstalled && (tg.isEmpty() || id in tg),
                        whatsappCallRow = waCalls[id],
                        telegramCallRow = tgCalls[id],
                    )
                }
            }
        }
        return best.values.sortedWith(compareByDescending<Pair<Int, Candidate>> { it.first }.thenBy { it.second.name })
            .map { it.second }
            .take(6)
    }

    /** Name for a phone number, for announcing incoming calls. */
    fun nameFor(ctx: Context, number: String?): String? {
        if (number.isNullOrBlank() || !hasPermission(ctx)) return null
        val uri = android.net.Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(number))
        return try {
            ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun callRows(ctx: Context, mime: String): Map<Long, Long> {
        val out = HashMap<Long, Long>()
        try {
            ctx.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.Data._ID),
                "${ContactsContract.Data.MIMETYPE} = ?", arrayOf(mime), null
            )?.use { c -> while (c.moveToNext()) out.putIfAbsent(c.getLong(0), c.getLong(1)) }
        } catch (_: Exception) {
        }
        return out
    }

    /** contactId -> phone digits from the chat app's own contact entries (empty string if unknown). */
    private fun appAccounts(ctx: Context, mime: String): Map<Long, String> {
        val out = HashMap<Long, String>()
        try {
            ctx.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data.CONTACT_ID, ContactsContract.Data.DATA1, ContactsContract.Data.DATA3),
                "${ContactsContract.Data.MIMETYPE} = ?", arrayOf(mime), null
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    // WhatsApp stores "4917612345678@s.whatsapp.net" in DATA1.
                    val d1 = c.getString(1).orEmpty()
                    val digits = if (d1.contains("@s.whatsapp.net")) d1.substringBefore('@').filter { it.isDigit() } else ""
                    if (digits.isNotEmpty() || id !in out) out[id] = digits
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    /** 2 = every spoken word starts a word in the name exactly, 1 = close enough (one typo), 0 = no match. */
    private fun matchScore(tokens: List<String>, name: String): Int {
        val words = ComposeCommand.fold(name).split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
        var exact = true
        for (t in tokens) {
            when {
                words.any { it == t || it.startsWith(t) } -> {}
                t.length >= 4 && words.any { closeEnough(it, t) } -> exact = false
                else -> return 0
            }
        }
        return if (exact) 2 else 1
    }

    private fun closeEnough(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length] <= 1
    }

    private fun country(ctx: Context): String {
        val tm = ctx.getSystemService(TelephonyManager::class.java)
        return (tm?.simCountryIso?.takeIf { it.isNotBlank() }
            ?: tm?.networkCountryIso?.takeIf { it.isNotBlank() }
            ?: Locale.getDefault().country).uppercase(Locale.ROOT)
    }

    private fun toDigits(normalized: String?, raw: String?, country: String): String? {
        val e164 = normalized?.takeIf { it.startsWith("+") }
            ?: raw?.let { PhoneNumberUtils.formatNumberToE164(it, country) }
            ?: raw?.takeIf { it.trim().startsWith("+") || it.trim().startsWith("00") }
        val digits = e164?.filter { it.isDigit() }?.removePrefix("00") ?: return null
        return digits.takeIf { it.length >= 7 }
    }
}
