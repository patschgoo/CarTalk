package com.cartalk.app

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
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
 * Reply panel at the bottom of the screen (on the right side in landscape), so the map stays visible.
 * It starts listening right away, reads back what you said, and sends it after a short countdown.
 */
class ReplyActivity : AppCompatActivity(), RecognitionListener {

    companion object {
        private const val EXTRA_ID = "msg_id"
        private const val EXTRA_KEY = "conversation_key"
        private const val EXTRA_ASK = "ask_first"

        /** True while the panel is on screen. New messages then wait instead of interrupting. */
        @Volatile var visible = false
            private set
        private var current: ReplyActivity? = null

        /** [ask] = opened right after a message was read: ask "Reply?" first and close quietly on no answer. */
        fun intent(ctx: Context, id: Int, conversationKey: String?, ask: Boolean = false): Intent =
            Intent(ctx, ReplyActivity::class.java)
                .putExtra(EXTRA_ID, id)
                .putExtra(EXTRA_KEY, conversationKey)
                .putExtra(EXTRA_ASK, ask)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun onNewMessage(id: Int, m: IncomingMessage) {
            Handler(Looper.getMainLooper()).post { current?.newMessageArrived(id, m) }
        }
    }

    private enum class Mode { IDLE, LISTENING, DRAFT }

    /** What the microphone is listening for right now. */
    private enum class Purpose { ASK, DICTATE, CONFIRM }

    private lateinit var tvHeader: TextView
    private lateinit var tvMessage: TextView
    private lateinit var tvMore: TextView
    private lateinit var tvState: TextView
    private lateinit var tvDraft: TextView
    private lateinit var btnMic: MaterialButton
    private lateinit var rowDecision: View
    private lateinit var btnSend: MaterialButton
    private lateinit var btnCancel: MaterialButton
    private lateinit var btnOpenChat: MaterialButton

    private val main = Handler(Looper.getMainLooper())
    private var msg: IncomingMessage? = null
    private var msgId = -1
    private var purpose = Purpose.DICTATE
    private var askMode = false
    private var touched = false
    private var sent = false
    private val askFallback = Runnable { startListening(Purpose.ASK) }
    private var recognizer: SpeechRecognizer? = null
    private var recognizerOnDevice = false
    private var mode = Mode.IDLE
    private var draft: String? = null
    private var secondsLeft = 0
    private var busyRetried = false
    private var newWhileOpen: Pair<Int, IncomingMessage>? = null
    private var newCount = 0
    private var tones: ToneGenerator? = null

    private val tick = object : Runnable {
        override fun run() {
            if (secondsLeft <= 0) { send(); return }
            btnSend.text = "Send ($secondsLeft)"
            tvState.text = "Sending in $secondsLeft…"
            secondsLeft--
            main.postDelayed(this, 1000)
        }
    }

    /** If the read-back never reports that it finished, start the countdown anyway. */
    private val readbackFallback = Runnable { startCountdown() }

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening() else tvState.text = "Microphone permission is needed for voice replies."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reply)
        // Let touches outside the panel go through to the map.
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyWindowLayout()

        tvHeader = findViewById(R.id.tvHeader)
        tvMessage = findViewById(R.id.tvMessage)
        tvMore = findViewById(R.id.tvMore)
        tvState = findViewById(R.id.tvState)
        tvDraft = findViewById(R.id.tvDraft)
        btnMic = findViewById(R.id.btnMic)
        rowDecision = findViewById(R.id.rowDecision)
        btnSend = findViewById(R.id.btnSend)
        btnCancel = findViewById(R.id.btnCancel)
        btnOpenChat = findViewById(R.id.btnOpenChat)

        btnMic.setOnClickListener { if (mode == Mode.LISTENING) stopListening() else startListening() }
        btnSend.setOnClickListener { send() }
        btnCancel.setOnClickListener { dontSend() }
        findViewById<View>(R.id.btnReadAgain).setOnClickListener {
            cancelCountdown()
            msg?.let { Speaker.get(this).say(listOf(SpokenText.clean(it.text) to LanguageGuess.localeFor(it.text)), flush = true, priority = true) }
        }
        btnOpenChat.setOnClickListener {
            val m = msg ?: return@setOnClickListener
            if (ReplySender.openChat(this, m)) finish()
        }
        findViewById<View>(R.id.btnClose).setOnClickListener { finish() }
        tvMore.setOnClickListener {
            val (id, m) = newWhileOpen ?: return@setOnClickListener
            load(ReplyActivity.intent(this, id, m.conversationKey))
        }

        tones = try { ToneGenerator(AudioManager.STREAM_MUSIC, 70) } catch (e: RuntimeException) { null }
        load(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyWindowLayout()
    }

    /** Bottom panel in portrait; a side panel on the right in landscape (Maps keeps its turn card on the left). */
    private fun applyWindowLayout() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (landscape) {
            val width = (400 * resources.displayMetrics.density).toInt()
            window.setLayout(width, ViewGroup.LayoutParams.MATCH_PARENT)
            window.setGravity(Gravity.END or Gravity.BOTTOM)
        } else {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.BOTTOM)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        load(intent)
    }

    override fun onStart() {
        super.onStart()
        visible = true
        current = this
        Speaker.get(this).setHold(true)
    }

    override fun onStop() {
        visible = false
        if (current === this) current = null
        // Leaving the panel never sends anything.
        cancelCountdown()
        recognizer?.cancel()
        setMode(if (draft != null) Mode.DRAFT else Mode.IDLE)
        main.removeCallbacks(askFallback)
        Speaker.get(this).setHold(false)
        val pending = newWhileOpen
        val unanswered = msg?.takeIf { !sent && it.canReply }
        when {
            pending != null -> {
                Notifications.showPrompt(this, pending.first, pending.second)
                FloatingButton.show(this, pending.first, pending.second)
            }
            // Closed without replying: keep the mic button for this message for a while.
            unanswered != null && msgId > 0 -> FloatingButton.show(this, msgId, unanswered)
            else -> FloatingButton.showIdle(this)
        }
        newWhileOpen = null
        newCount = 0
        super.onStop()
    }

    override fun onDestroy() {
        cancelCountdown()
        recognizer?.destroy()
        recognizer = null
        tones?.release()
        super.onDestroy()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        touched = true
    }

    private fun load(intent: Intent) {
        cancelCountdown()
        recognizer?.cancel()
        main.removeCallbacks(askFallback)
        askMode = intent.getBooleanExtra(EXTRA_ASK, false)
        touched = false
        sent = false
        draft = null
        tvDraft.text = ""
        newWhileOpen = null
        newCount = 0
        tvMore.visibility = View.GONE

        val id = intent.getIntExtra(EXTRA_ID, -1)
        val key = intent.getStringExtra(EXTRA_KEY)
        val latest = if (id > 0) null else ReplyStore.latest()
        var m: IncomingMessage? = if (id > 0) ReplyStore.get(id) else latest?.second
        msgId = if (id > 0) id else latest?.first ?: -1
        // Only use the stored message if it really belongs to the chat this button was for.
        if (m != null && key != null && m.conversationKey != key) m = null
        if (m == null && key != null) {
            m = MessageListenerService.findLive(key)?.also { msgId = ReplyStore.put(it) }
        }
        msg = m
        FloatingButton.hide()
        m?.let { Notifications.cancelPrompt(this, it.conversationKey) }

        if (m == null) {
            tvHeader.text = "No message to answer"
            tvMessage.text = "When a message is read out loud, you can answer it from here."
            tvState.text = ""
            btnMic.isEnabled = false
            btnOpenChat.visibility = View.GONE
            setMode(Mode.IDLE)
            return
        }
        tvHeader.text = buildString {
            append(m.sender)
            m.group?.let { append(" · ").append(it) }
            append(" · ").append(m.appLabel)
        }
        tvMessage.text = m.text
        btnOpenChat.visibility = if (m.openChat != null) View.VISIBLE else View.GONE
        btnMic.isEnabled = m.canReply
        setMode(Mode.IDLE)
        when {
            !m.canReply -> tvState.text = "${m.appLabel} doesn't allow quick replies. Use Open chat when you've stopped."
            isLocked() -> tvState.text = "Unlock your phone to reply."
            askMode -> askToReply()
            else -> startListening()
        }
    }

    /** Asks "Reply?" out loud and listens for yes / no. Silence closes the panel. */
    private fun askToReply() {
        val m = msg ?: return
        tvState.text = "Reply to ${m.sender}? Say \"yes\" or \"no\"."
        main.removeCallbacks(askFallback)
        Speaker.get(this).say(listOf("Reply?" to null), priority = true, onDone = {
            main.post { main.removeCallbacks(askFallback); if (!isFinishing) startListening(Purpose.ASK) }
        })
        main.postDelayed(askFallback, 8000)
    }

    /** Opened automatically and nobody answered: close without a fuss. */
    private fun closeQuietly() {
        if (touched) {
            setMode(Mode.IDLE)
            tvState.text = "Tap the mic to reply."
            return
        }
        finish()
    }

    private val yesReply = Regex("""\b(reply|respond|antwort\w*|answer)\b""", RegexOption.IGNORE_CASE)
    private val sendWords = Regex("""\b(send|send it|yes|yeah|ok|okay|go|senden|abschicken|schick\w*|ja|los)\b""", RegexOption.IGNORE_CASE)
    private val changeWords = Regex("""\b(change|again|redo|edit|ändern|nochmal|noch mal|neu)\b""", RegexOption.IGNORE_CASE)
    private val repeatWords = Regex("""\b(repeat|read again|what|wiederhol\w*|nochmal vorlesen)\b""", RegexOption.IGNORE_CASE)

    private fun isLocked() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun setMode(newMode: Mode) {
        mode = newMode
        when (newMode) {
            Mode.IDLE -> {
                btnMic.visibility = View.VISIBLE
                rowDecision.visibility = View.GONE
                btnMic.text = if (draft == null) "Speak reply" else "Speak again"
                btnMic.setIconResource(R.drawable.ic_mic)
                btnMic.setBackgroundTintList(ContextCompat.getColorStateList(this, R.color.btn_brand))
            }
            Mode.LISTENING -> {
                btnMic.visibility = View.VISIBLE
                rowDecision.visibility = View.GONE
                btnMic.text = "Listening… tap to stop"
                btnMic.setIconResource(R.drawable.ic_stop)
                btnMic.setBackgroundTintList(ContextCompat.getColorStateList(this, R.color.btn_stop))
            }
            Mode.DRAFT -> {
                btnMic.visibility = View.GONE
                rowDecision.visibility = View.VISIBLE
                btnSend.text = "Send"
                btnSend.isEnabled = !draft.isNullOrBlank()
            }
        }
    }

    private fun newMessageArrived(id: Int, m: IncomingMessage) {
        newWhileOpen = id to m
        newCount++
        tvMore.text = if (newCount == 1) "New message from ${m.sender} (tap to switch)" else "$newCount new messages (tap to see the latest)"
        tvMore.visibility = View.VISIBLE
    }

    private fun startListening(purpose: Purpose = Purpose.DICTATE) {
        val m = msg ?: return
        if (!m.canReply) return
        if (isLocked()) { tvState.text = "Unlock your phone to reply."; return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            tvState.text = "No speech recognition on this phone. Install or update the Google app."
            return
        }
        this.purpose = purpose
        if (purpose != Purpose.CONFIRM) {
            cancelCountdown()
            Speaker.get(this).interrupt()
        }
        if (purpose == Purpose.DICTATE) {
            draft = null
            tvDraft.text = ""
        }
        val r = recognizer ?: createRecognizer().also { recognizer = it }
        r.cancel()
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            if (Prefs.preferOnDevice(this@ReplyActivity)) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            if (purpose != Purpose.DICTATE) putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
        })
        when (purpose) {
            Purpose.DICTATE -> { setMode(Mode.LISTENING); tvState.text = "Say your reply to ${m.sender}" }
            Purpose.ASK -> { setMode(Mode.LISTENING); tvState.text = "Reply to ${m.sender}? Say \"yes\" or \"no\"." }
            Purpose.CONFIRM -> {}
        }
    }

    /** Prefers the phone's offline recognizer so your voice stays on the phone. */
    private fun createRecognizer(): SpeechRecognizer {
        val useOnDevice = Prefs.preferOnDevice(this) && Build.VERSION.SDK_INT >= 31 &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
        recognizerOnDevice = useOnDevice
        val r = if (useOnDevice && Build.VERSION.SDK_INT >= 31) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        } else {
            SpeechRecognizer.createSpeechRecognizer(this)
        }
        r.setRecognitionListener(this)
        return r
    }

    private fun stopListening() {
        recognizer?.stopListening()
    }

    private fun cancelCountdown() {
        main.removeCallbacks(tick)
        main.removeCallbacks(readbackFallback)
        if (::btnSend.isInitialized) btnSend.text = "Send"
    }

    private fun startCountdown() {
        main.removeCallbacks(readbackFallback)
        if (isFinishing || mode != Mode.DRAFT || draft.isNullOrBlank()) return
        secondsLeft = Prefs.autoSendSeconds(this)
        main.removeCallbacks(tick)
        main.post(tick)
        // Listen for "send" / "cancel" / "change" while counting down.
        if (Prefs.askToReply(this)) startListening(Purpose.CONFIRM)
    }

    private fun dontSend() {
        cancelCountdown()
        recognizer?.cancel()
        draft = null
        tvDraft.text = ""
        setMode(Mode.IDLE)
        tvState.text = "Not sent. Tap the mic to try again."
    }

    private fun send() {
        cancelCountdown()
        recognizer?.cancel()
        val m = msg ?: return
        val text = draft?.trim().orEmpty()
        if (text.isEmpty()) return
        if (isLocked()) {
            tvState.text = "Unlock your phone to send."
            return
        }
        if (ReplySender.send(this, m, text)) {
            sent = true
            tvState.text = "Sent ✓"
            btnSend.isEnabled = false
            btnCancel.isEnabled = false
            Speaker.get(this).say(listOf("Sent." to null), priority = true)
            main.postDelayed({ finish() }, 1200)
        } else {
            tvState.text = "Couldn't send. Open the chat when you've stopped."
            Speaker.get(this).say(listOf("Sorry, I couldn't send that." to null), priority = true)
        }
    }

    // --- speech recognition callbacks ---

    override fun onReadyForSpeech(params: Bundle?) {
        tones?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
    }

    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {
        if (mode == Mode.LISTENING) btnMic.alpha = (0.75f + (rmsdB.coerceIn(0f, 10f) / 40f))
    }
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}

    override fun onEndOfSpeech() {
        btnMic.alpha = 1f
        tones?.startTone(ToneGenerator.TONE_PROP_ACK, 120)
        tvState.text = "Got it…"
    }

    override fun onPartialResults(partialResults: Bundle?) {
        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let {
            tvDraft.text = it
        }
    }

    override fun onResults(results: Bundle?) {
        btnMic.alpha = 1f
        busyRetried = false
        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
        when (purpose) {
            Purpose.ASK -> { onAskAnswer(text); return }
            Purpose.CONFIRM -> { onConfirmAnswer(text); return }
            Purpose.DICTATE -> {}
        }
        if (text.isNullOrEmpty()) {
            setMode(Mode.IDLE)
            tvState.text = "I didn't catch that. Tap the mic to try again."
            return
        }
        val m = msg ?: return
        draft = text
        tvDraft.text = text
        setMode(Mode.DRAFT)
        val delay = Prefs.autoSendSeconds(this)
        val spokenText = text to LanguageGuess.localeFor(text)
        if (delay <= 0) {
            tvState.text = "Check it, then tap Send."
            Speaker.get(this).say(listOf("You said:" to null, spokenText), priority = true)
            return
        }
        tvState.text = "Reading it back…"
        val voiceHint = if (Prefs.askToReply(this)) listOf("Say cancel to stop." to null) else emptyList()
        Speaker.get(this).say(
            listOf("Sending to ${m.sender}:" to null, spokenText) + voiceHint,
            priority = true,
            onDone = { main.post { if (draft == text) startCountdown() } }
        )
        main.postDelayed(readbackFallback, 12_000)
    }

    private fun onAskAnswer(text: String?) {
        val m = msg ?: return
        when {
            text == null -> closeQuietly()
            ComposeCommand.isNo(text) || ComposeCommand.isCancel(text) -> {
                Speaker.get(this).say(listOf("Okay." to null), priority = true)
                closeQuietly()
            }
            repeatWords.containsMatchIn(text) -> {
                Speaker.get(this).say(
                    listOf(SpokenText.clean(m.text) to LanguageGuess.localeFor(m.text)), priority = true,
                    onDone = { main.post { askToReply() } }
                )
            }
            ComposeCommand.isYes(text) || yesReply.containsMatchIn(text) -> startListening(Purpose.DICTATE)
            // More than a couple of words: they just said their reply straight away.
            text.split(Regex("""\s+""")).size >= 3 -> {
                purpose = Purpose.DICTATE
                onResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) })
            }
            else -> closeQuietly()
        }
    }

    private fun onConfirmAnswer(text: String?) {
        if (text == null || mode != Mode.DRAFT) return
        when {
            ComposeCommand.isCancel(text) || ComposeCommand.isNo(text) -> {
                dontSend()
                Speaker.get(this).say(listOf("Not sent." to null), priority = true)
            }
            changeWords.containsMatchIn(text) -> startListening(Purpose.DICTATE)
            sendWords.containsMatchIn(text) -> send()
        }
    }

    override fun onError(error: Int) {
        btnMic.alpha = 1f
        if (purpose == Purpose.ASK && error != SpeechRecognizer.ERROR_RECOGNIZER_BUSY && error != 12 && error != 13) {
            if (error != SpeechRecognizer.ERROR_CLIENT) closeQuietly()
            return
        }
        // While counting down, a missed word just means: keep counting.
        if (purpose == Purpose.CONFIRM && error != SpeechRecognizer.ERROR_RECOGNIZER_BUSY) return
        // The offline recognizer may not know this language: fall back to the normal one once.
        if (recognizerOnDevice && (error == 12 /* LANGUAGE_NOT_SUPPORTED */ || error == 13 /* LANGUAGE_UNAVAILABLE */)) {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { it.setRecognitionListener(this) }
            recognizerOnDevice = false
            startListening(purpose)
            return
        }
        if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && !busyRetried) {
            busyRetried = true
            main.postDelayed({ startListening(purpose) }, 400)
            return
        }
        busyRetried = false
        if (error == SpeechRecognizer.ERROR_CLIENT && mode != Mode.LISTENING) return
        setMode(if (draft != null) Mode.DRAFT else Mode.IDLE)
        tvState.text = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                "I didn't catch that. Tap the mic to try again."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "No internet for speech recognition. Tap the mic to try again."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed."
            else -> "Speech recognition stopped (code $error). Tap the mic to try again."
        }
    }
}
