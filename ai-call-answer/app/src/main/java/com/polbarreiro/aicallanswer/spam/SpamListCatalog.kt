package com.polbarreiro.aicallanswer.spam

import kotlinx.serialization.Serializable

/** How a downloaded list is laid out. */
enum class ListFormat {
    /** One number per line, or comma-separated. Also copes with a leading header. */
    PLAIN,

    /** Comma or semicolon separated, number in the first column. */
    CSV,

    /** JSON where the number lives under any key whose name mentions "phone". */
    JSON,
}

/**
 * One list of reported spam numbers the app can download.
 *
 * Every built-in source is public-domain data published for exactly this purpose,
 * fetched with a plain unauthenticated GET. Nothing about the user - not the
 * number that called, not an identifier - is sent to any of them: the whole list
 * is downloaded and every check happens offline afterwards.
 */
@Serializable
data class SpamListSource(
    val id: String,
    val name: String,
    val region: String,
    val url: String,
    val format: ListFormat,
    val licence: String,
    val homepage: String,
    val enabled: Boolean = true,
    val builtIn: Boolean = true,
    /**
     * Header name for sources that gate access behind a free key, e.g. the FTC's
     * `X-Api-Key`. The key itself is stored in settings, never here.
     */
    val apiKeyHeader: String? = null,
)

object SpamListCatalog {

    /**
     * Spain. Around twenty thousand numbers, one per line in national 9-digit
     * form, rebuilt by the maintainer every day.
     */
    val SPAIN = SpamListSource(
        id = "es-lista-telefonos-spam",
        name = "Spanish spam numbers",
        region = "Spain",
        url = "https://raw.githubusercontent.com/mv12star/lista-telefonos-spam/main/lista_numeros_spam.txt",
        format = ListFormat.PLAIN,
        licence = "Unlicense (public domain)",
        homepage = "https://github.com/mv12star/lista-telefonos-spam",
        enabled = true,
    )

    /** A small crowdsourced list in international format, several countries. */
    val INTERNATIONAL = SpamListSource(
        id = "int-phone-blacklist",
        name = "Crowdsourced international blacklist",
        region = "International",
        url = "https://raw.githubusercontent.com/Oros42/phone-blacklist/master/blacklist.csv",
        format = ListFormat.CSV,
        licence = "Unlicense (public domain)",
        homepage = "https://github.com/Oros42/phone-blacklist",
        enabled = true,
    )

    /**
     * United States. The FTC publishes every number reported to the Do Not Call
     * registry each weekday. It needs a free api.data.gov key, so it stays off
     * until one is supplied.
     */
    val FTC_DNC = SpamListSource(
        id = "us-ftc-dnc",
        name = "FTC Do Not Call reports",
        region = "United States",
        url = "https://api.ftc.gov/v0/dnc-complaints?items_per_page=5000",
        format = ListFormat.JSON,
        licence = "US Government public domain",
        homepage = "https://www.ftc.gov/developer/api/v0/endpoints/do-not-call-dnc-reported-calls-data-api",
        enabled = false,
        apiKeyHeader = "X-Api-Key",
    )

    val builtIn: List<SpamListSource> = listOf(SPAIN, INTERNATIONAL, FTC_DNC)
}
