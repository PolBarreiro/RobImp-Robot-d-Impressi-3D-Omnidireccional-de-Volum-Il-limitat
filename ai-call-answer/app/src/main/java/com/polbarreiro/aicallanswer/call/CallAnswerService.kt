package com.polbarreiro.aicallanswer.call

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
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
import com.polbarreiro.aicallanswer.data.CallRecord
import com.polbarreiro.aicallanswer.data.SpeakerLevel
import com.polbarreiro.aicallanswer.data.Turn
import com.polbarreiro.aicallanswer.speech.SpeechToText
import com.polbarreiro.aicallanswer.speech.Tts
import com.polbarreiro.aicallanswer.util.Notifications
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Picks up an incoming call and holds a short conversation with whoever is on the
 * other end, then hangs up and pushes a notification saying who rang and what they
 * wanted.
 *
 * While the call is live the user gets two controls in the ongoing notification,
 * which is the only interface reachable with the phone locked in a pocket:
 *
 *  - **Speak** hands the call over. The assistant stops mid-sentence, the volume
 *    goes back to normal, and what is left is an ordinary phone call the user is
 *    already connected to. The call is never hung up on the way out.
 *  - **Silence** turns the speaker down to the quietest setting the assistant can
 *    still work at, for when the user would rather not broadcast the call but is
 *    happy to let it run.
 *
 * Doing nothing is the third option and needs no button.
 *
 * Everything else here is best-effort: if the model is missing, speech recognition
 * is unavailable, or the caller says nothing, the call still gets answered, closed
 * politely, and reported. Leaving a stranger on a silent open line is the one
 * outcome worth engineering against.
 */
class CallAnswerService : Service() {

    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Default + job)
    private var session: Job? = null

    private val takenOver = AtomicBoolean(false)
    private val silenced = AtomicBoolean(false)

    @Volatile
    private var currentRecord: CallRecord? = null

    @Volatile
    private var currentNumber: String = ""

    /**
     * Copy-on-write because the take-over path reads it from another coroutine at
     * the same moment the cancelled session may still be appending to it.
     */
    private val transcript = CopyOnWriteArrayList<Turn>()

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
        when (intent?.action) {
            ACTION_TAKE_OVER -> {
                handleTakeOver()
                return START_NOT_STICKY
            }

            ACTION_SILENCE -> {
                handleSilence()
                return START_NOT_STICKY
            }
        }

        val number = intent?.getStringExtra(EXTRA_NUMBER).orEmpty()
        val reason = intent?.getStringExtra(EXTRA_REASON) ?: "Answering"
        val contactName = intent?.getStringExtra(EXTRA_CONTACT_NAME)
        val spamVerdict = intent?.getStringExtra(EXTRA_SPAM_VERDICT)
        val mode = intent?.getStringExtra(EXTRA_MODE).orEmpty()

        currentNumber = number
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

    /**
     * The user pressed Speak. Stop talking immediately, give the call back, and
     * get out of the way - without ending it, because they want to take it.
     */
    private fun handleTakeOver() {
        // A control can outlive the call it belonged to - the caller hung up as
        // the user reached for the button. Nothing to hand back in that case.
        if (currentRecord == null) {
            stopSelf()
            return
        }
        if (!takenOver.compareAndSet(false, true)) return
        Log.i(TAG, "User took over the call")

        // Cancelling interrupts whatever the session is blocked on - a phrase
        // being spoken, or the recogniser waiting for the caller.
        session?.cancel()
        runCatching { tts.shutdown() }
        audioController.handBackToUser()

        scope.launch {
            finish(answered = true, takenOverByUser = true)
            // The session was cancelled before its own cleanup could run, so the
            // model is released here instead.
            app.llmEngine.release()
            ServiceCompat.stopForeground(
                this@CallAnswerService,
                ServiceCompat.STOP_FOREGROUND_REMOVE,
            )
            stopSelf()
        }
    }

    /** The user pressed Silence. Keep going, quietly. */
    private fun handleSilence() {
        if (currentRecord == null) {
            stopSelf()
            return
        }
        if (!silenced.compareAndSet(false, true)) return
        Log.i(TAG, "User silenced the call")

        scope.launch {
            val lowPercent = app.settings.current().lowVolumePercent
            audioController.applyLevel(SpeakerLevel.LOW, lowPercent)
            updateStatus(currentNumber, getString(R.string.status_silenced))
        }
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
            answered = false,
            decisionReason = reason,
            spamVerdict = spamVerdict,
        )
        currentRecord = record
        app.callHistory.add(record)

        if (!canAnswerCalls()) {
            finishWithoutAnswering(record, "Permission to answer calls has not been granted")
            return
        }

        // Let the ringer sound briefly. Picking up on the first fraction of a second
        // is both jarring for the caller and a hint that nobody human is there.
        delay(RING_BEFORE_ANSWER_MS)

        if (!acceptCall()) {
            finishWithoutAnswering(record, "The system refused the answer request")
            return
        }

        audioController.engageSpeaker()
        if (settings.defaultSpeakerLevel == SpeakerLevel.LOW) {
            silenced.set(true)
            audioController.applyLevel(SpeakerLevel.LOW, settings.lowVolumePercent)
        }
        updateStatus(number, getString(R.string.status_listening))

        val speechReady = tts.init()
        val modelFile = app.modelRepository.installedFile()
        val modelReady = modelFile != null && app.llmEngine.load(modelFile).isSuccess
        if (modelFile != null && !modelReady) {
            Log.w(TAG, "Model present but would not load; falling back to scripted replies")
        }

        say(settings.greeting, speechReady)

        var turnsTaken = 0
        var consecutiveSilences = 0

        while (scope.isActive &&
            !takenOver.get() &&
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
                    say(getString(R.string.prompt_still_there), speechReady)
                }
                continue
            }

            consecutiveSilences = 0
            transcript += Turn(fromCaller = true, text = heard)
            turnsTaken++
            if (!silenced.get()) updateStatus(number, heard.take(60))

            val reply = if (modelReady) {
                app.llmEngine.nextReply(settings.persona, transcript)
            } else {
                null
            } ?: scriptedReply(turnsTaken)

            if (!isCallStillActive() || takenOver.get()) break
            say(reply, speechReady)
        }

        if (takenOver.get()) return

        if (isCallStillActive()) {
            say(getString(R.string.prompt_goodbye), speechReady)
            endCall()
        }

        val summary = if (modelReady) app.llmEngine.summarise(transcript) else null
        finish(answered = true, takenOverByUser = false, summary = summary)
    }

    /**
     * Writes the call to history and pushes the result notification.
     *
     * Runs uncancellable, because the take-over path calls it right after
     * cancelling the session and the record must still be written. There is no
     * notification when the user took the call themselves - they were there.
     */
    private suspend fun finish(
        answered: Boolean,
        takenOverByUser: Boolean,
        summary: String? = null,
    ) = withContext(NonCancellable) {
        val record = currentRecord ?: return@withContext
        val finished = record.copy(
            answered = answered,
            takenOver = takenOverByUser,
            transcript = transcript.toList(),
            summary = summary,
        )
        currentRecord = finished
        app.callHistory.replace(finished)

        if (!takenOverByUser) {
            Notifications.postCallResult(this@CallAnswerService, finished)
        }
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

    private suspend fun say(text: String, speechReady: Boolean) {
        if (takenOver.get()) return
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
        val finished = record.copy(
            answered = false,
            decisionReason = "${record.decisionReason} - $why",
        )
        currentRecord = finished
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
        val notification = buildActiveNotification(number, status)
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
        runCatching {
            NotificationManagerCompat.from(this)
                .notify(Notifications.ID_ACTIVE_CALL, buildActiveNotification(number, status))
        }
    }

    private fun buildActiveNotification(number: String, status: String) =
        Notifications.activeCall(
            context = this,
            number = number.ifBlank { getString(R.string.unknown_number) },
            status = status,
            silenced = silenced.get(),
            takeOverIntent = controlIntent(ACTION_TAKE_OVER, REQUEST_TAKE_OVER),
            silenceIntent = controlIntent(ACTION_SILENCE, REQUEST_SILENCE),
        )

    private fun controlIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, CallAnswerService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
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

        private const val ACTION_TAKE_OVER = "take_over"
        private const val ACTION_SILENCE = "silence"
        private const val REQUEST_TAKE_OVER = 10
        private const val REQUEST_SILENCE = 11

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
