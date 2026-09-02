package com.polbarreiro.aicallanswer.speech

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Speaks the assistant's lines. Audio is tagged as voice communication so the
 * platform routes it into the call path rather than the media stream.
 */
class Tts(private val context: Context) {

    private var engine: TextToSpeech? = null
    private val utteranceCounter = AtomicInteger()

    suspend fun init(locale: Locale = Locale.getDefault()): Boolean {
        // The status callback can fire before the constructor has returned, so the
        // engine is only configured once we are back out of the await.
        val status = suspendCancellableCoroutine<Int> { continuation ->
            var settled = false
            engine = TextToSpeech(context) { status ->
                if (settled) return@TextToSpeech
                settled = true
                continuation.resume(status)
            }
            continuation.invokeOnCancellation { shutdown() }
        }

        if (status != TextToSpeech.SUCCESS) {
            Log.w(TAG, "Text-to-speech failed to initialise: $status")
            shutdown()
            return false
        }

        val tts = engine ?: return false
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        val languageResult = tts.setLanguage(locale)
        if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
            languageResult == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            Log.i(TAG, "$locale unavailable, falling back to English")
            tts.setLanguage(Locale.ENGLISH)
        }
        return true
    }

    /** Speaks [text] and suspends until the phrase has finished playing. */
    suspend fun speak(text: String): Boolean {
        val tts = engine ?: return false
        if (text.isBlank()) return false
        val id = "utt-${utteranceCounter.incrementAndGet()}"

        return suspendCancellableCoroutine { continuation ->
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    if (utteranceId == id && continuation.isActive) continuation.resume(true)
                }

                @Deprecated("Superseded by onError(String, int)")
                override fun onError(utteranceId: String?) {
                    if (utteranceId == id && continuation.isActive) continuation.resume(false)
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    Log.w(TAG, "Speech error $errorCode on $utteranceId")
                    if (utteranceId == id && continuation.isActive) continuation.resume(false)
                }
            })

            val queued = tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
            if (queued != TextToSpeech.SUCCESS && continuation.isActive) {
                continuation.resume(false)
            }
            continuation.invokeOnCancellation { runCatching { tts.stop() } }
        }
    }

    fun shutdown() {
        runCatching {
            engine?.stop()
            engine?.shutdown()
        }.onFailure { Log.w(TAG, "Error shutting down text-to-speech", it) }
        engine = null
    }

    private companion object {
        const val TAG = "Tts"
    }
}
