package com.polbarreiro.aicallanswer.call

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.polbarreiro.aicallanswer.data.SpeakerLevel
import kotlin.math.ceil
import kotlin.math.max

/**
 * Owns the handset's audio routing and call volume for the length of a screened
 * call, and puts both back afterwards.
 *
 * On stock Android an ordinary app cannot inject audio into the cellular uplink or
 * tap the downlink - those paths are reserved for the platform dialer. Routing the
 * call to the loudspeaker is what makes the assistant workable without those
 * privileges: the model's replies play out loud into the handset's own microphone
 * path, and the caller's voice comes out of the speaker where the recogniser can
 * hear it.
 *
 * That acoustic loop is also why the volume has a floor. Turning the speaker down
 * quietens both halves at once - what the caller hears of the assistant, and what
 * the recogniser hears of the caller - so [SpeakerLevel.LOW] aims for the quietest
 * setting that still works rather than the quietest the hardware allows.
 */
class CallAudioController(context: Context) {

    private val audioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var previousSpeakerState: Boolean? = null
    private var changedCommunicationDevice = false
    private var previousCallVolume: Int? = null
    private var handedBack = false

    fun engageSpeaker() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val speaker = audioManager.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (speaker != null) {
                    changedCommunicationDevice = audioManager.setCommunicationDevice(speaker)
                }
            } else {
                previousSpeakerState = audioManager.isSpeakerphoneOn
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = true
            }
        }.onFailure { Log.w(TAG, "Could not route the call to the speaker", it) }
    }

    /**
     * Sets the call volume for this call only. The level the user had before is
     * remembered on the first change and restored in [release].
     */
    fun applyLevel(level: SpeakerLevel, lowPercent: Int) {
        runCatching {
            val stream = AudioManager.STREAM_VOICE_CALL
            val maxVolume = audioManager.getStreamMaxVolume(stream)
            if (previousCallVolume == null) {
                previousCallVolume = audioManager.getStreamVolume(stream)
            }

            val target = when (level) {
                SpeakerLevel.NORMAL -> previousCallVolume ?: return
                SpeakerLevel.LOW -> quietestWorkableVolume(maxVolume, lowPercent)
            }
            audioManager.setStreamVolume(stream, target, 0)
            Log.i(TAG, "Call volume set to $target of $maxVolume for $level")
        }.onFailure { Log.w(TAG, "Could not change the call volume", it) }
    }

    /**
     * The quiet setting, with the margin that keeps the conversation alive.
     *
     * Devices disagree wildly about how many volume steps they expose - some have
     * five, some fifteen - so the setting is a percentage of the device's own
     * range rather than a fixed index. The result is then clamped so it can never
     * land on zero, or below whatever the platform reports as its own minimum for
     * the call stream.
     */
    private fun quietestWorkableVolume(maxVolume: Int, lowPercent: Int): Int {
        val floor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            max(audioManager.getStreamMinVolume(AudioManager.STREAM_VOICE_CALL), 1)
        } else {
            1
        }
        val scaled = ceil(maxVolume * lowPercent.coerceIn(5, 100) / 100.0).toInt()
        return scaled.coerceIn(floor, maxVolume)
    }

    fun release() {
        // A call the user took over is still in progress. Yanking the route back
        // to the earpiece at that moment would cut the caller off mid-sentence
        // from wherever the phone happens to be sitting, so it is left alone.
        if (handedBack) {
            previousSpeakerState = null
            changedCommunicationDevice = false
            return
        }

        runCatching {
            previousCallVolume?.let {
                audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, it, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (changedCommunicationDevice) audioManager.clearCommunicationDevice()
            } else {
                previousSpeakerState?.let {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = it
                }
            }
        }.onFailure { Log.w(TAG, "Could not restore the audio settings", it) }
        previousSpeakerState = null
        changedCommunicationDevice = false
        previousCallVolume = null
    }

    /**
     * Hands the call back to the user: the volume goes back to whatever it was,
     * but the speaker stays on, because they may well be across the room from the
     * phone. Switching to the earpiece is one tap in the system's own call UI.
     */
    fun handBackToUser() {
        runCatching {
            previousCallVolume?.let {
                audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, it, 0)
            }
        }.onFailure { Log.w(TAG, "Could not restore the call volume", it) }
        previousCallVolume = null
        handedBack = true
    }

    private companion object {
        const val TAG = "CallAudioController"
    }
}
