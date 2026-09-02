package com.polbarreiro.aicallanswer.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.polbarreiro.aicallanswer.AiCallAnswerApp
import com.polbarreiro.aicallanswer.ai.ModelCatalog
import com.polbarreiro.aicallanswer.ai.ModelDownloadService
import com.polbarreiro.aicallanswer.ai.ModelOption
import com.polbarreiro.aicallanswer.ai.ModelState
import com.polbarreiro.aicallanswer.data.AnswerMode
import com.polbarreiro.aicallanswer.data.SpeakerLevel
import com.polbarreiro.aicallanswer.data.AppSettings
import com.polbarreiro.aicallanswer.data.CallRecord
import com.polbarreiro.aicallanswer.spam.SpamListState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AiCallAnswerApp

    val settings: StateFlow<AppSettings> = app.settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val modelState: StateFlow<ModelState> = app.modelRepository.state

    val history: StateFlow<List<CallRecord>> = app.callHistory.records

    val spamListState: StateFlow<SpamListState> = app.spamLists.state

    val spamListRefreshing: StateFlow<Boolean> = app.spamLists.refreshing

    private val _selectedModel = MutableStateFlow(ModelCatalog.default)
    val selectedModel: StateFlow<ModelOption> = _selectedModel.asStateFlow()

    private val _downloadUrl = MutableStateFlow(ModelCatalog.default.downloadUrl)
    val downloadUrl: StateFlow<String> = _downloadUrl.asStateFlow()

    fun setMode(mode: AnswerMode) = viewModelScope.launch { app.settings.setMode(mode) }

    fun setDefaultSpeakerLevel(level: SpeakerLevel) =
        viewModelScope.launch { app.settings.setDefaultSpeakerLevel(level) }

    fun setLowVolumePercent(percent: Int) =
        viewModelScope.launch { app.settings.setLowVolumePercent(percent) }

    fun setSourceEnabled(sourceId: String, enabled: Boolean) = viewModelScope.launch {
        app.settings.setSourceEnabled(sourceId, enabled)
        // The enabled set changed, so yesterday's merge is no longer what the user
        // asked for - rebuild it now rather than at the next daily refresh.
        app.spamLists.refreshIfStale(force = true)
    }

    fun setSpamApiKey(key: String) = viewModelScope.launch { app.settings.setSpamApiKey(key) }

    fun refreshSpamLists() = viewModelScope.launch { app.spamLists.refreshIfStale(force = true) }

    fun setGreeting(text: String) = viewModelScope.launch { app.settings.setGreeting(text) }

    fun setPersona(text: String) = viewModelScope.launch { app.settings.setPersona(text) }

    fun setMaxTurns(turns: Int) = viewModelScope.launch { app.settings.setMaxTurns(turns) }

    fun setAccessToken(token: String) =
        viewModelScope.launch { app.settings.setModelAccessToken(token) }

    fun selectModel(option: ModelOption) {
        _selectedModel.value = option
        _downloadUrl.value = option.downloadUrl
    }

    fun setDownloadUrl(url: String) {
        _downloadUrl.value = url
    }

    fun startDownload() = viewModelScope.launch {
        val token = app.settings.current().modelAccessToken
        val option = _selectedModel.value
        app.settings.setModelId(option.id)
        ModelDownloadService.start(app, option, _downloadUrl.value, token)
    }

    fun cancelDownload() = ModelDownloadService.cancel(app)

    fun importModel(uri: Uri) = viewModelScope.launch {
        app.modelRepository.importFrom(uri, _selectedModel.value)
    }

    fun deleteModel() = viewModelScope.launch { app.modelRepository.delete() }

    fun refreshModelState() = app.modelRepository.refresh()

    fun clearHistory() = viewModelScope.launch { app.callHistory.clear() }

    fun isScreeningRoleHeld(): Boolean = app.isScreeningRoleHeld()
}
