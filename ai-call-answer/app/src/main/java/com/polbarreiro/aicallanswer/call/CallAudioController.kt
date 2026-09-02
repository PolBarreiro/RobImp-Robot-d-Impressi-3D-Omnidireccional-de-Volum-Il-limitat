package com.polbarreiro.aicallanswer.call

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log

/**
 * Puts the live call on the loudspeaker for the duration of the assistant's turn,
 * and restores whatever the phone was doing afterwards.
 *
 * On stock Android an ordinary app cannot inject audio into the cellular uplink or
 * tap the downlink - those paths are reserved for the platform dialer. Routing the
 * call to the speaker is what makes the assistant workable without those
 * privileges: the model's replies play out loud into the handset's own microphone
 * path, and the caller's voice comes out of the speaker where the recogniser can
 * hear it. It is an acoustic loop rather than a digital one, so quality depends on
 * the handset, and it is the reason a quiet room matters.
 */
class CallAudioController(context: Context) {

    private val audioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var previousSpeakerState: Boolean? = null
    private var changedCommunicationDevice = false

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
        }.onFailure { Log.w(TAG, "Could not restore audio routing", it) }
        previousSpeakerState = null
        changedCommunicationDevice = false
    }

    private companion object {
        const val TAG = "CallAudioController"
    }
}
