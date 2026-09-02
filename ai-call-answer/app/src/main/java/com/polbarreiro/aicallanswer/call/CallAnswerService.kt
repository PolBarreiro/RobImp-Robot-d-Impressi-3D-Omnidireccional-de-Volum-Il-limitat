package com.polbarreiro.aicallanswer.call

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.polbarreiro.aicallanswer.AiCallAnswerApp
import com.polbarreiro.aicallanswer.R
import com.polbarreiro.aicallanswer.data.CallAudioMode
import com.polbarreiro.aicallanswer.data.CallRecord
import com.polbarreiro.aicallanswer.data.Turn
import com.polbarreiro.aicallanswer.speech.SpeechToText
import com.polbarreiro.aicallanswer.speech.Tts
import com.polbarreiro.aicallanswer.util.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Picks up an incoming call and holds a short conversation with whoever is on the
 * other end, then hangs up and pushes a notification saying who rang and what they
 * wanted.
 *
 * Everything here is best-effort: if the model is missing, speech recognition is
 * unavailable, or the caller says nothing, the call still gets answered, closed
 * politely, and reported. Leaving a stranger on a silent open line is the one
 * outcome worth engineering against.
 */
class CallAnswerService : Service() {

    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Default + job)
    private var session: Job? = null

    private lateinit var audioController: CallAudioController
    private lateinit var tts: Tts
    private lateinit var stt: SpeechToText

    private val app: AiCallAnswerApp get() = application as AiCallAnswerApp

    private val telecomManager: TelecomManager
        get() = getSystemService(Context.TELECOM_SERVICE) as TelecomManager

    private val telephonyManager: TelephonyManager
        get() = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        audioController = CallAudioController(this)
        tts = Tts(this)
        stt = SpeechToText(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val number = intent?.getStringExtra(EXTRA_NUMBER).orEmpty()
        val reason = intent?.getStringExtra(EXTRA_REASON) ?: "Answering"
        val contactName = intent?.getStringExtra(EXTRA_CONTACT_NAME)
        val spamVerdict = intent?.getStringExtra(EXTRA_SPAM_VERDICT)
        val mode = intent?.getStringExtra(EXTRA_MODE).orEmpty()

        startForegroundWith(number, getString(R.string.status_answering))

        if (session?.isActive == true) {
            Log.i(TAG, "A call is already being handled; ignoring $number")
            return START_NOT_STICKY
        }

        session = scope.launch {
            runCatching { handleCall(number, reason, contactName, spamVerdict, mode) }
                .onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    Log.e(TAG, "The call session failed", error)
                }
            cleanUp()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun handleCall(
        number: String,
        reason: String,
        contactName: String?,
        spamVerdict: String?,
        mode: String,
    ) {
        val settings = app.settings.current()
        val record = CallRecord(
            id = System.currentTimeMillis(),
            startedAt = System.currentTimeMillis(),
            number = number,
            contactName = contactName,
            mode = mode,
            audioMode = settings.audioMode.name,
            answered = false,
            decisionReason = reason,
            spamVerdict = spamVerdict,
        )
        app.callHistory.add(record)

        if (!canAnswerCalls()) {
            finishWithoutAnswering(record, "Permission to answer calls has not been granted")
            return
        }

        // A beat of ringing makes the pickup feel less robotic - but in discreet
        // mode the whole point is that nothing is heard, so it is answered at once.
        if (settings.audioMode == CallAudioMode.SPEAKER) {
            delay(RING_BEFORE_ANSWER_MS)
        } else {
            // Belt and braces: with the screening role the ringer was already
            // suppressed in the screening response, but the broadcast fallback
            // has no such opportunity.
            audioController.silenceRinger()
        }

        if (!acceptCall()) {
            finishWithoutAnswering(record, "The system refused the answer request")
            return
        }

        audioController.engage(settings.audioMode)
        updateStatus(number, getString(R.string.status_listening))

        val transcript = mutableListOf<Turn>()

        val speechReady = tts.init()
        val modelFile = app.modelRepository.installedFile()
        val modelReady = modelFile != null && app.llmEngine.load(modelFile).isSuccess
        if (modelFile != null && !modelReady) {
            Log.w(TAG, "Model present but would not load; falling back to scripted replies")
        }

        say(settings.greeting, speechReady, transcript)

        var turnsTaken = 0
        var consecutiveSilences = 0

        while (scope.isActive &&
            turnsTaken < settings.maxTurns &&
            consecutiveSilences < MAX_CONSECUTIVE_SILENCES &&
            isCallStillActive()
        ) {
            val heard = stt.listen(
                silenceMs = SILENCE_BETWEEN_WORDS_MS,
                hardTimeoutMs = settings.silenceTimeoutSeconds * 1000L,
            )

            if (heard.isNullOrBlank()) {
                consecutiveSilences++
                if (consecutiveSilences < MAX_CONSECUTIVE_SILENCES) {
                    say(getString(R.string.prompt_still_there), speechReady, transcript)
                }
                continue
            }

            consecutiveSilences = 0
            transcript += Turn(fromCaller = true, text = heard)
            turnsTaken++
            updateStatus(number, heard.take(60))

            val reply = if (modelReady) {
                app.llmEngine.nextReply(settings.persona, transcript)
            } else {
                null
            } ?: scriptedReply(turnsTaken)

            if (!isCallStillActive()) break
            say(reply, speechReady, transcript)
        }

        if (isCallStillActive()) {
            say(getString(R.string.prompt_goodbye), speechReady, transcript)
            endCall()
        }

        val summary = if (modelReady) app.llmEngine.summarise(transcript) else null
        val finished = record.copy(
            answered = true,
            transcript = transcript,
            summary = summary,
        )
        app.callHistory.replace(finished)
        Notifications.postCallResult(this, finished)
    }

    /**
     * What the assistant says when the model is unavailable. Not clever, but it
     * still gets a name and a reason out of most callers.
     */
    private fun scriptedReply(turn: Int): String = when (turn) {
        1 -> getString(R.string.scripted_who)
        2 -> getString(R.string.scripted_why)
        else -> getString(R.string.scripted_close)
    }

    private suspend fun say(text: String, speechReady: Boolean, transcript: MutableList<Turn>) {
        transcript += Turn(fromCaller = false, text = text)
        if (speechReady) {
            tts.speak(text)
        } else {
            // Without a voice there is nothing to play, but the pause keeps the
            // conversation loop from spinning and still lets the caller talk.
            delay(SILENT_TURN_MS)
        }
    }

    private suspend fun finishWithoutAnswering(record: CallRecord, why: String) {
        Log.w(TAG, why)
        val finished = record.copy(answered = false, decisionReason = "${record.decisionReason} - $why")
        app.callHistory.replace(finished)
    }

    private fun canAnswerCalls(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun acceptCall(): Boolean = runCatching {
        telecomManager.acceptRingingCall()
        true
    }.onFailure { Log.e(TAG, "acceptRingingCall failed", it) }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun endCall(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            telecomManager.endCall()
        } else {
            false
        }
    }.onFailure { Log.w(TAG, "endCall failed", it) }.getOrDefault(false)

    /** False once the caller has hung up or the user has taken the call over. */
    @SuppressLint("MissingPermission")
    private fun isCallStillActive(): Boolean = runCatching {
        @Suppress("DEPRECATION")
        telephonyManager.callState != TelephonyManager.CALL_STATE_IDLE
    }.getOrDefault(true)

    private fun startForegroundWith(number: String, status: String) {
        val label = number.ifBlank { getString(R.string.unknown_number) }
        val notification = Notifications.activeCall(this, label, status)
        // Android 14 refuses a microphone-typed foreground service when the record
        // permission is missing, and Android 12 restricts background starts. Neither
        // should take the process down - the call still needs closing cleanly.
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    Notifications.ID_ACTIVE_CALL,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(Notifications.ID_ACTIVE_CALL, notification)
            }
        }.onFailure { Log.w(TAG, "Could not go to the foreground", it) }
    }

    private fun updateStatus(number: String, status: String) {
        val label = number.ifBlank { getString(R.string.unknown_number) }
        runCatching {
            NotificationManagerCompat.from(this)
                .notify(Notifications.ID_ACTIVE_CALL, Notifications.activeCall(this, label, status))
        }
    }

    private suspend fun cleanUp() {
        audioController.release()
        tts.shutdown()
        app.llmEngine.release()
    }

    override fun onDestroy() {
        audioController.release()
        tts.shutdown()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CallAnswerService"

        private const val EXTRA_NUMBER = "number"
        private const val EXTRA_REASON = "reason"
        private const val EXTRA_CONTACT_NAME = "contact_name"
        private const val EXTRA_SPAM_VERDICT = "spam_verdict"
        private const val EXTRA_MODE = "mode"

        /** A beat of ringing before picking up, so the call does not feel automated. */
        private const val RING_BEFORE_ANSWER_MS = 1_500L
        private const val SILENCE_BETWEEN_WORDS_MS = 2_000L
        private const val SILENT_TURN_MS = 2_000L
        private const val MAX_CONSECUTIVE_SILENCES = 2

        fun start(
            context: Context,
            number: String,
            reason: String,
            contactName: String?,
            spamVerdict: String?,
            mode: String,
        ) {
            val intent = Intent(context, CallAnswerService::class.java)
                .putExtra(EXTRA_NUMBER, number)
                .putExtra(EXTRA_REASON, reason)
                .putExtra(EXTRA_CONTACT_NAME, contactName)
                .putExtra(EXTRA_SPAM_VERDICT, spamVerdict)
                .putExtra(EXTRA_MODE, mode)
            runCatching { context.startForegroundService(intent) }
                .onFailure {
                    // Android 12 and up can refuse a foreground start from the
                    // background. Exempting the app from battery optimisation is what
                    // fixes this in practice - see the README.
                    Log.e(TAG, "The system refused to start the answering service", it)
                }
        }
    }
}
