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
    private const val KEY_BUBBLE_X = "bubble_fx"
    private const val KEY_BUBBLE_Y = "bubble_fy"
    private const val KEY_ON_DEVICE = "prefer_on_device"
    private const val KEY_ACCESS_TRIED = "access_tried"
    private const val KEY_ALWAYS_BUBBLE = "always_bubble"
    private const val KEY_CALLS = "announce_calls"

    fun sp(c: Context): SharedPreferences =
        c.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun isEnabled(c: Context) = sp(c).getBoolean(KEY_ENABLED, false)

    fun setEnabled(c: Context, on: Boolean) {
        if (isEnabled(c) == on) return
        sp(c).edit().putBoolean(KEY_ENABLED, on).putBoolean("on_by_car", false).apply()
        Notifications.updateStatus(c)
        TileService.requestListeningState(c, ComponentName(c, ToggleTileService::class.java))
        val speaker = Speaker.get(c)
        if (on) {
            speaker.say(listOf("CarTalk is on." to null))
            FloatingButton.showIdle(c, force = true)
        } else {
            speaker.stop()
            FloatingButton.hide()
            speaker.say(listOf("CarTalk is off." to null))
        }
    }

    fun selectedApps(c: Context): Set<String> =
        sp(c).getStringSet(KEY_APPS, null) ?: KnownApps.defaultSelected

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
    fun autoSendSeconds(c: Context) = sp(c).getInt(KEY_DELAY, 5)
    fun setAutoSendSeconds(c: Context, v: Int) = sp(c).edit().putInt(KEY_DELAY, v).apply()

    /** Floating button position as a fraction of the screen (0..1), so it survives rotation. Default: right edge, a bit below the middle. */
    fun bubblePos(c: Context): Pair<Float, Float> =
        sp(c).getFloat(KEY_BUBBLE_X, 1f) to sp(c).getFloat(KEY_BUBBLE_Y, 0.58f)

    fun setBubblePos(c: Context, fx: Float, fy: Float) =
        sp(c).edit().putFloat(KEY_BUBBLE_X, fx).putFloat(KEY_BUBBLE_Y, fy).apply()

    /** Use the phone's offline speech recognition when available, so your voice stays on the phone. */
    fun preferOnDevice(c: Context) = sp(c).getBoolean(KEY_ON_DEVICE, true)
    fun setPreferOnDevice(c: Context, v: Boolean) = sp(c).edit().putBoolean(KEY_ON_DEVICE, v).apply()

    fun accessTried(c: Context) = sp(c).getBoolean(KEY_ACCESS_TRIED, false)
    fun setAccessTried(c: Context) = sp(c).edit().putBoolean(KEY_ACCESS_TRIED, true).apply()

    /** Keep the floating mic button on screen the whole time CarTalk is on (for new messages and calls). */
    fun alwaysBubble(c: Context) = sp(c).getBoolean(KEY_ALWAYS_BUBBLE, true)
    fun setAlwaysBubble(c: Context, v: Boolean) = sp(c).edit().putBoolean(KEY_ALWAYS_BUBBLE, v).apply()

    fun announceCalls(c: Context) = sp(c).getBoolean(KEY_CALLS, true)
    fun setAnnounceCalls(c: Context, v: Boolean) = sp(c).edit().putBoolean(KEY_CALLS, v).apply()

    private const val KEY_CAR_DEVICES = "car_devices"
    private const val KEY_CAR_AUTO = "car_auto"
    private const val KEY_ON_BY_CAR = "on_by_car"

    /** Bluetooth addresses of the car(s) that switch CarTalk on and off. */
    fun carDevices(c: Context): Set<String> = sp(c).getStringSet(KEY_CAR_DEVICES, emptySet()) ?: emptySet()
    fun setCarDevices(c: Context, v: Set<String>) = sp(c).edit().putStringSet(KEY_CAR_DEVICES, HashSet(v)).apply()

    fun carAuto(c: Context) = sp(c).getBoolean(KEY_CAR_AUTO, false)
    fun setCarAuto(c: Context, v: Boolean) = sp(c).edit().putBoolean(KEY_CAR_AUTO, v).apply()

    /** True if the car switched CarTalk on, so leaving the car may switch it off again. */
    fun onByCar(c: Context) = sp(c).getBoolean(KEY_ON_BY_CAR, false)
    fun setOnByCar(c: Context, v: Boolean) = sp(c).edit().putBoolean(KEY_ON_BY_CAR, v).apply()

    /** After reading a message, ask "Reply?" and handle the whole reply by voice. */
    fun askToReply(c: Context) = sp(c).getBoolean("ask_to_reply", true)
    fun setAskToReply(c: Context, v: Boolean) = sp(c).edit().putBoolean("ask_to_reply", v).apply()

    /** Read group chats too, or only one-to-one chats. */
    fun readGroups(c: Context) = sp(c).getBoolean("read_groups", true)
    fun setReadGroups(c: Context, v: Boolean) = sp(c).edit().putBoolean("read_groups", v).apply()

    /** Press Send in WhatsApp/Telegram automatically for new messages (needs the Accessibility helper). Off by default. */
    fun autoSend(c: Context) = sp(c).getBoolean("auto_send", false)
    fun setAutoSend(c: Context, v: Boolean) = sp(c).edit().putBoolean("auto_send", v).apply()

    /** After auto-sending, go back to Google Maps. */
    fun backToMaps(c: Context) = sp(c).getBoolean("back_to_maps", true)
    fun setBackToMaps(c: Context, v: Boolean) = sp(c).edit().putBoolean("back_to_maps", v).apply()
}
