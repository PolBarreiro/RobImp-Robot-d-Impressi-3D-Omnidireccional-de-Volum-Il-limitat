package com.polbarreiro.aicallanswer.call

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.util.Log
import com.polbarreiro.aicallanswer.AiCallAnswerApp
import com.polbarreiro.aicallanswer.data.AnswerMode
import com.polbarreiro.aicallanswer.data.CallAudioMode
import com.polbarreiro.aicallanswer.data.CallRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The preferred entry point on Android 10 and up: the system hands us every
 * incoming call before the phone rings, which is a far better place to make the
 * decision than racing the ringer from a broadcast.
 *
 * The call is always allowed through - this app answers calls, it never blocks
 * them - but in discreet mode the response also asks the platform to skip the
 * ringer, which is the only way to keep a screened call genuinely silent.
 */
class AiCallScreeningService : CallScreeningService() {

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    override fun onScreenCall(callDetails: Call.Details) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            callDetails.callDirection != Call.Details.DIRECTION_INCOMING
        ) {
            respondToCall(callDetails, CallResponse.Builder().build())
            return
        }

        val number = callDetails.handle?.schemeSpecificPart.orEmpty()
        val app = application as AiCallAnswerApp

        // Deciding before responding is what allows the ringer to be silenced, so
        // this one step blocks. Everything it needs is local now - a contacts
        // query and a binary search over the downloaded list - and the budget is
        // well inside the window the platform allows for a screening response.
        val outcome = runBlocking {
            withTimeoutOrNull(DECISION_BUDGET_MS) {
                runCatching { decide(app, number) }
                    .onFailure { Log.e(TAG, "Screening failed for $number", it) }
                    .getOrNull()
            }
        }

        val silence = outcome?.decision?.answer == true &&
            outcome.audioMode == CallAudioMode.DISCREET

        val response = CallResponse.Builder()
            .apply {
                if (silence && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setSilenceCall(true)
                }
            }
            .build()
        respondToCall(callDetails, response)

        if (outcome == null) {
            // Either the assistant is switched off, or the decision overran its
            // budget. Both mean the same thing here: leave the call alone.
            Log.i(TAG, "No action for $number; letting it ring")
            return
        }
        act(app, number, outcome)
    }

    private suspend fun decide(app: AiCallAnswerApp, number: String): Outcome? {
        val settings = app.settings.current()
        if (settings.mode == AnswerMode.OFF) return null
        return Outcome(
            decision = app.callPolicy.decide(number, settings),
            audioMode = settings.audioMode,
            mode = settings.mode.name,
        )
    }

    private fun act(app: AiCallAnswerApp, number: String, outcome: Outcome) {
        val decision = outcome.decision
        Log.i(TAG, "Decision for $number: answer=${decision.answer} (${decision.reason})")

        if (decision.answer) {
            CallAnswerService.start(
                context = applicationContext,
                number = number,
                reason = decision.reason,
                contactName = decision.contactName,
                spamVerdict = decision.spamVerdict,
                mode = outcome.mode,
            )
            return
        }

        scope.launch {
            // Worth recording anyway - "why did it not pick up?" is the first
            // question the user asks when a call gets through.
            app.callHistory.add(
                CallRecord(
                    id = System.currentTimeMillis(),
                    startedAt = System.currentTimeMillis(),
                    number = number,
                    contactName = decision.contactName,
                    mode = outcome.mode,
                    answered = false,
                    decisionReason = decision.reason,
                    spamVerdict = decision.spamVerdict,
                ),
            )
            // Opportunistic, and only ever after the decision is made: the lists
            // refresh at most once a day and never while a call is pending.
            app.refreshSpamListsInBackground()
        }
    }

    private data class Outcome(
        val decision: CallDecision,
        val audioMode: CallAudioMode,
        val mode: String,
    )

    private companion object {
        const val TAG = "AiCallScreening"

        /** The platform allows several seconds; everything here is local and fast. */
        const val DECISION_BUDGET_MS = 1_500L
    }
}
