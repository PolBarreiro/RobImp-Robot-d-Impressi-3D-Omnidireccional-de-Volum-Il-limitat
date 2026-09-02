package com.polbarreiro.aicallanswer.ai

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.polbarreiro.aicallanswer.data.Turn
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Thin wrapper over MediaPipe's LLM Inference runtime.
 *
 * Loading the model costs several seconds and a few hundred megabytes of RAM, so
 * one instance is kept alive for the length of a call and released afterwards.
 */
class LlmEngine(private val context: Context) {

    private val mutex = Mutex()
    private var inference: LlmInference? = null
    private var loadedFrom: String? = null

    val isLoaded: Boolean get() = inference != null

    /** Loads [modelFile], reusing the existing instance when it is the same file. */
    suspend fun load(modelFile: File): Result<Unit> = mutex.withLock {
        if (inference != null && loadedFrom == modelFile.absolutePath) {
            Result.success(Unit)
        } else {
            releaseLocked()
            withContext(Dispatchers.IO) {
                runCatching {
                    val options = LlmInference.LlmInferenceOptions.builder()
                        .setModelPath(modelFile.absolutePath)
                        .setMaxTokens(MAX_TOKENS)
                        .build()
                    inference = LlmInference.createFromOptions(context, options)
                    loadedFrom = modelFile.absolutePath
                }.onFailure {
                    Log.e(TAG, "Could not load model from ${modelFile.absolutePath}", it)
                    releaseLocked()
                }
            }
        }
    }

    /**
     * Produces the assistant's next line given the conversation so far.
     *
     * [persona] is the standing instruction, [transcript] the call to date. Returns
     * null when the model is unavailable or produced nothing usable, which lets the
     * caller fall back to a scripted reply rather than sit silent on the line.
     */
    suspend fun nextReply(persona: String, transcript: List<Turn>): String? {
        val prompt = buildPrompt(persona, transcript)
        return generate(prompt)?.let { cleanUp(it, MAX_REPLY_WORDS) }
    }

    /** One sentence describing the call, used as the notification body. */
    suspend fun summarise(transcript: List<Turn>): String? {
        if (transcript.none { it.fromCaller }) return null
        val conversation = transcript.joinToString("\n") {
            (if (it.fromCaller) "Caller" else "Assistant") + ": " + it.text
        }
        val prompt = gemmaTurn(
            "Read this phone call and reply with one short sentence saying who called " +
                "and what they wanted. Reply with the sentence only.\n\n$conversation",
        )
        return generate(prompt)?.let { cleanUp(it, MAX_SUMMARY_WORDS) }
    }

    private suspend fun generate(prompt: String): String? = mutex.withLock {
        val engine = inference
        if (engine == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching { engine.generateResponse(prompt) }
                    .onFailure { Log.w(TAG, "Generation failed", it) }
                    .getOrNull()
            }
        }
    }

    private fun buildPrompt(persona: String, transcript: List<Turn>): String {
        val history = transcript.joinToString("\n") {
            (if (it.fromCaller) "Caller" else "You") + ": " + it.text
        }
        return gemmaTurn(
            buildString {
                appendLine(persona)
                appendLine()
                appendLine("The call so far:")
                appendLine(history)
                appendLine()
                append("Write only your next spoken line. No stage directions, no quotes.")
            },
        )
    }

    /** Gemma instruction-tuned models expect their turn markers around the prompt. */
    private fun gemmaTurn(userText: String): String =
        "<start_of_turn>user\n$userText<end_of_turn>\n<start_of_turn>model\n"

    /**
     * Small models like to wander: they add a speaker label, wrap the line in
     * quotes, or keep talking past the answer. This is spoken aloud to a stranger,
     * so it gets trimmed to one clean utterance.
     */
    private fun cleanUp(raw: String, maxWords: Int): String? {
        var text = raw.trim()
            .removePrefix("<start_of_turn>model")
            .substringBefore("<end_of_turn>")
            .substringBefore("<start_of_turn>")
            .trim()

        text = text.removePrefix("You:").removePrefix("Assistant:").removePrefix("Caller:").trim()
        text = text.trim('"', '“', '”', '*', ' ', '\n')
        text = text.lines().firstOrNull { it.isNotBlank() }?.trim() ?: return null
        if (text.isBlank()) return null

        val words = text.split(" ")
        if (words.size > maxWords) {
            text = words.take(maxWords).joinToString(" ").trimEnd(',', ';', ':') + "."
        }
        return text
    }

    suspend fun release() = mutex.withLock { releaseLocked() }

    private fun releaseLocked() {
        runCatching { inference?.close() }
            .onFailure { Log.w(TAG, "Error while closing the model", it) }
        inference = null
        loadedFrom = null
    }

    private companion object {
        const val TAG = "LlmEngine"
        const val MAX_TOKENS = 1024
        const val MAX_REPLY_WORDS = 35
        const val MAX_SUMMARY_WORDS = 40
    }
}
