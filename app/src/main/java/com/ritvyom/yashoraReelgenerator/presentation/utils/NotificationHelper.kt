package com.ritvyom.yashoraReelgenerator.presentation.utils

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ritvyom.yashoraReelgenerator.MainActivity

object NotificationHelper {
    private const val TAG = "NotificationHelper"
    private const val CHANNEL_ID = "video_export_channel"
    private const val PROGRESS_CHANNEL_ID = "video_export_progress_channel"
    private const val CHANNEL_NAME = "Video Export Alerts"
    private const val PROGRESS_CHANNEL_NAME = "Video Export Progress"
    private const val CHANNEL_DESC = "Notifications for background video export status"
    const val NOTIFICATION_ID = 1001
    const val COMPLETE_NOTIFICATION_ID = 1002
    const val EXTRA_RESUME_EXPORT = "extra_resume_export"

    fun createNotificationChannel(context: Context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val alertChannel = NotificationChannel(
                    CHANNEL_ID,
                    CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = CHANNEL_DESC
                }
                val progressChannel = NotificationChannel(
                    PROGRESS_CHANNEL_ID,
                    PROGRESS_CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Ongoing background video rendering progress"
                    setShowBadge(false)
                }
                notificationManager?.createNotificationChannel(alertChannel)
                notificationManager?.createNotificationChannel(progressChannel)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to create notification channel", e)
        }
    }

    private fun createResumeAppPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            putExtra(EXTRA_RESUME_EXPORT, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntentFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getActivity(context, 0, intent, pendingIntentFlags)
    }

    fun showExportCompleteNotification(context: Context, title: String, message: String) {
        try {
            createNotificationChannel(context)
            val pendingIntent = createResumeAppPendingIntent(context)

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle(title)
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)

            val notificationManager = NotificationManagerCompat.from(context)
            if (Build.VERSION.SDK_INT < 33 ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                notificationManager.notify(COMPLETE_NOTIFICATION_ID, builder.build())
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to show export complete notification", e)
        }
    }

    fun buildExportProgressNotification(
        context: Context,
        title: String,
        progressPercent: Int,
        statusText: String,
        etaText: String? = null
    ): android.app.Notification {
        createNotificationChannel(context)
        val pendingIntent = createResumeAppPendingIntent(context)

        val displayContent = if (!etaText.isNullOrEmpty()) {
            "$statusText • $etaText"
        } else {
            statusText
        }

        val cancelIntent = Intent(context, ExportForegroundService::class.java).apply {
            action = ExportForegroundService.ACTION_CANCEL
        }
        val cancelFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val cancelPendingIntent = PendingIntent.getService(context, 1, cancelIntent, cancelFlags)

        return NotificationCompat.Builder(context, PROGRESS_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("$title ($progressPercent%)")
            .setContentText(displayContent)
            .setProgress(100, progressPercent, false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPendingIntent)
            .build()
    }

    fun showExportProgressNotification(
        context: Context,
        title: String,
        progressPercent: Int,
        statusText: String,
        etaText: String? = null
    ) {
        try {
            val notification = buildExportProgressNotification(context, title, progressPercent, statusText, etaText)
            val notificationManager = NotificationManagerCompat.from(context)
            if (Build.VERSION.SDK_INT < 33 ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                notificationManager.notify(NOTIFICATION_ID, notification)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to show export progress notification", e)
        }
    }

    fun showExportFailedNotification(context: Context, title: String, message: String) {
        try {
            createNotificationChannel(context)
            val pendingIntent = createResumeAppPendingIntent(context)

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(title)
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)

            val notificationManager = NotificationManagerCompat.from(context)
            if (Build.VERSION.SDK_INT < 33 ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                notificationManager.notify(COMPLETE_NOTIFICATION_ID, builder.build())
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to show export failed notification", e)
        }
    }

    fun dismissProgressNotification(context: Context) {
        try {
            val notificationManager = NotificationManagerCompat.from(context)
            notificationManager.cancel(NOTIFICATION_ID)
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to dismiss notification", e)
        }
    }
}
