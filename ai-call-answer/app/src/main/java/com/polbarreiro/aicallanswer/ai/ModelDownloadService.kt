package com.polbarreiro.aicallanswer.ai

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.polbarreiro.aicallanswer.AiCallAnswerApp
import com.polbarreiro.aicallanswer.util.Notifications
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Fetches a `.task` model bundle in the background, resuming a partial file when
 * the host supports ranged requests. Downloads run in a foreground service so a
 * half-gigabyte transfer is not killed the moment the user leaves the app.
 */
class ModelDownloadService : Service() {

    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO + job)
    private var activeDownload: Job? = null

    private val repository: ModelRepository
        get() = (application as AiCallAnswerApp).modelRepository

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                activeDownload?.cancel()
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val option = ModelCatalog.byId(intent?.getStringExtra(EXTRA_MODEL_ID))
            ?: ModelCatalog.default
        val url = intent?.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() }
            ?: option.downloadUrl
        val token = intent?.getStringExtra(EXTRA_TOKEN).orEmpty()

        runCatching { startForegroundWith(option.displayName, 0, option.approximateBytes) }
            .onFailure { android.util.Log.w("ModelDownload", "Could not go to the foreground", it) }

        activeDownload?.cancel()
        activeDownload = scope.launch {
            val result = runCatching { download(option, url, token) }
            result
                .onSuccess { repository.refresh() }
                .onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    repository.reportFailure(error.readableMessage())
                }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun download(option: ModelOption, url: String, token: String): File {
        val target = repository.fileFor(option)
        val partial = repository.partialFileFor(option)
        val alreadyHave = if (partial.exists()) partial.length() else 0L

        val request = Request.Builder()
            .url(url)
            .apply {
                if (token.isNotBlank()) header("Authorization", "Bearer $token")
                if (alreadyHave > 0) header("Range", "bytes=$alreadyHave-")
            }
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException(describeHttpFailure(response.code, url))
            }

            // A server that ignored our Range header restarts the file from zero.
            val resuming = response.code == 206 && alreadyHave > 0
            val body = response.body ?: throw IOException("Empty response from the server")
            val expected = body.contentLength().let { length ->
                if (length > 0) length + (if (resuming) alreadyHave else 0L) else option.approximateBytes
            }

            var written = if (resuming) alreadyHave else 0L
            partial.parentFile?.mkdirs()

            body.byteStream().use { input ->
                java.io.FileOutputStream(partial, resuming).use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    var lastNotifiedAt = 0L
                    while (true) {
                        scope.coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read

                        val now = System.currentTimeMillis()
                        if (now - lastNotifiedAt > PROGRESS_INTERVAL_MS) {
                            lastNotifiedAt = now
                            repository.reportProgress(written, expected)
                            updateNotification(option.displayName, written, expected)
                        }
                    }
                    output.flush()
                }
            }
        }

        if (partial.length() < MIN_PLAUSIBLE_BYTES) {
            partial.delete()
            throw IOException(
                "The download finished with only ${partial.length() / 1_000_000} MB. " +
                    "That is usually a licence page instead of the model - open the model " +
                    "page, accept the Gemma terms, then try again.",
            )
        }

        if (target.exists()) target.delete()
        if (!partial.renameTo(target)) {
            throw IOException("Could not move the finished download into place")
        }
        return target
    }

    private fun describeHttpFailure(code: Int, url: String): String = when (code) {
        401, 403 ->
            "The host refused the download ($code). Gemma models sit behind a licence: " +
                "open the model page, accept the terms, and either sign in or paste an " +
                "access token in the app."

        404 ->
            "Nothing at that address (404). The host has probably renamed the file - open " +
                "the model page and paste the current .task link.\n$url"

        else -> "The download failed with HTTP $code"
    }

    private fun startForegroundWith(label: String, done: Long, total: Long) {
        val notification = Notifications.download(this, label, done, total)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                Notifications.ID_DOWNLOAD,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(Notifications.ID_DOWNLOAD, notification)
        }
    }

    private fun updateNotification(label: String, done: Long, total: Long) {
        runCatching {
            androidx.core.app.NotificationManagerCompat.from(this)
                .notify(Notifications.ID_DOWNLOAD, Notifications.download(this, label, done, total))
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun Throwable.readableMessage(): String =
        message?.takeIf { it.isNotBlank() } ?: this::class.java.simpleName

    companion object {
        private const val EXTRA_MODEL_ID = "model_id"
        private const val EXTRA_URL = "url"
        private const val EXTRA_TOKEN = "token"
        private const val ACTION_CANCEL = "cancel"

        private const val BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_INTERVAL_MS = 400L
        private const val MIN_PLAUSIBLE_BYTES = 20L * 1024 * 1024

        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .followRedirects(true)
                .followSslRedirects(true)
                .connectTimeout(java.time.Duration.ofSeconds(30))
                .readTimeout(java.time.Duration.ofMinutes(10))
                .build()
        }

        fun start(context: Context, option: ModelOption, url: String, token: String) {
            val intent = Intent(context, ModelDownloadService::class.java)
                .putExtra(EXTRA_MODEL_ID, option.id)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_TOKEN, token)
            context.startForegroundService(intent)
        }

        fun cancel(context: Context) {
            val intent = Intent(context, ModelDownloadService::class.java).setAction(ACTION_CANCEL)
            context.startService(intent)
        }
    }
}
