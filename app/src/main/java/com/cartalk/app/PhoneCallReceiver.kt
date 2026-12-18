package com.cartalk.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager

/** Announces normal incoming phone calls while CarTalk is on. */
class PhoneCallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        if (!Prefs.isEnabled(context) || !Prefs.announceCalls(context)) return
        when (intent.getStringExtra(TelephonyManager.EXTRA_STATE)) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                @Suppress("DEPRECATION")
                val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                // Android sends this twice; wait for the copy that has the number.
                if (number == null) return
                val name = Contacts.nameFor(context, number) ?: "an unknown number"
                CallActivity.show(context, CallActivity.IncomingCall("phone", name, "phone", null, null))
            }
            TelephonyManager.EXTRA_STATE_IDLE, TelephonyManager.EXTRA_STATE_OFFHOOK -> CallActivity.dismiss("phone")
        }
    }
}
