package com.polbarreiro.aicallanswer.ai

import android.content.Context
import android.net.Uri
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** Progress of the one-time model download, surfaced to the settings screen. */
sealed interface ModelState {
    data object Absent : ModelState

    data class Downloading(
        val bytesDone: Long,
        val bytesTotal: Long,
    ) : ModelState {
        val fraction: Float
            get() = if (bytesTotal > 0) (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f) else 0f
    }

    data class Ready(val file: File, val option: ModelOption?) : ModelState

    data class Failed(val message: String) : ModelState
}

/**
 * Owns the downloaded model file: where it lives, whether it is usable, and the
 * progress of fetching it.
 */
class ModelRepository(private val context: Context) {

    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    private val _state = MutableStateFlow<ModelState>(ModelState.Absent)
    val state: StateFlow<ModelState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun fileFor(option: ModelOption): File = File(modelsDir, "${option.id}.task")

    /** The partially written file a download appends to, so a retry can resume. */
    fun partialFileFor(option: ModelOption): File = File(modelsDir, "${option.id}.task.part")

    /** The model currently installed, if any. */
    fun installedFile(): File? = modelsDir.listFiles()
        ?.firstOrNull { it.isFile && it.extension == "task" && it.length() > MIN_PLAUSIBLE_BYTES }

    fun isReady(): Boolean = installedFile() != null

    fun refresh() {
        val file = installedFile()
        _state.value = if (file != null) {
            ModelState.Ready(file, ModelCatalog.byId(file.nameWithoutExtension))
        } else {
            ModelState.Absent
        }
    }

    fun reportProgress(bytesDone: Long, bytesTotal: Long) {
        _state.value = ModelState.Downloading(bytesDone, bytesTotal)
    }

    fun reportFailure(message: String) {
        _state.value = ModelState.Failed(message)
    }

    suspend fun delete(): Boolean = withContext(Dispatchers.IO) {
        val removed = modelsDir.listFiles()?.all { it.delete() } ?: true
        refresh()
        removed
    }

    /**
     * Copies a `.task` bundle the user downloaded themselves - the escape hatch for
     * when the host blocks direct downloads or renames a file.
     */
    suspend fun importFrom(uri: Uri, option: ModelOption): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val target = fileFor(option)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                } ?: error("Could not open the selected file")

                if (target.length() < MIN_PLAUSIBLE_BYTES) {
                    target.delete()
                    error("That file is too small to be a model bundle")
                }
                refresh()
                target
            }.onFailure { reportFailure(it.message ?: "Import failed") }
        }

    private companion object {
        /** Anything smaller than this is an error page, not a model. */
        const val MIN_PLAUSIBLE_BYTES = 20L * 1024 * 1024
    }
}
