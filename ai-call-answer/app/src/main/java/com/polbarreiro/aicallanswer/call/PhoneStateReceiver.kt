package com.polbarreiro.aicallanswer.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import android.util.Log
import com.polbarreiro.aicallanswer.AiCallAnswerApp
import com.polbarreiro.aicallanswer.data.AnswerMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Fallback path for when the call screening role is held by another app - most
 * often the OEM dialer, which the user may not want to replace.
 *
 * This fires as the phone starts ringing rather than before it, so there is less
 * time to decide, but the outcome is the same.
 */
class PhoneStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        if (state != TelephonyManager.EXTRA_STATE_RINGING) return

        @Suppress("DEPRECATION")
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()

        val app = context.applicationContext as AiCallAnswerApp

        // A pending result keeps the process alive across the lookup, which can
        // touch the network in spam mode.
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default + SupervisorJob()).launch {
            try {
                val settings = app.settings.current()
                if (settings.mode == AnswerMode.OFF) return@launch
                if (app.isScreeningRoleHeld()) {
                    // The screening service already handled this call.
                    return@launch
                }

                val decision = app.callPolicy.decide(number, settings)
                Log.i(TAG, "Decision for $number: answer=${decision.answer} (${decision.reason})")
                if (decision.answer) {
                    CallAnswerService.start(
                        context = app,
                        number = number,
                        reason = decision.reason,
                        contactName = decision.contactName,
                        spamVerdict = decision.spamVerdict,
                        mode = settings.mode.name,
                    )
                } else {
                    app.refreshSpamListsInBackground()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Could not handle the ringing call", e)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "PhoneStateReceiver"
    }
}
