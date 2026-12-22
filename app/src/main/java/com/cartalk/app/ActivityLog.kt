package com.cartalk.app

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A short list of what CarTalk did with recent notifications, shown in the app to explain
 * why something was or wasn't read. It stores only the time, the app name and the outcome:
 * never who wrote or what they wrote.
 */
object ActivityLog {
    private const val KEY = "activity_log"
    private const val MAX = 15

    fun add(ctx: Context, app: String, outcome: String) {
        val line = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date()) + "  " + app + ": " + outcome
        val sp = Prefs.sp(ctx)
        val old = sp.getString(KEY, "").orEmpty().lines().filter { it.isNotBlank() }
        sp.edit().putString(KEY, (listOf(line) + old).take(MAX).joinToString("\n")).apply()
    }

    fun lines(ctx: Context): List<String> =
        Prefs.sp(ctx).getString(KEY, "").orEmpty().lines().filter { it.isNotBlank() }

    fun clear(ctx: Context) = Prefs.sp(ctx).edit().remove(KEY).apply()
}
