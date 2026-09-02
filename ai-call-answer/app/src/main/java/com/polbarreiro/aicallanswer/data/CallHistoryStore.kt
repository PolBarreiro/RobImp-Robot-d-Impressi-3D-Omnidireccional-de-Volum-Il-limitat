package com.polbarreiro.aicallanswer.data

import android.content.Context
import android.util.Log
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The list of screened calls, kept as a single JSON file. The volume here is a
 * handful of rows a day, so a database would be more machinery than the job needs.
 */
class CallHistoryStore(context: Context) {

    private val file = File(context.filesDir, "call_history.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()

    private val _records = MutableStateFlow(load())
    val records: StateFlow<List<CallRecord>> = _records.asStateFlow()

    suspend fun add(record: CallRecord) = update { listOf(record) + it }

    suspend fun replace(record: CallRecord) = update { existing ->
        existing.map { if (it.id == record.id) record else it }
    }

    suspend fun clear() = update { emptyList() }

    private suspend fun update(transform: (List<CallRecord>) -> List<CallRecord>) {
        mutex.withLock {
            val next = transform(_records.value).take(MAX_RECORDS)
            _records.value = next
            withContext(Dispatchers.IO) {
                runCatching { file.writeText(json.encodeToString(next)) }
                    .onFailure { Log.w(TAG, "Could not persist call history", it) }
            }
        }
    }

    private fun load(): List<CallRecord> {
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString<List<CallRecord>>(file.readText()) }
            .getOrElse {
                Log.w(TAG, "Dropping unreadable call history", it)
                emptyList()
            }
    }

    private companion object {
        const val TAG = "CallHistoryStore"
        const val MAX_RECORDS = 200
    }
}
