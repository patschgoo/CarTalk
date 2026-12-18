package com.cartalk.app

import android.Manifest
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton

/**
 * Incoming call panel: says who is calling, then listens for "answer" or "decline".
 * Works for normal phone calls and for WhatsApp / Telegram calls.
 */
class CallActivity : AppCompatActivity() {

    class IncomingCall(
        val key: String,
        val caller: String,
        /** "phone", "WhatsApp", … */
        val via: String,
        val answer: PendingIntent?,
        val decline: PendingIntent?,
    ) {
        val isPhone get() = answer == null && decline == null
    }

    companion object {
        private var call: IncomingCall? = null
        private var current: CallActivity? = null
        private val main = Handler(Looper.getMainLooper())

        fun show(ctx: Context, c: IncomingCall) {
            main.post {
                if (call?.key == c.key) return@post
                call = c
                val app = ctx.applicationContext
                val who = "${c.caller}${if (c.isPhone) "" else " on ${c.via}"}"
                current?.let { it.bind(); return@post }
                // Starting a screen from the background needs the floating-button permission.
                if (FloatingButton.canShow(app)) {
                    try {
                        app.startActivity(
                            Intent(app, CallActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        )
                        return@post
                    } catch (_: Exception) {
                    }
                }
                Speaker.get(app).say(listOf("Call from $who." to null), flush = true, priority = true)
            }
        }

        /** The call stopped ringing (answered elsewhere, missed or ended). */
        fun dismiss(key: String?) {
            main.post {
                if (key != null && call?.key != key) return@post
                call = null
                current?.finish()
            }
        }
    }

    private lateinit var tvCaller: TextView
    private lateinit var tvState: TextView
    private lateinit var voice: VoiceInput
    private val listenFallback = Runnable { listen() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_call)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        applyWindowLayout()
        tvCaller = findViewById(R.id.tvCaller)
        tvState = findViewById(R.id.tvState)
        findViewById<MaterialButton>(R.id.btnAnswer).setOnClickListener { answer() }
        findViewById<MaterialButton>(R.id.btnDecline).setOnClickListener { decline() }
        voice = VoiceInput(
            this,
            onPartial = {},
            onResult = { text ->
                when {
                    text == null -> tvState.text = "Tap Answer or Decline."
                    ComposeCommand.isNo(text) -> decline()
                    ComposeCommand.isYes(text) -> answer()
                    else -> { tvState.text = "Say \"answer\" or \"decline\"."; listen() }
                }
            },
            onFailed = { tvState.text = "Tap Answer or Decline." },
        )
        current = this
        bind()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyWindowLayout()
    }

    private fun applyWindowLayout() {
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            window.setLayout((400 * resources.displayMetrics.density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.END or Gravity.BOTTOM)
        } else {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.BOTTOM)
        }
    }

    /** Fills in the caller and announces them. Caller names are only shown and spoken, never stored. */
    fun bind() {
        val c = call ?: run { finish(); return }
        tvCaller.text = c.caller
        tvState.text = "Incoming ${if (c.isPhone) "call" else "${c.via} call"} · say \"answer\" or \"decline\""
        voice.cancel()
        main.removeCallbacks(listenFallback)
        val who = if (c.isPhone) "Call from ${c.caller}." else "${c.via} call from ${c.caller}."
        Speaker.get(this).say(listOf(who to null, "Answer or decline?" to null), flush = true, priority = true, onDone = {
            main.post { main.removeCallbacks(listenFallback); listen() }
        })
        main.postDelayed(listenFallback, 6000)
    }

    private fun listen() {
        if (isFinishing) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (voice.available()) voice.start(short = true)
    }

    private fun answer() {
        val c = call ?: run { finish(); return }
        voice.cancel()
        Speaker.get(this).interrupt()
        val ok = if (c.isPhone) {
            if (granted(Manifest.permission.ANSWER_PHONE_CALLS)) {
                try { getSystemService(TelecomManager::class.java).acceptRingingCall(); true } catch (e: SecurityException) { false }
            } else false
        } else fire(c.answer)
        if (ok) finish() else tvState.text = "Couldn't answer. Use your phone's Answer button."
    }

    private fun decline() {
        val c = call ?: run { finish(); return }
        voice.cancel()
        Speaker.get(this).interrupt()
        val ok = if (c.isPhone) {
            if (granted(Manifest.permission.ANSWER_PHONE_CALLS) && Build.VERSION.SDK_INT >= 28) {
                try {
                    @Suppress("DEPRECATION")
                    getSystemService(TelecomManager::class.java).endCall()
                } catch (e: SecurityException) { false }
            } else false
        } else fire(c.decline)
        if (ok) finish() else tvState.text = "Couldn't decline. Use your phone's Decline button."
    }

    private fun fire(pi: PendingIntent?): Boolean {
        pi ?: return false
        val options = if (Build.VERSION.SDK_INT >= 34) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
        } else null
        return try { pi.send(this, 0, null, null, null, null, options); true } catch (e: PendingIntent.CanceledException) { false }
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    override fun onDestroy() {
        main.removeCallbacks(listenFallback)
        voice.destroy()
        if (current === this) current = null
        super.onDestroy()
    }
}
