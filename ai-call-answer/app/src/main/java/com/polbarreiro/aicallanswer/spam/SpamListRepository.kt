package com.polbarreiro.aicallanswer.spam

import android.content.Context
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/** Outcome of the most recent attempt at one source. */
@Serializable
data class SourceStatus(
    val sourceId: String,
    val name: String,
    val numbersLoaded: Int = 0,
    val lastError: String? = null,
)

@Serializable
data class SpamListState(
    val lastRefreshAt: Long = 0,
    /**
     * When a refresh was last *tried*, successfully or not. Kept apart from
     * [lastRefreshAt] so a failed attempt backs off instead of retrying on every
     * incoming call.
     */
    val lastAttemptAt: Long = 0,
    val totalNumbers: Int = 0,
    val sources: List<SourceStatus> = emptyList(),
) {
    val hasData: Boolean get() = totalNumbers > 0

    fun isStale(now: Long = System.currentTimeMillis()): Boolean =
        now - lastRefreshAt >= REFRESH_INTERVAL_MS

    fun mayRetry(now: Long = System.currentTimeMillis()): Boolean =
        now - lastAttemptAt >= MIN_RETRY_INTERVAL_MS

    companion object {
        /** Once a day, as the lists themselves are rebuilt daily at best. */
        val REFRESH_INTERVAL_MS: Long = TimeUnit.DAYS.toMillis(1)

        /** After a failure, wait this long before trying again. */
        val MIN_RETRY_INTERVAL_MS: Long = TimeUnit.HOURS.toMillis(1)
    }
}

/**
 * Downloads community spam-number lists once a day and answers "is this number
 * reported?" offline afterwards.
 *
 * This replaced a per-call web search. Searching the web while the phone was
 * ringing was slow, fragile, and quietly told a search engine every number that
 * called the user. Downloading whole public lists is faster at the moment it
 * matters, works without a network, and reveals nothing about who is calling.
 *
 * Numbers are held as a sorted [LongArray] of nine-digit keys - about 160 KB for
 * twenty thousand numbers, and a binary search per call.
 */
class SpamListRepository(
    private val context: Context,
    private val sourcesProvider: suspend () -> List<SpamListSource>,
    private val apiKeyProvider: suspend () -> String,
) {

    private val numbersFile = File(context.filesDir, "spam_numbers.bin")
    private val stateFile = File(context.filesDir, "spam_lists.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val refreshMutex = Mutex()

    @Volatile
    private var numbers: LongArray? = null

    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<SpamListState> = _state.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /**
     * Synchronous by design: it is called while deciding whether to answer a
     * ringing phone, and a binary search over an in-memory array is quick enough
     * to do there.
     */
    fun isSpam(number: String): Boolean {
        val key = PhoneKey.of(number) ?: return false
        val loaded = numbers ?: loadNumbers().also { numbers = it }
        return loaded.isNotEmpty() && loaded.binarySearch(key) >= 0
    }

    /** Warms the in-memory array so the first call of the day is not the one that pays. */
    suspend fun preload() = withContext(Dispatchers.IO) {
        if (numbers == null) numbers = loadNumbers()
    }

    /**
     * Refreshes the lists if a day has passed. Safe to call often - it is a
     * timestamp check until the day is up.
     */
    suspend fun refreshIfStale(force: Boolean = false): SpamListState {
        if (!force && !shouldRefresh()) return _state.value

        return refreshMutex.withLock {
            if (!force && !shouldRefresh()) return@withLock _state.value

            _refreshing.value = true
            try {
                withContext(Dispatchers.IO) { download() }
            } finally {
                _refreshing.value = false
            }
        }
    }

    private fun shouldRefresh(): Boolean {
        val state = _state.value
        return state.isStale() && state.mayRetry()
    }

    private suspend fun download(): SpamListState {
        val sources = sourcesProvider().filter { it.enabled }
        val apiKey = apiKeyProvider()
        val merged = sortedSetOf<Long>()
        val statuses = mutableListOf<SourceStatus>()

        for (source in sources) {
            val result = runCatching { fetch(source, apiKey) }
            result
                .onSuccess { parsed ->
                    merged += parsed
                    statuses += SourceStatus(source.id, source.name, parsed.size)
                }
                .onFailure { error ->
                    Log.w(TAG, "Could not refresh ${source.name}", error)
                    statuses += SourceStatus(
                        sourceId = source.id,
                        name = source.name,
                        numbersLoaded = 0,
                        lastError = error.message ?: error::class.java.simpleName,
                    )
                }
        }

        val now = System.currentTimeMillis()

        // A refresh where every source failed must not wipe a list that still
        // works - yesterday's numbers beat none at all. Switching every source
        // off is not a failure, though, and must genuinely empty the list.
        val everySourceFailed = sources.isNotEmpty() && statuses.all { it.lastError != null }
        if (everySourceFailed && _state.value.hasData) {
            val kept = _state.value.copy(lastAttemptAt = now, sources = statuses)
            saveState(kept)
            return kept
        }

        val array = merged.toLongArray()
        saveNumbers(array)
        numbers = array

        val next = SpamListState(
            lastRefreshAt = now,
            lastAttemptAt = now,
            totalNumbers = array.size,
            sources = statuses,
        )
        saveState(next)
        return next
    }

    private fun fetch(source: SpamListSource, apiKey: String): Set<Long> {
        if (source.apiKeyHeader != null && apiKey.isBlank()) {
            error("Needs a free API key, which has not been set")
        }

        val request = Request.Builder()
            .url(source.url)
            .header("User-Agent", USER_AGENT)
            .apply {
                if (source.apiKeyHeader != null) header(source.apiKeyHeader, apiKey)
            }
            .build()

        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) error("The list came back empty")

            val parsed = SpamListParser.parse(body, source.format)
            if (parsed.isEmpty()) error("No usable numbers in the downloaded list")
            parsed
        }
    }

    private fun loadNumbers(): LongArray = runCatching {
        if (!numbersFile.exists()) return@runCatching LongArray(0)
        DataInputStream(numbersFile.inputStream().buffered()).use { input ->
            val size = input.readInt()
            LongArray(size) { input.readLong() }
        }
    }.getOrElse {
        Log.w(TAG, "Dropping unreadable spam list", it)
        LongArray(0)
    }

    private fun saveNumbers(array: LongArray) {
        runCatching {
            DataOutputStream(numbersFile.outputStream().buffered()).use { output ->
                output.writeInt(array.size)
                array.forEach(output::writeLong)
            }
        }.onFailure { Log.w(TAG, "Could not persist the spam list", it) }
    }

    private fun loadState(): SpamListState = runCatching {
        if (stateFile.exists()) {
            json.decodeFromString<SpamListState>(stateFile.readText())
        } else {
            SpamListState()
        }
    }.getOrElse { SpamListState() }

    private fun saveState(state: SpamListState) {
        _state.value = state
        runCatching { stateFile.writeText(json.encodeToString(state)) }
            .onFailure { Log.w(TAG, "Could not persist the list state", it) }
    }

    private companion object {
        const val TAG = "SpamListRepository"
        const val USER_AGENT = "AiCallAnswer/1.0 (Android; open-source spam list client)"

        val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(3, TimeUnit.MINUTES)
                .build()
        }
    }
}
