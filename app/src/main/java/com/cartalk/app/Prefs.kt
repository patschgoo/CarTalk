package com.cartalk.app

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.service.quicksettings.TileService

object Prefs {
    private const val NAME = "cartalk"
    const val KEY_ENABLED = "enabled"
    private const val KEY_APPS = "apps"
    private const val KEY_SEEN = "seen_chat_apps"
    private const val KEY_AUTO = "auto_detect"
    private const val KEY_READ_CONTENT = "read_content"
    private const val KEY_RATE = "speech_rate"
    private const val KEY_DELAY = "auto_send_seconds"
    private const val KEY_BUBBLE_X = "bubble_x"
    private const val KEY_BUBBLE_Y = "bubble_y"

    fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun isEnabled(c: Context) = sp(c).getBoolean(KEY_ENABLED, false)

    fun setEnabled(c: Context, on: Boolean) {
        if (isEnabled(c) == on) return
        sp(c).edit().putBoolean(KEY_ENABLED, on).apply()
        Notifications.updateStatus(c)
        TileService.requestListeningState(c, ComponentName(c, ToggleTileService::class.java))
        val speaker = Speaker.get(c)
        if (on) {
            speaker.say(listOf("CarTalk is on." to null))
        } else {
            speaker.stop()
            FloatingButton.hide()
            speaker.say(listOf("CarTalk is off." to null))
        }
    }

    fun selectedApps(c: Context): Set<String> =
        sp(c).getStringSet(KEY_APPS, null) ?: KnownApps.packages.keys

    fun setAppSelected(c: Context, pkg: String, selected: Boolean) {
        val set = HashSet(selectedApps(c))
        if (selected) set.add(pkg) else set.remove(pkg)
        sp(c).edit().putStringSet(KEY_APPS, set).apply()
    }

    fun seenChatApps(c: Context): Set<String> = sp(c).getStringSet(KEY_SEEN, emptySet()) ?: emptySet()

    fun markSeenChatApp(c: Context, pkg: String) {
        val seen = seenChatApps(c)
        if (pkg in seen) return
        sp(c).edit().putStringSet(KEY_SEEN, HashSet(seen).apply { add(pkg) }).apply()
    }

    fun autoDetect(c: Context) = sp(c).getBoolean(KEY_AUTO, false)
    fun setAutoDetect(c: Context, v: Boolean) = sp(c).edit().putBoolean(KEY_AUTO, v).apply()

    fun readContent(c: Context) = sp(c).getBoolean(KEY_READ_CONTENT, true)
    fun setReadContent(c: Context, v: Boolean) = sp(c).edit().putBoolean(KEY_READ_CONTENT, v).apply()

    fun speechRate(c: Context) = sp(c).getFloat(KEY_RATE, 1.0f)
    fun setSpeechRate(c: Context, v: Float) = sp(c).edit().putFloat(KEY_RATE, v).apply()

    /** Seconds before a dictated reply is sent on its own. 0 = only send when Send is tapped. */
    fun autoSendSeconds(c: Context) = sp(c).getInt(KEY_DELAY, 4)
    fun setAutoSendSeconds(c: Context, v: Int) = sp(c).edit().putInt(KEY_DELAY, v).apply()

    fun bubblePos(c: Context): Pair<Int, Int> =
        sp(c).getInt(KEY_BUBBLE_X, 24) to sp(c).getInt(KEY_BUBBLE_Y, 600)

    fun setBubblePos(c: Context, x: Int, y: Int) =
        sp(c).edit().putInt(KEY_BUBBLE_X, x).putInt(KEY_BUBBLE_Y, y).apply()
}
