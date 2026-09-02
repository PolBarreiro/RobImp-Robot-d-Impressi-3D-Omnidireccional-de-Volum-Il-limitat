package com.polbarreiro.aicallanswer.data

/**
 * How the assistant handles the handset's audio while it is on a call.
 *
 * This is a real trade-off, not a cosmetic preference - see [SPEAKER] and
 * [DISCREET].
 */
enum class CallAudioMode {
    /**
     * The call is routed to the loudspeaker. The assistant's replies play out
     * loud and the caller's voice comes back out of the speaker, where the
     * recogniser can hear it.
     *
     * This is the only mode in which the conversation actually works end to end,
     * because an ordinary app cannot reach the call's digital audio path. The
     * cost is that the exchange is audible to anyone near the phone.
     */
    SPEAKER,

    /**
     * The ringer is silenced and the call is kept off the loudspeaker.
     *
     * The room stays quiet, which is the point. What you give up is the
     * transcript: with the audio on the earpiece, the microphone usually hears
     * little or nothing of the caller, so the notification will often say only
     * that the call was answered and what the number was flagged as.
     */
    DISCREET;

    companion object {
        fun fromName(name: String?): CallAudioMode =
            entries.firstOrNull { it.name == name } ?: SPEAKER
    }
}
