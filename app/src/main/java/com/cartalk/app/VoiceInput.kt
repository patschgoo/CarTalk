package com.cartalk.app

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Small wrapper around speech recognition: beeps when the mic opens and closes, prefers the
 * phone's offline recognizer, and retries once when the recognizer is busy.
 */
class VoiceInput(
    private val ctx: Context,
    private val onPartial: (String) -> Unit,
    private val onResult: (String?) -> Unit,
    private val onFailed: (String) -> Unit,
    private val onLevel: (Float) -> Unit = {},
) : RecognitionListener {

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var onDevice = false
    private var busyRetried = false
    private var shortCommand = false
    var listening = false
        private set
    private val tones = try { ToneGenerator(AudioManager.STREAM_MUSIC, 70) } catch (e: RuntimeException) { null }

    fun available() = SpeechRecognizer.isRecognitionAvailable(ctx)

    /** [short] = expecting a word or two (a number, yes/no), so stop listening sooner. */
    fun start(short: Boolean = false) {
        shortCommand = short
        val r = recognizer ?: create().also { recognizer = it }
        r.cancel()
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            if (Prefs.preferOnDevice(ctx)) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            if (short) putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
        })
        listening = true
    }

    fun stop() { recognizer?.stopListening() }

    fun cancel() {
        recognizer?.cancel()
        listening = false
    }

    fun destroy() {
        recognizer?.destroy()
        recognizer = null
        tones?.release()
    }

    private fun create(): SpeechRecognizer {
        val useOnDevice = Prefs.preferOnDevice(ctx) && Build.VERSION.SDK_INT >= 31 &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
        onDevice = useOnDevice
        val r = if (useOnDevice && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        else SpeechRecognizer.createSpeechRecognizer(ctx)
        r.setRecognitionListener(this)
        return r
    }

    override fun onReadyForSpeech(params: Bundle?) { tones?.startTone(ToneGenerator.TONE_PROP_BEEP, 150) }
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) = onLevel(rmsdB)
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
    override fun onEndOfSpeech() { tones?.startTone(ToneGenerator.TONE_PROP_ACK, 120) }

    override fun onPartialResults(partialResults: Bundle?) {
        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
    }

    override fun onResults(results: Bundle?) {
        listening = false
        busyRetried = false
        onResult(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.ifEmpty { null })
    }

    override fun onError(error: Int) {
        listening = false
        if (onDevice && (error == 12 || error == 13)) {
            // The offline recognizer doesn't know this language: use the normal one.
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(ctx).also { it.setRecognitionListener(this) }
            onDevice = false
            start(shortCommand)
            return
        }
        if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && !busyRetried) {
            busyRetried = true
            main.postDelayed({ start(shortCommand) }, 400)
            return
        }
        busyRetried = false
        if (error == SpeechRecognizer.ERROR_CLIENT) return
        onFailed(
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't catch that."
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "No internet for speech recognition."
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed."
                else -> "Speech recognition stopped (code $error)."
            }
        )
    }
}
