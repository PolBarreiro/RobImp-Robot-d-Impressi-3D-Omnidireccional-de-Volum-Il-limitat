package com.polbarreiro.aicallanswer

import android.app.Application
import android.app.role.RoleManager
import android.os.Build
import android.util.Log
import com.polbarreiro.aicallanswer.ai.LlmEngine
import com.polbarreiro.aicallanswer.ai.ModelRepository
import com.polbarreiro.aicallanswer.call.CallPolicy
import com.polbarreiro.aicallanswer.call.ContactsLookup
import com.polbarreiro.aicallanswer.data.CallHistoryStore
import com.polbarreiro.aicallanswer.data.SettingsRepository
import com.polbarreiro.aicallanswer.spam.SpamListRepository
import com.polbarreiro.aicallanswer.util.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Holds the handful of objects that outlive any single screen or service.
 *
 * There is not enough here to justify a dependency injection framework - a call
 * arrives, one service handles it, and everything shares the same settings,
 * history and spam lists.
 */
class AiCallAnswerApp : Application() {

    private val appScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    val settings: SettingsRepository by lazy { SettingsRepository(this) }
    val callHistory: CallHistoryStore by lazy { CallHistoryStore(this) }
    val modelRepository: ModelRepository by lazy { ModelRepository(this) }
    val llmEngine: LlmEngine by lazy { LlmEngine(this) }
    val contactsLookup: ContactsLookup by lazy { ContactsLookup(this) }

    val spamLists: SpamListRepository by lazy {
        SpamListRepository(
            context = this,
            sourcesProvider = { settings.current().spamSources },
            apiKeyProvider = { settings.current().spamApiKey },
        )
    }

    val callPolicy: CallPolicy by lazy { CallPolicy(contactsLookup, spamLists) }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)

        appScope.launch {
            // Loading the list up front means the first screened call of the day
            // does not pay for reading it off disk.
            spamLists.preload()
            refreshSpamLists()
        }
    }

    /**
     * Brings the spam lists up to date if a day has passed. Never blocks a call:
     * callers fire this off and forget it.
     */
    fun refreshSpamListsInBackground() {
        appScope.launch { refreshSpamLists() }
    }

    private suspend fun refreshSpamLists() {
        runCatching { spamLists.refreshIfStale() }
            .onFailure { Log.w(TAG, "Spam list refresh failed", it) }
    }

    /**
     * True when the system routes incoming calls to our screening service, which
     * makes the broadcast-receiver fallback redundant - and is the only way to
     * suppress the ringer before it sounds.
     */
    fun isScreeningRoleHeld(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val roleManager = getSystemService(RoleManager::class.java) ?: return false
        return runCatching {
            roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
                roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        }.getOrDefault(false)
    }

    private companion object {
        const val TAG = "AiCallAnswerApp"
    }
}
