package com.cartalk.app

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton

/**
 * Start a new message or call by voice: "Message Sebastian on WhatsApp", "Call Mom".
 * Asks which person if several match, and which app if you didn't say.
 * Messages open the chat with your text typed in, so you tap Send once.
 */
class ComposeActivity : AppCompatActivity() {

    companion object {
        @Volatile var visible = false
            private set
        private var pendingNew: Pair<Int, IncomingMessage>? = null

        fun intent(ctx: Context): Intent =
            Intent(ctx, ComposeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** A message arrived while this panel was open: show its bubble once the panel closes. */
        fun onNewMessage(id: Int, m: IncomingMessage) { pendingNew = id to m }
    }

    private enum class Stage { COMMAND, PICK_PERSON, PICK_CHANNEL, DICTATE, CONFIRM, DONE }

    private lateinit var tvHeader: TextView
    private lateinit var tvState: TextView
    private lateinit var tvDraft: TextView
    private lateinit var options: LinearLayout
    private lateinit var btnMic: MaterialButton
    private lateinit var rowDecision: View
    private lateinit var btnGo: MaterialButton
    private lateinit var btnCancel: MaterialButton
    private lateinit var voice: VoiceInput

    private val main = Handler(Looper.getMainLooper())
    private var stage = Stage.COMMAND
    private var action = Action.MESSAGE
    private var channel: Channel? = null
    private var candidates: List<Contacts.Candidate> = emptyList()
    private var person: Contacts.Candidate? = null
    private var draft: String? = null
    private var secondsLeft = 0
    private var askedPermissions = false

    private val tick = object : Runnable {
        override fun run() {
            if (secondsLeft <= 0) { go(); return }
            btnGo.text = "${goLabel()} ($secondsLeft)"
            secondsLeft--
            main.postDelayed(this, 1000)
        }
    }
    private val promptFallback = Runnable { listenNow() }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        begin()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_compose)
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyWindowLayout()

        tvHeader = findViewById(R.id.tvHeader)
        tvState = findViewById(R.id.tvState)
        tvDraft = findViewById(R.id.tvDraft)
        options = findViewById(R.id.options)
        btnMic = findViewById(R.id.btnMic)
        rowDecision = findViewById(R.id.rowDecision)
        btnGo = findViewById(R.id.btnGo)
        btnCancel = findViewById(R.id.btnCancel)

        voice = VoiceInput(
            this,
            onPartial = { tvDraft.text = it },
            onResult = { heard(it) },
            onFailed = { msg ->
                setMicIdle()
                tvState.text = "$msg Tap the mic to try again."
            },
            onLevel = { lvl -> if (voice.listening) btnMic.alpha = 0.75f + lvl.coerceIn(0f, 10f) / 40f },
        )

        btnMic.setOnClickListener { if (voice.listening) voice.stop() else listenNow() }
        btnGo.setOnClickListener { go() }
        btnCancel.setOnClickListener { cancelCountdown(); restart("Cancelled. What would you like to do?") }
        findViewById<View>(R.id.btnClose).setOnClickListener { finish() }

        begin()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyWindowLayout()
    }

    private fun applyWindowLayout() {
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            window.setLayout((400 * resources.displayMetrics.density).toInt(), ViewGroup.LayoutParams.MATCH_PARENT)
            window.setGravity(Gravity.END or Gravity.BOTTOM)
        } else {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            window.setGravity(Gravity.BOTTOM)
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        Speaker.get(this).setHold(true)
        FloatingButton.hide()
    }

    override fun onStop() {
        visible = false
        cancelCountdown()
        voice.cancel()
        main.removeCallbacks(promptFallback)
        Speaker.get(this).setHold(false)
        val p = pendingNew
        pendingNew = null
        if (p != null) {
            Notifications.showPrompt(this, p.first, p.second)
            FloatingButton.show(this, p.first, p.second)
        } else {
            FloatingButton.showIdle(this)
        }
        if (stage != Stage.DONE) finish()
        super.onStop()
    }

    override fun onDestroy() {
        cancelCountdown()
        voice.destroy()
        super.onDestroy()
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun begin() {
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            tvState.text = "Unlock your phone first."
            btnMic.isEnabled = false
            return
        }
        val missing = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS).filterNot { granted(it) }
        if (missing.isNotEmpty()) {
            tvState.text = "CarTalk needs the microphone and your contacts for this. Allow them in the CarTalk app."
            if (!askedPermissions) {
                askedPermissions = true
                permissions.launch(missing.toTypedArray())
            }
            return
        }
        if (!voice.available()) {
            tvState.text = "No speech recognition on this phone. Install or update the Google app."
            return
        }
        restart(null)
    }

    /** Back to the first question. */
    private fun restart(say: String?) {
        stage = Stage.COMMAND
        action = Action.MESSAGE
        channel = null
        person = null
        draft = null
        candidates = emptyList()
        tvHeader.text = "New message or call"
        tvDraft.text = ""
        showOptions(emptyList())
        rowDecision.visibility = View.GONE
        btnMic.visibility = View.VISIBLE
        prompt(say ?: "Who do you want to message or call?", hint = "Say for example \"Message Sebastian on WhatsApp\" or \"Call Mom\".")
    }

    /** Says [text], then opens the mic once it has finished talking (so the mic doesn't hear it). */
    private fun prompt(text: String, hint: String? = null, short: Boolean = false) {
        tvState.text = hint ?: text
        voice.cancel()
        setMicIdle()
        main.removeCallbacks(promptFallback)
        Speaker.get(this).say(listOf(text to null), flush = true, priority = true, onDone = {
            main.post {
                main.removeCallbacks(promptFallback)
                if (!isFinishing && stage != Stage.CONFIRM && stage != Stage.DONE) listenNow(short)
            }
        })
        main.postDelayed(promptFallback, 10_000)
    }

    private fun listenNow(short: Boolean = stage == Stage.PICK_PERSON || stage == Stage.PICK_CHANNEL) {
        main.removeCallbacks(promptFallback)
        if (!granted(Manifest.permission.RECORD_AUDIO)) { begin(); return }
        cancelCountdown()
        Speaker.get(this).interrupt()
        voice.start(short)
        btnMic.text = "Listening… tap to stop"
        btnMic.setIconResource(R.drawable.ic_stop)
        btnMic.setBackgroundTintList(ContextCompat.getColorStateList(this, R.color.btn_stop))
    }

    private fun setMicIdle() {
        btnMic.alpha = 1f
        btnMic.text = "Speak"
        btnMic.setIconResource(R.drawable.ic_mic)
        btnMic.setBackgroundTintList(ContextCompat.getColorStateList(this, R.color.btn_brand))
    }

    private fun heard(text: String?) {
        setMicIdle()
        if (text == null) { tvState.text = "I didn't catch that. Tap the mic to try again."; return }
        tvDraft.text = text
        if (stage != Stage.DICTATE && ComposeCommand.isCancel(text) && ComposeCommand.choice(text) == null) {
            Speaker.get(this).say(listOf("Okay." to null), priority = true)
            finish()
            return
        }
        when (stage) {
            Stage.COMMAND -> onCommand(text)
            Stage.PICK_PERSON -> onPersonAnswer(text)
            Stage.PICK_CHANNEL -> onChannelAnswer(text)
            Stage.DICTATE -> onDictated(text)
            Stage.CONFIRM, Stage.DONE -> {}
        }
    }

    private fun onCommand(text: String) {
        val parsed = ComposeCommand.parse(text)
        if (parsed == null) { prompt("Sorry, who should I message or call?"); return }
        action = parsed.action
        channel = parsed.channel
        draft = parsed.message
        candidates = Contacts.search(this, parsed.name)
        // No app named, so the name and the message run together: "Message Sebastian hello how are you".
        // Try the longest start of the sentence that matches a contact; the rest is the message.
        if (candidates.isEmpty() && action == Action.MESSAGE && draft == null) {
            val words = parsed.name.split(Regex("""\s+"""))
            for (k in (words.size - 1).coerceAtMost(3) downTo 1) {
                val found = Contacts.search(this, words.take(k).joinToString(" "))
                if (found.isNotEmpty()) {
                    candidates = found
                    draft = words.drop(k).joinToString(" ").trimStart(',', ':').trim().ifEmpty { null }
                    break
                }
            }
        }
        if (candidates.isEmpty()) {
            prompt("I couldn't find ${parsed.name} in your contacts. Who should it be?")
            return
        }
        if (candidates.size == 1) { choosePerson(candidates[0]); return }
        stage = Stage.PICK_PERSON
        tvHeader.text = "Which ${parsed.name}?"
        showOptions(candidates.mapIndexed { i, c -> "${i + 1}.  ${c.name}  ${c.hint}" }) { i -> choosePerson(candidates[i]) }
        val list = candidates.mapIndexed { i, c -> "${i + 1}, ${c.name}" }.joinToString(". ")
        prompt("I found ${candidates.size}. $list. Which one?", hint = "Say the number or tap a name.", short = true)
    }

    private fun onPersonAnswer(text: String) {
        val n = ComposeCommand.choice(text)
        val byNumber = n?.let { candidates.getOrNull(it - 1) }
        val byName = candidates.filter { ComposeCommand.fold(it.name).contains(ComposeCommand.fold(text)) }.singleOrNull()
        val pick = byNumber ?: byName
        if (pick == null) { prompt("Sorry, which number?", short = true); return }
        choosePerson(pick)
    }

    private fun choosePerson(c: Contacts.Candidate) {
        person = c
        tvHeader.text = c.name
        val possible = when (action) {
            Action.MESSAGE -> listOf(Channel.WHATSAPP, Channel.TELEGRAM)
            Action.CALL -> listOf(Channel.PHONE, Channel.WHATSAPP, Channel.TELEGRAM)
        }.filter { c.has(it) }
        val wanted = channel
        when {
            wanted != null && c.has(wanted) && (action == Action.CALL || wanted != Channel.PHONE) -> chooseChannel(wanted)
            wanted != null -> {
                channel = null
                if (possible.isEmpty()) noChannel(c) else askChannel(possible, "${c.name} doesn't seem to have ${wanted.label}. ")
            }
            possible.isEmpty() -> noChannel(c)
            possible.size == 1 -> chooseChannel(possible[0])
            else -> askChannel(possible, "")
        }
    }

    private fun noChannel(c: Contacts.Candidate) {
        stage = Stage.COMMAND
        prompt("${c.name} doesn't seem to have WhatsApp or Telegram. Who else?")
    }

    private fun askChannel(possible: List<Channel>, prefix: String) {
        stage = Stage.PICK_CHANNEL
        showOptions(possible.map { if (it == Channel.PHONE) "Phone call" else it.label }) { i -> chooseChannel(possible[i]) }
        currentChannelOptions = possible
        val question = possible.joinToString(" or ") { if (it == Channel.PHONE) "a normal call" else it.label } + "?"
        prompt(prefix + question, hint = "Say it or tap one.", short = true)
    }

    private fun onChannelAnswer(text: String) {
        val answer = ComposeCommand.channelAnswer(text)
            ?: ComposeCommand.choice(text)?.let { n -> currentChannelOptions.getOrNull(n - 1) }
        val c = person ?: return
        if (answer == null || !c.has(answer) || (action == Action.MESSAGE && answer == Channel.PHONE)) {
            prompt("Sorry, which one?", short = true)
            return
        }
        chooseChannel(answer)
    }

    private var currentChannelOptions: List<Channel> = emptyList()

    private fun chooseChannel(ch: Channel) {
        channel = ch
        showOptions(emptyList())
        val c = person ?: return
        tvHeader.text = "${c.name} · ${if (ch == Channel.PHONE) "phone" else ch.label}"
        if (action == Action.CALL) {
            confirm("Calling ${c.name}${if (ch == Channel.PHONE) "" else " on ${ch.label}"}.", seconds = 3)
            return
        }
        val text = draft
        if (text != null) { onDictated(text); return }
        stage = Stage.DICTATE
        prompt("What's your message to ${c.name}?")
    }

    private fun onDictated(text: String) {
        draft = text
        tvDraft.text = text
        val c = person ?: return
        val ch = channel ?: return
        confirm(null, seconds = Prefs.autoSendSeconds(this).coerceAtLeast(3), readBack = listOf(
            "To ${c.name} on ${ch.label}:" to null, text to LanguageGuess.localeFor(text)
        ))
    }

    private fun confirm(say: String?, seconds: Int, readBack: List<Pair<String, java.util.Locale?>>? = null) {
        stage = Stage.CONFIRM
        btnMic.visibility = View.GONE
        rowDecision.visibility = View.VISIBLE
        btnGo.text = goLabel()
        tvState.text = if (action == Action.CALL) "Calling in a moment… tap Cancel to stop." else "Opening ${channel?.label} with your message…"
        val parts = readBack ?: listOf((say ?: "") to null)
        Speaker.get(this).say(parts, flush = true, priority = true, onDone = {
            main.post { if (stage == Stage.CONFIRM) startCountdown(seconds) }
        })
        main.postDelayed({ if (stage == Stage.CONFIRM && !counting) startCountdown(seconds) }, 12_000)
    }

    private fun goLabel() = when {
        action == Action.CALL -> "Call"
        channel == Channel.TELEGRAM -> "Open Telegram"
        else -> "Open WhatsApp"
    }

    private var counting = false

    private fun startCountdown(seconds: Int) {
        counting = true
        main.removeCallbacks(tick)
        secondsLeft = seconds
        main.post(tick)
    }

    private fun cancelCountdown() {
        counting = false
        main.removeCallbacks(tick)
        if (::btnGo.isInitialized) btnGo.text = goLabel()
    }

    private fun go() {
        cancelCountdown()
        if (stage != Stage.CONFIRM) return
        val c = person ?: return
        val ch = channel ?: return
        stage = Stage.DONE
        val ok = if (action == Action.CALL) {
            ChatLauncher.call(this, c, ch)
        } else {
            ChatLauncher.openChatWithText(this, c, ch, draft.orEmpty()).also { opened ->
                if (opened && !ChatLauncher.willAutoSend(this, ch)) {
                    Speaker.get(this).say(listOf("Tap send in ${ch.label}." to null), priority = true)
                }
            }
        }
        if (!ok) {
            stage = Stage.CONFIRM
            tvState.text = "Couldn't open ${ch.label}."
            Speaker.get(this).say(listOf("Sorry, I couldn't open ${ch.label}." to null), priority = true)
            return
        }
        finish()
    }

    /** Shows big numbered buttons (or hides them when [labels] is empty). */
    private fun showOptions(labels: List<String>, onPick: (Int) -> Unit = {}) {
        options.removeAllViews()
        options.visibility = if (labels.isEmpty()) View.GONE else View.VISIBLE
        currentChannelOptions = emptyList()
        labels.forEachIndexed { i, label ->
            val b = LayoutInflater.from(this).inflate(R.layout.item_option, options, false) as MaterialButton
            b.text = label
            b.setOnClickListener { voice.cancel(); onPick(i) }
            options.addView(b)
        }
    }
}
