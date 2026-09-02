package com.polbarreiro.aicallanswer.data

import kotlinx.serialization.Serializable

/** One line of the conversation that was held with the caller. */
@Serializable
data class Turn(
    val fromCaller: Boolean,
    val text: String,
)

/** The outcome of a single screened call, as shown in the history list. */
@Serializable
data class CallRecord(
    val id: Long,
    val startedAt: Long,
    val number: String,
    /** Contact display name when the number is known, otherwise null. */
    val contactName: String? = null,
    val mode: String,
    val answered: Boolean,
    /** True when the user pressed Speak and finished the call themselves. */
    val takenOver: Boolean = false,
    /** Why the assistant did or did not pick up, e.g. "not in contacts". */
    val decisionReason: String,
    val spamVerdict: String? = null,
    val transcript: List<Turn> = emptyList(),
    /** One-line summary produced by the on-device model. */
    val summary: String? = null,
) {
    val displayName: String get() = contactName ?: number.ifBlank { "Unknown number" }

    /** Everything the caller actually said, joined for display. */
    val callerSaid: String
        get() = transcript.filter { it.fromCaller }.joinToString(" ") { it.text }.trim()
}
