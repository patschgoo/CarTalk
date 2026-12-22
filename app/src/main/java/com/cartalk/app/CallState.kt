package com.cartalk.app

import android.content.Context
import android.media.AudioManager
import android.telephony.TelephonyManager

/** Knows whether you're on a phone or WhatsApp/Telegram call, so CarTalk doesn't talk over it. */
object CallState {
    private val chatCalls = mutableSetOf<String>()

    @Synchronized fun chatCallStarted(key: String) { chatCalls.add(key) }
    @Synchronized fun chatCallEnded(key: String) { chatCalls.remove(key) }
    @Synchronized private fun anyChatCall() = chatCalls.isNotEmpty()

    fun inCall(ctx: Context): Boolean {
        val audio = ctx.getSystemService(AudioManager::class.java)
        if (audio.mode == AudioManager.MODE_IN_CALL) return true
        val phoneBusy = try {
            @Suppress("DEPRECATION")
            ctx.getSystemService(TelephonyManager::class.java)?.callState?.let { it != TelephonyManager.CALL_STATE_IDLE } ?: false
        } catch (e: SecurityException) {
            false
        }
        if (phoneBusy) return true
        // Some phones stay in "communication" mode long after a call. Only trust it while a chat app shows a call.
        return audio.mode == AudioManager.MODE_IN_COMMUNICATION && anyChatCall()
    }
}
