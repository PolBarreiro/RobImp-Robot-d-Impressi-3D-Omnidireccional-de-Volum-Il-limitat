package com.polbarreiro.aicallanswer.call

import com.polbarreiro.aicallanswer.data.AnswerMode
import com.polbarreiro.aicallanswer.data.AppSettings

/** The verdict on one incoming call. */
data class CallDecision(
    val answer: Boolean,
    val reason: String,
    val contactName: String? = null,
    val spamVerdict: SpamVerdict? = null,
)

/**
 * Turns the user's chosen mode into a yes/no on a specific incoming number.
 *
 * The bias throughout is towards letting the phone ring: a missed robot answer is
 * an inconvenience, a robot answering a real call is a problem.
 */
class CallPolicy(
    private val contacts: ContactsLookup,
    private val spamLookup: SpamLookup,
) {

    suspend fun decide(number: String, settings: AppSettings): CallDecision {
        val contactName = contacts.displayName(number)

        return when (settings.mode) {
            AnswerMode.OFF -> CallDecision(
                answer = false,
                reason = "Assistant is switched off",
                contactName = contactName,
            )

            AnswerMode.ALL -> CallDecision(
                answer = true,
                reason = "Answering every call",
                contactName = contactName,
            )

            AnswerMode.NOT_IN_CONTACTS -> if (contactName != null) {
                CallDecision(
                    answer = false,
                    reason = "$contactName is in your contacts",
                    contactName = contactName,
                )
            } else {
                CallDecision(answer = true, reason = "Not in your contacts")
            }

            AnswerMode.SPAM_ONLY -> {
                // A saved contact is never treated as spam, whatever the web says.
                if (contactName != null) {
                    return CallDecision(
                        answer = false,
                        reason = "$contactName is in your contacts",
                        contactName = contactName,
                    )
                }
                val verdict = spamLookup.check(
                    number = number,
                    apiKey = settings.searchApiKey,
                    engineId = settings.searchEngineId,
                )
                CallDecision(
                    answer = verdict.isSpam,
                    reason = if (verdict.isSpam) {
                        "Flagged as spam - ${verdict.explanation}"
                    } else {
                        "Not flagged as spam - ${verdict.explanation}"
                    },
                    spamVerdict = verdict,
                )
            }
        }
    }
}
