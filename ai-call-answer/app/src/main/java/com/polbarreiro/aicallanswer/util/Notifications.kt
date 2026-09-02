package com.polbarreiro.aicallanswer.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.polbarreiro.aicallanswer.R
import com.polbarreiro.aicallanswer.data.CallAudioMode
import com.polbarreiro.aicallanswer.data.CallRecord
import com.polbarreiro.aicallanswer.ui.MainActivity

object Notifications {

    const val CHANNEL_RESULTS = "call_results"
    const val CHANNEL_ACTIVE_CALL = "active_call"
    const val CHANNEL_DOWNLOAD = "model_download"

    const val ID_ACTIVE_CALL = 1001
    const val ID_DOWNLOAD = 1002

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RESULTS,
                context.getString(R.string.channel_results),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.channel_results_desc)
            },
        )

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ACTIVE_CALL,
                context.getString(R.string.channel_active_call),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.channel_active_call_desc)
                setShowBadge(false)
            },
        )

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DOWNLOAD,
                context.getString(R.string.channel_download),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.channel_download_desc)
                setShowBadge(false)
            },
        )
    }

    /** The notification shown while the assistant is holding a call. */
    fun activeCall(context: Context, number: String, status: String): Notification =
        NotificationCompat.Builder(context, CHANNEL_ACTIVE_CALL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notif_active_title, number))
            .setContentText(status)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .build()

    fun download(context: Context, label: String, done: Long, total: Long): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOAD)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notif_download_title, label))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))

        if (total > 0) {
            val percent = ((done * 100) / total).toInt()
            builder.setContentText("$percent%  ·  ${done.toMegabytes()} / ${total.toMegabytes()} MB")
            builder.setProgress(100, percent, false)
        } else {
            builder.setContentText("${done.toMegabytes()} MB")
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    /**
     * The push the user actually cares about: who rang, and what they wanted.
     */
    fun postCallResult(context: Context, record: CallRecord) {
        val said = record.summary?.takeIf { it.isNotBlank() }
            ?: record.callerSaid.takeIf { it.isNotBlank() }
            ?: if (record.audioMode == CallAudioMode.DISCREET.name) {
                // Silence here means the microphone never had a chance, not that
                // the caller said nothing. Saying so avoids a misleading push.
                context.getString(R.string.notif_result_discreet, record.decisionReason)
            } else {
                context.getString(R.string.notif_result_nothing_said)
            }

        val detail = buildString {
            append(said)
            val transcript = record.transcript.joinToString("\n") { turn ->
                val who = if (turn.fromCaller) {
                    context.getString(R.string.label_caller)
                } else {
                    context.getString(R.string.label_assistant)
                }
                "$who: ${turn.text}"
            }
            if (transcript.isNotBlank()) {
                append("\n\n")
                append(transcript)
            }
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_RESULTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notif_result_title, record.displayName))
            .setContentText(said)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setAutoCancel(true)
            .setContentIntent(openApp(context))
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(record.id.toInt(), notification)
        }
    }

    private fun openApp(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun Long.toMegabytes(): String = "%.0f".format(this / 1_000_000.0)
}
