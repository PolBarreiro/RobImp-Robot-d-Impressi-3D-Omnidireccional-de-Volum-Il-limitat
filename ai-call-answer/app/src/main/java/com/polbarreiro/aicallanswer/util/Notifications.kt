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
import com.polbarreiro.aicallanswer.data.CallRecord
import com.polbarreiro.aicallanswer.ui.MainActivity

object Notifications {

    const val CHANNEL_RESULTS = "call_results"

    /**
     * Versioned id. A channel's importance is fixed once it has been created, and
     * this one was raised so its Speak / Silence buttons reach the lock screen on
     * phones that already had the previous version installed.
     */
    const val CHANNEL_ACTIVE_CALL = "active_call_v2"
    const val CHANNEL_DOWNLOAD = "model_download"

    const val ID_ACTIVE_CALL = 1001
    const val ID_DOWNLOAD = 1002

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        // Superseded by CHANNEL_ACTIVE_CALL, which needed a new id to take a
        // higher importance. Left behind it would show as a dead channel in the
        // app's notification settings.
        runCatching { manager.deleteNotificationChannel("active_call") }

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
                // High, so the controls appear as a banner and on the lock screen
                // the moment the assistant picks up - but silent, because a chime
                // during a live call would be played straight down the line.
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.channel_active_call_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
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

    /**
     * The notification shown while the assistant is holding a call, carrying the
     * two controls that let the user step in.
     *
     * This is the only interface available mid-call: the phone is usually locked
     * and against the user's leg. So it is marked public, so the buttons render on
     * the lock screen, and immediate, so it appears the instant the assistant
     * picks up rather than after the usual foreground-service delay. Neither
     * button asks the user to unlock first - by the time they have, the caller has
     * hung up.
     */
    fun activeCall(
        context: Context,
        number: String,
        status: String,
        silenced: Boolean,
        takeOverIntent: PendingIntent,
        silenceIntent: PendingIntent,
    ): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_ACTIVE_CALL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.notif_active_title, number))
            .setContentText(status)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                R.drawable.ic_notification,
                context.getString(R.string.action_speak),
                takeOverIntent,
            )

        // Once it is quiet there is nothing left for the button to do, so it goes
        // away rather than sitting there inert.
        if (!silenced) {
            builder.addAction(
                R.drawable.ic_notification,
                context.getString(R.string.action_silence),
                silenceIntent,
            )
        }
        return builder.build()
    }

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
            ?: context.getString(R.string.notif_result_nothing_said)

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
