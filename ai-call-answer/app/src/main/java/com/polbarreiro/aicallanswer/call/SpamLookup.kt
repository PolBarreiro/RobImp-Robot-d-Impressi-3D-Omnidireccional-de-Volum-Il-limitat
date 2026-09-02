package com.polbarreiro.aicallanswer.call

import android.util.Log
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request

/** What a web lookup concluded about a number. */
data class SpamVerdict(
    val isSpam: Boolean,
    val confidence: Int,
    val explanation: String,
) {
    companion object {
        fun unknown(reason: String) = SpamVerdict(false, 0, reason)
    }
}

/**
 * A quick web search on the caller's number, used by the "spam only" mode.
 *
 * The phone is ringing while this runs, so the whole thing is capped at a couple
 * of seconds and a timeout is treated as "not spam" - letting an unknown call
 * through is a far smaller mistake than robot-answering the school.
 *
 * Two backends: Google's Programmable Search JSON API when the user has supplied a
 * key (the supported, quota-backed route), and a plain HTML search otherwise so the
 * feature works with no setup.
 */
class SpamLookup {

    private val cache = LinkedHashMap<String, CachedVerdict>(16, 0.75f, true)

    suspend fun check(
        number: String,
        apiKey: String = "",
        engineId: String = "",
    ): SpamVerdict {
        if (number.isBlank()) return SpamVerdict.unknown("No caller ID")

        cached(number)?.let { return it }

        val verdict = try {
            withTimeout(LOOKUP_BUDGET_MS) {
                withContext(Dispatchers.IO) {
                    if (apiKey.isNotBlank() && engineId.isNotBlank()) {
                        searchViaApi(number, apiKey, engineId)
                    } else {
                        searchViaHtml(number)
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.i(TAG, "Spam lookup for $number timed out", e)
            SpamVerdict.unknown("Lookup timed out")
        } catch (e: IOException) {
            Log.i(TAG, "Spam lookup for $number failed", e)
            SpamVerdict.unknown("Lookup unavailable")
        }

        remember(number, verdict)
        return verdict
    }

    private fun searchViaApi(number: String, apiKey: String, engineId: String): SpamVerdict {
        val url = "https://www.googleapis.com/customsearch/v1" +
            "?key=${apiKey.encoded()}" +
            "&cx=${engineId.encoded()}" +
            "&num=10" +
            "&q=${query(number).encoded()}"

        val body = fetch(url) ?: return SpamVerdict.unknown("Search API unreachable")
        return score(body, number)
    }

    private fun searchViaHtml(number: String): SpamVerdict {
        val url = "https://html.duckduckgo.com/html/?q=${query(number).encoded()}"
        val body = fetch(url) ?: return SpamVerdict.unknown("Search unreachable")
        return score(body, number)
    }

    private fun query(number: String) = "\"$number\" spam OR scam OR telemarketing"

    private fun fetch(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en,es;q=0.8")
            .build()

        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.i(TAG, "Search returned HTTP ${response.code}")
                null
            } else {
                response.body?.string()?.take(MAX_BODY_CHARS)
            }
        }
    }

    /**
     * Counts spam markers in the result text. Reverse-lookup sites are what usually
     * surface for a nuisance number, so a hit on both a marker word and one of those
     * sites is a much stronger signal than either alone.
     */
    private fun score(body: String, number: String): SpamVerdict {
        val text = body.lowercase()
        val matchedMarkers = SPAM_MARKERS.filter { it in text }
        val matchedSites = REPORTING_SITES.filter { it in text }

        var confidence = matchedMarkers.size * 12 + matchedSites.size * 15
        if (matchedMarkers.isNotEmpty() && matchedSites.isNotEmpty()) confidence += 20
        confidence = confidence.coerceAtMost(100)

        val isSpam = confidence >= SPAM_THRESHOLD
        val explanation = when {
            matchedMarkers.isEmpty() && matchedSites.isEmpty() ->
                "Nothing on the web links $number to nuisance calls"

            isSpam -> "Reported online as: ${matchedMarkers.take(3).joinToString(", ")}"
                .takeIf { matchedMarkers.isNotEmpty() }
                ?: "Listed on ${matchedSites.first()}"

            else -> "Weak signals only (confidence $confidence%)"
        }
        return SpamVerdict(isSpam, confidence, explanation)
    }

    private fun cached(number: String): SpamVerdict? = synchronized(cache) {
        val entry = cache[number] ?: return null
        if (System.currentTimeMillis() - entry.storedAt > CACHE_TTL_MS) {
            cache.remove(number)
            null
        } else {
            entry.verdict
        }
    }

    private fun remember(number: String, verdict: SpamVerdict) = synchronized(cache) {
        // A timed-out lookup should not be cached as a settled answer.
        if (verdict.confidence == 0 && verdict.explanation.contains("timed out")) return
        cache[number] = CachedVerdict(verdict, System.currentTimeMillis())
        while (cache.size > CACHE_ENTRIES) {
            cache.remove(cache.keys.first())
        }
    }

    private fun String.encoded(): String = URLEncoder.encode(this, "UTF-8")

    private data class CachedVerdict(val verdict: SpamVerdict, val storedAt: Long)

    private companion object {
        const val TAG = "SpamLookup"

        /** The phone is ringing - anything slower than this is not worth waiting for. */
        const val LOOKUP_BUDGET_MS = 2_500L
        const val CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000
        const val CACHE_ENTRIES = 300
        const val MAX_BODY_CHARS = 200_000
        const val SPAM_THRESHOLD = 35

        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Mobile Safari/537.36"

        val SPAM_MARKERS = listOf(
            "spam", "scam", "fraud", "robocall", "telemarketer", "telemarketing",
            "nuisance call", "unwanted call", "phishing", "cold call", "scam likely",
            // Spanish and Catalan, since the number ranges differ by market.
            "estafa", "llamada spam", "llamadas spam", "telefonía", "molesta",
            "trucada spam", "publicidad",
        )

        val REPORTING_SITES = listOf(
            "shouldianswer", "listaspam", "tellows", "whocallsme", "800notes",
            "unknownphone", "quiendetecta", "responderono",
        )

        val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(1500, TimeUnit.MILLISECONDS)
                .readTimeout(2000, TimeUnit.MILLISECONDS)
                .callTimeout(2500, TimeUnit.MILLISECONDS)
                .build()
        }
    }
}
