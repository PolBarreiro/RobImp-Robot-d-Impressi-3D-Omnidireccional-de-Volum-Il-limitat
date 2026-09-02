package com.polbarreiro.aicallanswer.call

import android.os.Build
import android.telecom.Call
import android.os.Build
import android.telecom.CallScreeningService
import android.util.Log
import com.polbarreiro.aicallanswer.AiCallAnswerApp
import com.polbarreiro.aicallanswer.data.AnswerMode
import com.polbarreiro.aicallanswer.data.CallRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The preferred entry point on Android 10 and up: the system hands us every
 * incoming call before the phone rings, which is a far better place to make the
 * decision than racing the ringer from a broadcast.
 *
 * The call is always allowed through - the assistant answers it, it does not block
 * it - so a decision that arrives late or fails simply leaves the phone ringing
 * normally.
 */
class AiCallScreeningService : CallScreeningService() {

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    override fun onScreenCall(callDetails: Call.Details) {
        // Always let the call through first: this app answers calls, it never
        // silently drops them, and responding immediately keeps the ringer honest.
        respondToCall(callDetails, CallResponse.Builder().build())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            callDetails.callDirection != Call.Details.DIRECTION_INCOMING
        ) {
            return
        }

        val number = callDetails.handle?.schemeSpecificPart.orEmpty()
        val app = application as AiCallAnswerApp

        scope.launch {
            runCatching { screen(app, number) }
                .onFailure { Log.e(TAG, "Screening failed for $number", it) }
        }
    }

    private suspend fun screen(app: AiCallAnswerApp, number: String) {
        val settings = app.settings.current()
        if (settings.mode == AnswerMode.OFF) return

        val decision = app.callPolicy.decide(number, settings)
        Log.i(TAG, "Decision for $number: answer=${decision.answer} (${decision.reason})")

        if (decision.answer) {
            CallAnswerService.start(
                context = applicationContext,
                number = number,
                reason = decision.reason,
                contactName = decision.contactName,
                spamVerdict = decision.spamVerdict?.explanation,
                mode = settings.mode.name,
            )
        } else {
            // Worth recording anyway - "why did it not pick up?" is the first
            // question the user asks when a call gets through.
            app.callHistory.add(
                CallRecord(
                    id = System.currentTimeMillis(),
                    startedAt = System.currentTimeMillis(),
                    number = number,
                    contactName = decision.contactName,
                    mode = settings.mode.name,
                    answered = false,
                    decisionReason = decision.reason,
                    spamVerdict = decision.spamVerdict?.explanation,
                ),
            )
        }
    }

    private companion object {
        const val TAG = "AiCallScreening"
    }
}
