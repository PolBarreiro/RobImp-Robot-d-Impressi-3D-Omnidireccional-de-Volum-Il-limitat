package com.polbarreiro.aicallanswer.data

/**
 * How loud the loudspeaker is while the assistant is holding a call.
 *
 * The assistant always uses the loudspeaker - it is the only audio path an
 * ordinary app can reach - so this is about how much of the room it fills, not
 * whether it makes a sound at all. [LOW] is quiet, never silent: at zero the
 * caller cannot hear the assistant and the microphone cannot hear the caller,
 * which does not screen the call so much as abandon it.
 */
enum class SpeakerLevel {
    /** Whatever the phone's call volume was already set to. */
    NORMAL,

    /** Turned down to the quietest setting the conversation still survives. */
    LOW;

    companion object {
        fun fromName(name: String?): SpeakerLevel =
            entries.firstOrNull { it.name == name } ?: NORMAL
    }
}
