package io.github.vincpad.farouk.quickadd

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Continuous on-device dictation: SpeechRecognizer (fr-FR, prefer offline)
 * restarted after each silence until [stop]. Main thread only.
 */
class SpeechInput(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onPassage: (String) -> Unit,
    private val onListening: (Boolean) -> Unit,
    /** Unrecoverable error (no recognizer, permission, language): the panel falls back to the keyboard. */
    private val onFailure: (Int) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var active = false
    private var restarts = 0

    /** False once the offline French pack turned out to be missing: online recognition from then on. */
    private var preferOffline = true

    val available get() = SpeechRecognizer.isRecognitionAvailable(context)

    private fun intent() =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Let a dictated list breathe before cutting the passage.
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)

    fun start() {
        if (!available) {
            onFailure(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        active = true
        restarts = 0
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply { setRecognitionListener(listener) }
        }
        listen()
    }

    fun stop() {
        active = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.stopListening()
        onListening(false)
    }

    fun destroy() {
        active = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
    }

    private fun listen() {
        if (!active) return
        recognizer?.startListening(intent())
        onListening(true)
    }

    private fun relisten(delayMs: Long) {
        if (!active) return
        handler.postDelayed(::listen, delayMs)
    }

    private val listener =
        object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                restarts = 0
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                onPartial("")
                if (text.isNotBlank()) onPassage(text)
                relisten(100)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.let(onPartial)
            }

            override fun onError(error: Int) {
                when (error) {
                    // Silence or nothing understood: keep listening, but not forever in a tight loop.
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT,
                    -> {
                        if (++restarts > 20) stop() else relisten(300)
                    }
                    // The offline pack is not downloaded (Google's recognizer does
                    // not fall back by itself): go online now, fetch it for later.
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                    -> {
                        if (preferOffline) {
                            preferOffline = false
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                runCatching { recognizer?.triggerModelDownload(intent()) }
                            }
                            relisten(100)
                        } else {
                            fail(error)
                        }
                    }
                    else -> fail(error)
                }
            }

            private fun fail(error: Int) {
                active = false
                onListening(false)
                onFailure(error)
            }

            override fun onReadyForSpeech(params: Bundle?) = Unit

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) = Unit

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onEvent(
                eventType: Int,
                params: Bundle?,
            ) = Unit
        }
}
