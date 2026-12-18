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
 * Text-to-speech that briefly lowers music and navigation volume (ducking) while it talks,
 * then gives the audio back.
 */
class Speaker private constructor(private val ctx: Context) : TextToSpeech.OnInitListener {

    companion object {
        @Volatile private var instance: Speaker? = null
        fun get(c: Context): Speaker =
            instance ?: synchronized(this) { instance ?: Speaker(c.applicationContext).also { instance = it } }
    }

    private class Request(val parts: List<Pair<String, Locale?>>, val flush: Boolean, val onDone: (() -> Unit)?)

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
    private var ready = false
    private val pending = mutableListOf<Request>()
    private val callbacks = HashMap<String, () -> Unit>()
    private var counter = 0

    override fun onInit(status: Int) {
        main.post {
            if (status != TextToSpeech.SUCCESS) return@post
            ready = true
            tts.setAudioAttributes(attrs)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) = finished(utteranceId)
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = finished(utteranceId)
                override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
            })
            pending.forEach { speakNow(it) }
            pending.clear()
        }
    }

    /** Speak a list of (text, language) parts. A null language means the phone's default voice. */
    fun say(parts: List<Pair<String, Locale?>>, flush: Boolean = false, onDone: (() -> Unit)? = null) {
        val req = Request(parts.filter { it.first.isNotBlank() }, flush, onDone)
        main.post { if (ready) speakNow(req) else pending.add(req) }
    }

    fun announce(m: IncomingMessage, includeHeader: Boolean = true) {
        val readText = Prefs.readContent(ctx)
        val who = if (m.group != null) "${m.sender} in ${m.group}" else m.sender
        val parts = mutableListOf<Pair<String, Locale?>>()
        if (!readText) {
            parts += "New ${m.appLabel} message from $who." to null
        } else {
            if (includeHeader) parts += "$who on ${m.appLabel} says:" to null
            parts += m.text to LanguageGuess.localeFor(m.text)
        }
        say(parts)
    }

    fun stop() {
        main.post {
            if (ready) tts.stop()
            callbacks.clear()
            audio.abandonAudioFocusRequest(focus)
        }
    }

    private fun speakNow(req: Request) {
        if (req.parts.isEmpty()) { req.onDone?.invoke(); return }
        audio.requestAudioFocus(focus)
        tts.setSpeechRate(Prefs.speechRate(ctx))
        req.parts.forEachIndexed { index, (text, locale) ->
            val wanted = locale ?: Locale.getDefault()
            tts.language = if (tts.isLanguageAvailable(wanted) >= TextToSpeech.LANG_AVAILABLE) wanted else Locale.getDefault()
            val id = "u${counter++}"
            if (index == req.parts.lastIndex) req.onDone?.let { callbacks[id] = it }
            val mode = if (req.flush && index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts.speak(text, mode, null, id)
        }
    }

    private fun finished(id: String?) {
        main.post {
            id?.let { callbacks.remove(it)?.invoke() }
            main.postDelayed({
                if (!tts.isSpeaking) audio.abandonAudioFocusRequest(focus)
            }, 400)
        }
    }
}
