package com.polbarreiro.aicallanswer.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Transcribes what the caller says.
 *
 * [SpeechRecognizer] is a main-thread API and one instance handles one utterance
 * cleanly, so a fresh recogniser is created per turn and destroyed afterwards.
 */
class SpeechToText(private val context: Context) {

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    /**
     * Listens for a single utterance. Returns null on silence, on error, or when
     * [hardTimeoutMs] runs out - all of which the caller treats the same way: the
     * line went quiet, so move the conversation along.
     */
    suspend fun listen(
        silenceMs: Long = 3_000,
        hardTimeoutMs: Long = 15_000,
        locale: Locale = Locale.getDefault(),
    ): String? = withTimeoutOrNull(hardTimeoutMs) {
        withContext(Dispatchers.Main) { listenOnce(silenceMs, locale) }
    }

    private suspend fun listenOnce(silenceMs: Long, locale: Locale): String? =
        suspendCancellableCoroutine { continuation ->
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                continuation.resume(null)
                return@suspendCancellableCoroutine
            }

            val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            var settled = false

            fun finish(result: String?) {
                if (settled) return
                settled = true
                runCatching { recognizer.destroy() }
                if (continuation.isActive) continuation.resume(result)
            }

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: android.os.Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                    finish(text?.takeIf { it.isNotEmpty() })
                }

                override fun onError(error: Int) {
                    // No speech and timeouts are ordinary on a phone call, not faults.
                    if (error != SpeechRecognizer.ERROR_NO_MATCH &&
                        error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    ) {
                        Log.i(TAG, "Recognition error $error")
                    }
                    finish(null)
                }

                override fun onReadyForSpeech(params: android.os.Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: android.os.Bundle?) = Unit
                override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                    silenceMs,
                )
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                    silenceMs,
                )
                // Keep the caller's voice on the device where the platform allows it.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
            }

            runCatching { recognizer.startListening(intent) }
                .onFailure {
                    Log.w(TAG, "Could not start listening", it)
                    finish(null)
                }

            continuation.invokeOnCancellation {
                // Cancellation can arrive on any thread; SpeechRecognizer is main-only.
                Handler(Looper.getMainLooper()).post {
                    runCatching {
                        recognizer.cancel()
                        recognizer.destroy()
                    }
                }
            }
        }

    private companion object {
        const val TAG = "SpeechToText"
    }
}
