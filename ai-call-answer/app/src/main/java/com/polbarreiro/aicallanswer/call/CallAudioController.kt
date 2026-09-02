package com.polbarreiro.aicallanswer.call

import android.app.NotificationManager
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.polbarreiro.aicallanswer.data.CallAudioMode

/**
 * Owns the handset's audio routing for the length of a screened call, and puts it
 * back afterwards.
 *
 * On stock Android an ordinary app cannot inject audio into the cellular uplink or
 * tap the downlink - those paths are reserved for the platform dialer. Routing the
 * call to the loudspeaker is what makes the assistant workable without those
 * privileges: the model's replies play out loud into the handset's own microphone
 * path, and the caller's voice comes out of the speaker where the recogniser can
 * hear it. It is an acoustic loop rather than a digital one, which is why
 * [CallAudioMode.DISCREET] can keep the room quiet but cannot keep the transcript.
 */
class CallAudioController(private val context: Context) {

    private val audioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var previousSpeakerState: Boolean? = null
    private var changedCommunicationDevice = false
    private var mutedRinger = false

    fun engage(mode: CallAudioMode) {
        when (mode) {
            CallAudioMode.SPEAKER -> route(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, speakerphone = true)
            CallAudioMode.DISCREET -> route(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, speakerphone = false)
        }
    }

    private fun route(deviceType: Int, speakerphone: Boolean) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val device = audioManager.availableCommunicationDevices
                    .firstOrNull { it.type == deviceType }
                if (device != null) {
                    changedCommunicationDevice = audioManager.setCommunicationDevice(device)
                }
            } else {
                previousSpeakerState = audioManager.isSpeakerphoneOn
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = speakerphone
            }
        }.onFailure { Log.w(TAG, "Could not set the call audio route", it) }
    }

    /**
     * Silences the ringer for a call we are about to answer discreetly.
     *
     * Only needed on the broadcast-receiver path: when the app holds the call
     * screening role the ringer is suppressed properly, through the screening
     * response, before the phone ever makes a sound.
     *
     * Muting the ring stream needs Do Not Disturb access on Android 6 and up. If
     * that has not been granted the phone rings briefly, which is a worse
     * experience but not a broken one, so it is logged rather than escalated.
     */
    fun silenceRinger() {
        if (!canChangeRingerPolicy()) {
            Log.i(TAG, "No Do Not Disturb access, so the ringer may sound briefly")
            return
        }
        runCatching {
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_RING,
                AudioManager.ADJUST_MUTE,
                0,
            )
            mutedRinger = true
        }.onFailure { Log.w(TAG, "Could not silence the ringer", it) }
    }

    private fun canChangeRingerPolicy(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val notificationManager =
            context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { notificationManager.isNotificationPolicyAccessGranted }
            .getOrDefault(false)
    }

    fun release() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (changedCommunicationDevice) audioManager.clearCommunicationDevice()
            } else {
                previousSpeakerState?.let {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = it
                }
            }
            if (mutedRinger) {
                audioManager.adjustStreamVolume(
                    AudioManager.STREAM_RING,
                    AudioManager.ADJUST_UNMUTE,
                    0,
                )
            }
        }.onFailure { Log.w(TAG, "Could not restore audio routing", it) }
        previousSpeakerState = null
        changedCommunicationDevice = false
        mutedRinger = false
    }

    private companion object {
        const val TAG = "CallAudioController"
    }
}
