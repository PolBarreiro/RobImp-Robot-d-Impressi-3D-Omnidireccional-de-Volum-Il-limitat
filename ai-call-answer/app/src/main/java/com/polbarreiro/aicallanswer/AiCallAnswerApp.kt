package com.polbarreiro.aicallanswer

import android.app.Application
import android.app.role.RoleManager
import android.os.Build
import com.polbarreiro.aicallanswer.ai.LlmEngine
import com.polbarreiro.aicallanswer.ai.ModelRepository
import com.polbarreiro.aicallanswer.call.CallPolicy
import com.polbarreiro.aicallanswer.call.ContactsLookup
import com.polbarreiro.aicallanswer.call.SpamLookup
import com.polbarreiro.aicallanswer.data.CallHistoryStore
import com.polbarreiro.aicallanswer.data.SettingsRepository
import com.polbarreiro.aicallanswer.util.Notifications

/**
 * Holds the handful of objects that outlive any single screen or service.
 *
 * There is not enough here to justify a dependency injection framework - a call
 * arrives, one service handles it, and everything shares the same settings and
 * history.
 */
class AiCallAnswerApp : Application() {

    val settings: SettingsRepository by lazy { SettingsRepository(this) }
    val callHistory: CallHistoryStore by lazy { CallHistoryStore(this) }
    val modelRepository: ModelRepository by lazy { ModelRepository(this) }
    val llmEngine: LlmEngine by lazy { LlmEngine(this) }
    val contactsLookup: ContactsLookup by lazy { ContactsLookup(this) }
    val spamLookup: SpamLookup by lazy { SpamLookup() }
    val callPolicy: CallPolicy by lazy { CallPolicy(contactsLookup, spamLookup) }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
    }

    /**
     * True when the system routes incoming calls to our screening service, which
     * makes the broadcast-receiver fallback redundant.
     */
    fun isScreeningRoleHeld(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val roleManager = getSystemService(RoleManager::class.java) ?: return false
        return runCatching {
            roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
                roleManager.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
        }.getOrDefault(false)
    }
}
