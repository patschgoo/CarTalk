package com.cartalk.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Text-to-speech that briefly lowers music and navigation volume (ducking) while it talks.
 *
 * - Waits while you are on a phone or WhatsApp call, then tells you what came in.
 * - Can be put on hold while you dictate a reply, so the microphone doesn't hear it.
 * - Recreates the voice engine if it fails, and never leaves the music turned down.
 */
class Speaker private constructor(private val ctx: Context) : TextToSpeech.OnInitListener {

    companion object {
        @Volatile private var instance: Speaker? = null
        fun get(c: Context): Speaker =
            instance ?: synchronized(this) { instance ?: Speaker(c.applicationContext).also { instance = it } }

        private fun drop(s: Speaker) = synchronized(this) { if (instance === s) instance = null }
    }

    private class Request(
        val parts: List<Pair<String, Locale?>>,
        val flush: Boolean,
        val priority: Boolean,
        val onDone: (() -> Unit)?,
    )

    private enum class State { INIT, READY, FAILED }

    private val main = Handler(Looper.getMainLooper())
    private val audio = ctx.getSystemService(AudioManager::class.java)
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs)
        .build()

    private val tts = TextToSpeech(ctx, this)
    private var state = State.INIT
    private val waitingForInit = mutableListOf<Request>()
    private val held = mutableListOf<Request>()
    private var holding = false
    private var heldForCall = false
    private val callbacks = HashMap<String, () -> Unit>()
    private var outstanding = 0
    private var counter = 0

    private val releaseFocus = Runnable {
        outstanding = 0
        audio.abandonAudioFocusRequest(focus)
    }
    private val callCheck = object : Runnable {
        override fun run() {
            if (inCall()) main.postDelayed(this, 4000) else flushHeld()
        }
    }

    override fun onInit(status: Int) {
        main.post {
            if (status != TextToSpeech.SUCCESS) { fail(); return@post }
            state = State.READY
            tts.setAudioAttributes(attrs)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) = finished(utteranceId)
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = finished(utteranceId)
                override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
            })
            val queued = waitingForInit.toList()
            waitingForInit.clear()
            queued.forEach { route(it) }
        }
    }

    /**
     * Speak a list of (text, language) parts. A null language means the phone's default voice.
     * [priority] requests (the reply screen's own prompts) ignore the hold.
     */
    fun say(
        parts: List<Pair<String, Locale?>>,
        flush: Boolean = false,
        priority: Boolean = false,
        onDone: (() -> Unit)? = null,
    ) {
        val req = Request(parts.filter { it.first.isNotBlank() }, flush, priority, onDone)
        main.post {
            when (state) {
                State.INIT -> waitingForInit.add(req)
                State.FAILED -> req.onDone?.invoke()
                State.READY -> route(req)
            }
        }
    }

    fun announce(m: IncomingMessage, includeHeader: Boolean = true, onDone: (() -> Unit)? = null) {
        val who = if (m.group != null) "${m.sender} in ${m.group}" else m.sender
        val parts = mutableListOf<Pair<String, Locale?>>()
        if (!Prefs.readContent(ctx) || SpokenText.looksLikeCode(m.text)) {
            parts += "New ${m.appLabel} message from $who." to null
        } else {
            val text = SpokenText.clean(m.text)
            if (includeHeader) parts += "$who on ${m.appLabel} says:" to null
            parts += text to LanguageGuess.localeFor(text)
        }
        say(parts, onDone = onDone)
    }

    /** While on hold, new announcements wait (used while you dictate a reply). */
    fun setHold(on: Boolean) {
        main.post {
            holding = on
            if (!on) flushHeld()
        }
    }

    /** Stops talking now and drops anything waiting. */
    fun stop() {
        main.post {
            held.clear()
            waitingForInit.clear()
            if (state == State.READY) tts.stop()
            val pending = callbacks.values.toList()
            callbacks.clear()
            pending.forEach { it() }
            main.removeCallbacks(releaseFocus)
            releaseFocus.run()
        }
    }

    /** Stops the current speech but keeps announcements that are waiting. */
    fun interrupt() {
        main.post {
            if (state == State.READY) tts.stop()
            val pending = callbacks.values.toList()
            callbacks.clear()
            pending.forEach { it() }
            main.removeCallbacks(releaseFocus)
            releaseFocus.run()
        }
    }

    private var heldSince = 0L

    private fun inCall(): Boolean {
        val busy = CallState.inCall(ctx)
        if (!busy) { heldSince = 0L; return false }
        if (heldSince == 0L) heldSince = System.currentTimeMillis()
        // Safety net: never hold messages for more than 15 minutes, even if the phone keeps saying "in call".
        return System.currentTimeMillis() - heldSince < 15 * 60_000
    }

    private fun route(req: Request) {
        when {
            req.priority -> speakNow(req)
            inCall() -> {
                if (held.none { !it.priority }) ActivityLog.add(ctx, "CarTalk", "waiting until your call ends")
                held.add(req)
                heldForCall = true
                main.removeCallbacks(callCheck)
                main.postDelayed(callCheck, 4000)
            }
            holding -> held.add(req)
            else -> speakNow(req)
        }
    }

    private fun flushHeld() {
        if (holding || held.isEmpty() || state != State.READY) return
        if (inCall()) {
            main.removeCallbacks(callCheck)
            main.postDelayed(callCheck, 4000)
            return
        }
        val list = held.toList()
        held.clear()
        if (heldForCall) speakNow(Request(listOf("While you were on a call:" to null), false, true, null))
        heldForCall = false
        list.forEach { speakNow(it) }
    }

    private fun speakNow(req: Request) {
        if (req.parts.isEmpty()) { req.onDone?.invoke(); return }
        if (outstanding == 0) audio.requestAudioFocus(focus)
        tts.setSpeechRate(Prefs.speechRate(ctx))
        req.parts.forEachIndexed { index, (text, locale) ->
            val wanted = locale ?: Locale.getDefault()
            tts.language = if (tts.isLanguageAvailable(wanted) >= TextToSpeech.LANG_AVAILABLE) wanted else Locale.getDefault()
            val id = "u${counter++}"
            val last = index == req.parts.lastIndex
            if (last) req.onDone?.let { callbacks[id] = it }
            val mode = if (req.flush && index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            outstanding++
            if (tts.speak(text, mode, null, id) == TextToSpeech.ERROR) {
                fail()
                return
            }
        }
        // Safety net: never leave other audio ducked for long if a callback goes missing.
        main.removeCallbacks(releaseFocus)
        main.postDelayed(releaseFocus, 90_000)
    }

    private fun finished(id: String?) {
        main.post {
            id?.let { callbacks.remove(it)?.invoke() }
            outstanding = (outstanding - 1).coerceAtLeast(0)
            if (outstanding == 0) {
                main.removeCallbacks(releaseFocus)
                audio.abandonAudioFocusRequest(focus)
            }
        }
    }

    /** The voice engine failed: run every waiting callback, free the engine and start fresh next time. */
    private fun fail() {
        ActivityLog.add(ctx, "CarTalk", "the phone's voice engine (text-to-speech) failed. Check Settings > Text-to-speech")
        state = State.FAILED
        val pending = waitingForInit.mapNotNull { it.onDone } + held.mapNotNull { it.onDone } + callbacks.values
        waitingForInit.clear(); held.clear(); callbacks.clear()
        pending.forEach { it() }
        releaseFocus.run()
        try { tts.shutdown() } catch (_: Exception) {}
        drop(this)
    }
}
