package com.polbarreiro.aicallanswer.data

/**
 * Which incoming calls the assistant is allowed to pick up.
 */
enum class AnswerMode {
    /** Answer every incoming call. */
    ALL,

    /** Answer anything that is not in the phone's contact list. */
    NOT_IN_CONTACTS,

    /** Answer only numbers a web lookup flags as spam. Everything else rings normally. */
    SPAM_ONLY,

    /** The assistant never picks up. Useful as a kill switch without uninstalling. */
    OFF;

    companion object {
        fun fromName(name: String?): AnswerMode =
            entries.firstOrNull { it.name == name } ?: OFF
    }
}
