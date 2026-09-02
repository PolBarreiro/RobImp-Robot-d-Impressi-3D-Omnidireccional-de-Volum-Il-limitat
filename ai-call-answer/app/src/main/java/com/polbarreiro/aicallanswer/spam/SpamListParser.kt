package com.polbarreiro.aicallanswer.spam

/**
 * Pulls phone numbers out of a downloaded list.
 *
 * Deliberately forgiving: these are community files that gain a header row or
 * change separator between one day and the next, and a parser that breaks on that
 * would silently leave the user unprotected.
 */
object SpamListParser {

    private val PHONE_FIELD = Regex(
        """"([^"]*phone[^"]*)"\s*:\s*"?\+?([0-9()\-.\s]{4,20})"?""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(body: String, format: ListFormat): Set<Long> = when (format) {
        ListFormat.PLAIN -> parsePlain(body)
        ListFormat.CSV -> parseCsv(body)
        ListFormat.JSON -> parseJson(body)
    }

    private fun parsePlain(body: String): Set<Long> =
        body.splitToSequence('\n', ',', ';', '\r')
            .mapNotNull { PhoneKey.of(it) }
            .toSet()

    private fun parseCsv(body: String): Set<Long> =
        body.lineSequence()
            .mapNotNull { line -> line.split(',', ';').firstOrNull() }
            .mapNotNull { PhoneKey.of(it) }
            .toSet()

    private fun parseJson(body: String): Set<Long> =
        PHONE_FIELD.findAll(body)
            .mapNotNull { PhoneKey.of(it.groupValues[2]) }
            .toSet()
}
