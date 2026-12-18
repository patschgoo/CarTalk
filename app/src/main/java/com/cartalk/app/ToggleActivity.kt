package com.cartalk.app

import android.app.Activity
import android.os.Bundle
import android.widget.Toast

/** Invisible screen behind the "On / off" shortcut (long-press the app icon). */
class ToggleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val on = !Prefs.isEnabled(this)
        Prefs.setEnabled(this, on)
        Toast.makeText(this, if (on) "CarTalk is on" else "CarTalk is off", Toast.LENGTH_SHORT).show()
        finish()
    }
}
