package com.polbarreiro.aicallanswer.spam

/**
 * Turns a phone number written in any of the shapes these lists use into a single
 * comparable key.
 *
 * The lists disagree about formatting - Spain publishes bare 9-digit national
 * numbers, the crowdsourced list uses `+33…`, the FTC uses 10-digit NANP - and an
 * incoming call can arrive in any of those forms too. Comparing the last nine
 * digits normalises all of it: `+34600123456`, `0034 600 123 456` and `600123456`
 * all reduce to the same key.
 *
 * Nine digits is the shortest national number length in play, so it is as much as
 * can be compared without dropping real digits. Two numbers in different countries
 * can in principle collide on their last nine digits; in this app the cost of that
 * is that the assistant answers a call it would otherwise let ring, which is the
 * mode's whole purpose, so it is a fair trade for matching across formats.
 */
object PhoneKey {

    private const val COMPARABLE_DIGITS = 9
    private const val MIN_DIGITS = 4
    private const val MAX_DIGITS = 15

    /** Null when [raw] holds nothing that could be a phone number. */
    fun of(raw: String): Long? {
        var digits = raw.filter { it.isDigit() }
        if (digits.length > 2 && digits.startsWith("00")) {
            digits = digits.substring(2)
        }
        if (digits.length < MIN_DIGITS || digits.length > MAX_DIGITS) return null

        val comparable = if (digits.length <= COMPARABLE_DIGITS) {
            digits
        } else {
            digits.takeLast(COMPARABLE_DIGITS)
        }
        return comparable.toLongOrNull()
    }
}
