package com.polbarreiro.aicallanswer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polbarreiro.aicallanswer.ai.ModelCatalog
import com.polbarreiro.aicallanswer.ai.ModelState
import com.polbarreiro.aicallanswer.data.AnswerMode
import com.polbarreiro.aicallanswer.data.CallAudioMode
import com.polbarreiro.aicallanswer.data.CallRecord
import com.polbarreiro.aicallanswer.spam.SpamListSource
import com.polbarreiro.aicallanswer.spam.SpamListState
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    model: MainViewModel,
    permissionsGranted: Boolean,
    onRequestPermissions: () -> Unit,
    onRequestScreeningRole: () -> Unit,
    onImportModel: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val settings by model.settings.collectAsState()
    val modelState by model.modelState.collectAsState()
    val history by model.history.collectAsState()
    val selectedModel by model.selectedModel.collectAsState()
    val downloadUrl by model.downloadUrl.collectAsState()
    val spamListState by model.spamListState.collectAsState()
    val spamListRefreshing by model.spamListRefreshing.collectAsState()

    Scaffold(
        topBar = { TopAppBar(title = { Text("AI Call Answer") }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!permissionsGranted) {
                item {
                    SectionCard(
                        title = "Permissions needed",
                        body = "Answering calls needs access to the phone state, the " +
                            "microphone, your contacts, and notifications.",
                    ) {
                        Button(onClick = onRequestPermissions) { Text("Grant permissions") }
                    }
                }
            }

            item {
                val roleHeld = model.isScreeningRoleHeld()
                SectionCard(
                    title = if (roleHeld) "Call screening is active" else "Call screening",
                    body = if (roleHeld) {
                        "Android sends incoming calls here before the phone rings, which " +
                            "gives the assistant time to decide."
                    } else {
                        "Optional, but recommended. Without it the assistant reacts once " +
                            "the phone is already ringing and has less time to look a " +
                            "number up."
                    },
                ) {
                    if (!roleHeld) {
                        OutlinedButton(onClick = onRequestScreeningRole) {
                            Text("Set as screening app")
                        }
                    }
                }
            }

            item {
                ModeSection(current = settings.mode, onSelect = model::setMode)
            }

            item {
                AudioModeSection(current = settings.audioMode, onSelect = model::setAudioMode)
            }

            if (settings.mode == AnswerMode.SPAM_ONLY) {
                item {
                    SpamListSection(
                        state = spamListState,
                        sources = settings.spamSources,
                        apiKey = settings.spamApiKey,
                        refreshing = spamListRefreshing,
                        onToggleSource = model::setSourceEnabled,
                        onApiKeyChange = model::setSpamApiKey,
                        onRefresh = { model.refreshSpamLists() },
                        onOpenUrl = onOpenUrl,
                    )
                }
            }

            item {
                ModelSection(
                    state = modelState,
                    selected = selectedModel,
                    downloadUrl = downloadUrl,
                    accessToken = settings.modelAccessToken,
                    onSelect = model::selectModel,
                    onUrlChange = model::setDownloadUrl,
                    onTokenChange = model::setAccessToken,
                    onDownload = { model.startDownload() },
                    onCancel = { model.cancelDownload() },
                    onDelete = { model.deleteModel() },
                    onImport = onImportModel,
                    onOpenUrl = onOpenUrl,
                )
            }

            item {
                AdvancedSection(
                    greeting = settings.greeting,
                    persona = settings.persona,
                    maxTurns = settings.maxTurns,
                    onGreetingChange = model::setGreeting,
                    onPersonaChange = model::setPersona,
                    onMaxTurnsChange = model::setMaxTurns,
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Recent calls", style = MaterialTheme.typography.titleMedium)
                    if (history.isNotEmpty()) {
                        TextButton(onClick = { model.clearHistory() }) { Text("Clear") }
                    }
                }
            }

            if (history.isEmpty()) {
                item {
                    Text(
                        "Nothing yet. Screened calls will appear here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(history, key = { it.id }) { record -> CallRow(record) }
            }
        }
    }
}

@Composable
private fun ModeSection(current: AnswerMode, onSelect: (AnswerMode) -> Unit) {
    SectionCard(title = "When should the assistant answer?", body = null) {
        ModeOption(
            selected = current == AnswerMode.OFF,
            title = "Never",
            detail = "The assistant stays out of the way. Your phone rings as normal.",
            onSelect = { onSelect(AnswerMode.OFF) },
        )
        ModeOption(
            selected = current == AnswerMode.ALL,
            title = "Every call",
            detail = "Anything that comes in gets picked up and handled.",
            onSelect = { onSelect(AnswerMode.ALL) },
        )
        ModeOption(
            selected = current == AnswerMode.NOT_IN_CONTACTS,
            title = "Everyone except my contacts",
            detail = "People you have saved ring through to you. Everyone else is screened.",
            onSelect = { onSelect(AnswerMode.NOT_IN_CONTACTS) },
        )
        ModeOption(
            selected = current == AnswerMode.SPAM_ONLY,
            title = "Suspected spam only",
            detail = "Checked against spam lists downloaded to this phone. Only numbers " +
                "reported as nuisance calls are answered - everything else rings through.",
            onSelect = { onSelect(AnswerMode.SPAM_ONLY) },
        )
    }
}

@Composable
private fun ModeOption(
    selected: Boolean,
    title: String,
    detail: String,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AudioModeSection(current: CallAudioMode, onSelect: (CallAudioMode) -> Unit) {
    SectionCard(
        title = "Loud or silent?",
        body = "An ordinary app cannot reach a call's digital audio, so the assistant " +
            "works through the handset's own speaker and microphone. That is why this " +
            "choice costs you something either way.",
    ) {
        ModeOption(
            selected = current == CallAudioMode.SPEAKER,
            title = "Loudspeaker",
            detail = "The full conversation works: the assistant is heard by the caller " +
                "and hears them back, so you get a transcript. Anyone near your phone " +
                "hears the exchange too.",
            onSelect = { onSelect(CallAudioMode.SPEAKER) },
        )
        ModeOption(
            selected = current == CallAudioMode.DISCREET,
            title = "Silent",
            detail = "The ringer is suppressed and nothing plays out loud. In exchange " +
                "the microphone usually cannot hear the caller, so expect a notification " +
                "that names the caller and why it was screened, but often no transcript.",
            onSelect = { onSelect(CallAudioMode.DISCREET) },
        )

        if (current == CallAudioMode.DISCREET) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Silencing the ringer before it sounds needs the call screening role " +
                    "above. Without it, grant Do Not Disturb access instead, or the phone " +
                    "will ring briefly before the assistant picks up.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SpamListSection(
    state: SpamListState,
    sources: List<SpamListSource>,
    apiKey: String,
    refreshing: Boolean,
    onToggleSource: (String, Boolean) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val lastRefresh = remember(state.lastRefreshAt) {
        if (state.lastRefreshAt == 0L) {
            null
        } else {
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(state.lastRefreshAt))
        }
    }

    SectionCard(
        title = "Spam lists",
        body = "Public lists of reported nuisance numbers, downloaded to this phone once " +
            "a day. Checks happen offline, so no number that calls you is ever sent to " +
            "anyone.",
    ) {
        Text(
            if (state.hasData) {
                "${state.totalNumbers} numbers" +
                    (lastRefresh?.let { ", updated $it" } ?: "")
            } else {
                "Not downloaded yet"
            },
            style = MaterialTheme.typography.bodyMedium,
        )

        Spacer(Modifier.height(12.dp))

        sources.forEach { source ->
            val status = state.sources.firstOrNull { it.sourceId == source.id }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(source.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        buildString {
                            append(source.region)
                            append(" · ")
                            append(source.licence)
                            status?.lastError?.let { append(" · $it") }
                            if (status?.lastError == null && (status?.numbersLoaded ?: 0) > 0) {
                                append(" · ${status?.numbersLoaded} numbers")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status?.lastError != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    TextButton(onClick = { onOpenUrl(source.homepage) }) { Text("Source") }
                }
                Switch(
                    checked = source.enabled,
                    onCheckedChange = { onToggleSource(source.id, it) },
                )
            }
        }

        if (sources.any { it.apiKeyHeader != null && it.enabled }) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = apiKey,
                onValueChange = onApiKeyChange,
                label = { Text("Free api.data.gov key") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(12.dp))
        Button(onClick = onRefresh, enabled = !refreshing) {
            Text(if (refreshing) "Updating…" else "Update now")
        }
    }
}

@Composable
private fun ModelSection(
    state: ModelState,
    selected: com.polbarreiro.aicallanswer.ai.ModelOption,
    downloadUrl: String,
    accessToken: String,
    onSelect: (com.polbarreiro.aicallanswer.ai.ModelOption) -> Unit,
    onUrlChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onImport: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    SectionCard(
        title = "Voice model",
        body = "The app ships without a model to keep the download small. Pick one below " +
            "and fetch it once - it then runs entirely on this phone, and calls are " +
            "never sent anywhere.",
    ) {
        when (state) {
            is ModelState.Ready -> {
                Text(
                    "Installed: ${state.option?.displayName ?: state.file.name} " +
                        "(${state.file.length() / 1_000_000} MB)",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onDelete) { Text("Remove model") }
            }

            is ModelState.Downloading -> {
                Text(
                    "Downloading ${state.bytesDone / 1_000_000} MB " +
                        "of ${state.bytesTotal / 1_000_000} MB",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { state.fraction },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onCancel) { Text("Cancel") }
            }

            else -> {
                if (state is ModelState.Failed) {
                    Text(
                        state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer(Modifier.height(8.dp))
                }

                ModelCatalog.all.forEach { option ->
                    ModeOption(
                        selected = option.id == selected.id,
                        title = "${option.displayName} · ${option.approximateSizeLabel}",
                        detail = option.description,
                        onSelect = { onSelect(option) },
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    "Gemma is free to use but sits behind Google's licence. Open the model " +
                        "page once to accept it, then download.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))

                OutlinedTextField(
                    value = downloadUrl,
                    onValueChange = onUrlChange,
                    label = { Text("Download link (.task)") },
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = accessToken,
                    onValueChange = onTokenChange,
                    label = { Text("Access token (only if the host asks for one)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onDownload) { Text("Download") }
                    OutlinedButton(onClick = { onOpenUrl(selected.licenceUrl) }) {
                        Text("Model page")
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onImport) { Text("Import a .task file instead") }
            }
        }
    }
}

@Composable
private fun AdvancedSection(
    greeting: String,
    persona: String,
    maxTurns: Int,
    onGreetingChange: (String) -> Unit,
    onPersonaChange: (String) -> Unit,
    onMaxTurnsChange: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    SectionCard(title = "What the assistant says", body = null) {
        TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "Hide" else "Customise")
        }

        if (expanded) {
            OutlinedTextField(
                value = greeting,
                onValueChange = onGreetingChange,
                label = { Text("Opening line") },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = persona,
                onValueChange = onPersonaChange,
                label = { Text("Standing instructions to the model") },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Turns before hanging up: $maxTurns")
                Spacer(Modifier.width(12.dp))
                OutlinedButton(onClick = { onMaxTurnsChange(maxTurns - 1) }) { Text("-") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { onMaxTurnsChange(maxTurns + 1) }) { Text("+") }
            }
        }
    }
}

@Composable
private fun CallRow(record: CallRecord) {
    var expanded by remember { mutableStateOf(false) }
    val time = remember(record.startedAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(record.startedAt))
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = expanded, onClick = { expanded = !expanded }),
        colors = CardDefaults.cardColors(),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(record.displayName, style = MaterialTheme.typography.titleSmall)
                Text(
                    time,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (record.answered) "Answered · ${record.decisionReason}"
                else "Rang through · ${record.decisionReason}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val summary = record.summary ?: record.callerSaid.takeIf { it.isNotBlank() }
            if (summary != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (expanded && record.transcript.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                record.transcript.forEach { turn ->
                    Text(
                        (if (turn.fromCaller) "Caller: " else "Assistant: ") + turn.text,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Default,
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    body: String?,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            Modifier
                .background(MaterialTheme.colorScheme.surface)
                .padding(16.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (body != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

