package com.cartalk.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton

/**
 * Reply panel at the bottom of the screen, so the map stays visible above it.
 * It starts listening right away, reads back what you said, and sends it after a short countdown.
 */
class ReplyActivity : AppCompatActivity(), RecognitionListener {

    companion object {
        private const val EXTRA_ID = "msg_id"
        fun intent(ctx: Context, id: Int): Intent =
            Intent(ctx, ReplyActivity::class.java)
                .putExtra(EXTRA_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    private lateinit var tvApp: TextView
    private lateinit var tvFrom: TextView
    private lateinit var tvMessage: TextView
    private lateinit var tvState: TextView
    private lateinit var tvDraft: TextView
    private lateinit var btnMic: MaterialButton
    private lateinit var btnSend: MaterialButton
    private lateinit var btnCancel: MaterialButton
    private lateinit var btnOpenChat: MaterialButton

    private val main = Handler(Looper.getMainLooper())
    private var msg: IncomingMessage? = null
    private var msgId = -1
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var draft: String? = null
    private var secondsLeft = 0
    private val tick = object : Runnable {
        override fun run() {
            if (secondsLeft <= 0) { send(); return }
            tvState.text = "Sending in $secondsLeft…  tap Cancel to stop"
            secondsLeft--
            main.postDelayed(this, 1000)
        }
    }

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening() else tvState.text = "Microphone permission is needed for voice replies."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reply)
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        window.setGravity(Gravity.BOTTOM)
        // Let touches above the panel go through to the map.
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        tvApp = findViewById(R.id.tvApp)
        tvFrom = findViewById(R.id.tvFrom)
        tvMessage = findViewById(R.id.tvMessage)
        tvState = findViewById(R.id.tvState)
        tvDraft = findViewById(R.id.tvDraft)
        btnMic = findViewById(R.id.btnMic)
        btnSend = findViewById(R.id.btnSend)
        btnCancel = findViewById(R.id.btnCancel)
        btnOpenChat = findViewById(R.id.btnOpenChat)

        btnMic.setOnClickListener { if (listening) stopListening() else startListening() }
        btnSend.setOnClickListener { send() }
        btnCancel.setOnClickListener { cancelCountdown(); tvState.text = "Not sent. Tap the mic to try again." }
        findViewById<View>(R.id.btnReadAgain).setOnClickListener {
            cancelCountdown()
            msg?.let { Speaker.get(this).announce(it) }
        }
        btnOpenChat.setOnClickListener {
            val m = msg ?: return@setOnClickListener
            if (ReplySender.openChat(this, m)) finish()
        }
        findViewById<View>(R.id.btnClose).setOnClickListener { finish() }

        load(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        load(intent)
    }

    private fun load(intent: Intent) {
        cancelCountdown()
        stopListening()
        draft = null
        tvDraft.text = ""
        btnSend.isEnabled = false

        val requested = intent.getIntExtra(EXTRA_ID, -1)
        msgId = if (requested > 0) requested else ReplyStore.latestId() ?: -1
        val m = ReplyStore.get(msgId)
        msg = m
        FloatingButton.hide()
        if (msgId > 0) Notifications.cancelPrompt(this, msgId)

        if (m == null) {
            tvApp.text = ""
            tvFrom.text = "No message yet"
            tvMessage.text = "When a message is read out loud, you can answer it from here."
            tvState.text = ""
            btnMic.isEnabled = false
            btnOpenChat.isEnabled = false
            return
        }
        tvApp.text = m.appLabel + (m.group?.let { " · $it" } ?: "")
        tvFrom.text = m.sender
        tvMessage.text = m.text
        btnOpenChat.isEnabled = m.openChat != null
        btnMic.isEnabled = m.canReply
        if (m.canReply) {
            startListening()
        } else {
            tvState.text = "${m.appLabel} doesn't allow quick replies. Use Open chat."
        }
    }

    private fun startListening() {
        if (msg?.canReply != true) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            tvState.text = "No speech recognition on this phone. Install or update the Google app."
            return
        }
        cancelCountdown()
        Speaker.get(this).stop()
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also {
            it.setRecognitionListener(this)
            it.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            })
        }
        listening = true
        btnMic.text = "■  Stop"
        tvState.text = "Listening… say your reply to ${msg?.sender}"
    }

    private fun stopListening() {
        recognizer?.stopListening()
        listening = false
        btnMic.text = "🎤  Speak reply"
    }

    private fun cancelCountdown() {
        main.removeCallbacks(tick)
    }

    private fun send() {
        cancelCountdown()
        val m = msg ?: return
        val text = draft?.trim().orEmpty()
        if (text.isEmpty()) return
        if (ReplySender.send(this, m, text)) {
            tvState.text = "Sent ✓"
            btnSend.isEnabled = false
            Speaker.get(this).say(listOf("Sent." to null))
            main.postDelayed({ finish() }, 1200)
        } else {
            tvState.text = "Couldn't send. Try Open chat."
            Speaker.get(this).say(listOf("Sorry, I couldn't send that." to null))
        }
    }

    // --- speech recognition callbacks ---

    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}

    override fun onEndOfSpeech() {
        listening = false
        btnMic.text = "🎤  Speak reply"
        tvState.text = "Got it…"
    }

    override fun onPartialResults(partialResults: Bundle?) {
        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let {
            tvDraft.text = it
        }
    }

    override fun onResults(results: Bundle?) {
        listening = false
        btnMic.text = "🎤  Speak again"
        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
        if (text.isNullOrEmpty()) {
            tvState.text = "I didn't catch that. Tap the mic to try again."
            return
        }
        draft = text
        tvDraft.text = text
        btnSend.isEnabled = true
        val delay = Prefs.autoSendSeconds(this)
        val m = msg ?: return
        if (delay <= 0) {
            tvState.text = "Tap Send to send it."
            Speaker.get(this).say(listOf("You said:" to null, text to LanguageGuess.localeFor(text), "Tap send to send it." to null))
            return
        }
        tvState.text = "Reading it back…"
        Speaker.get(this).say(
            listOf("Sending to ${m.sender}:" to null, text to LanguageGuess.localeFor(text)),
            onDone = {
                if (!isFinishing && draft == text) {
                    secondsLeft = delay
                    main.post(tick)
                }
            }
        )
    }

    override fun onError(error: Int) {
        listening = false
        btnMic.text = "🎤  Speak reply"
        tvState.text = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                "I didn't catch that. Tap the mic to try again."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "No internet for speech recognition. Tap the mic to try again."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed."
            else -> "Speech recognition stopped (code $error). Tap the mic to try again."
        }
    }

    override fun onDestroy() {
        cancelCountdown()
        recognizer?.destroy()
        recognizer = null
        super.onDestroy()
    }
}
