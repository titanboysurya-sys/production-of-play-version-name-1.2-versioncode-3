package com.ritvyom.yashoraReelgenerator.presentation.utils

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Self-managing Foreground Service for background video export.
 * Elevates app process priority while exporting, observes BackgroundExportCoordinator flows
 * to keep the ongoing progress notification up to date, handles notification Cancel actions,
 * and stops itself cleanly once export completes or is cancelled.
 */
class ExportForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var observerJob: Job? = null
    private var serviceWakeLock: android.os.PowerManager.WakeLock? = null
    private var serviceWifiLock: android.net.wifi.WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            releaseLocks()
            stopForegroundCompat()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (action == ACTION_CANCEL) {
            BackgroundExportCoordinator.cancelExport(applicationContext)
            releaseLocks()
            stopForegroundCompat()
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val appLang = intent?.getStringExtra(EXTRA_LANGUAGE) ?: "English"

        try {
            val initialProgress = intent?.getIntExtra(EXTRA_PROGRESS, 1) ?: 1
            val initialStatus = intent?.getStringExtra(EXTRA_STATUS)
                ?: "Processing video...".localize(appLang)
            val initialEta = intent?.getStringExtra(EXTRA_ETA)

            val notification = NotificationHelper.buildExportProgressNotification(
                context = this,
                title = "Exporting Video...".localize(appLang),
                progressPercent = initialProgress,
                statusText = initialStatus,
                etaText = initialEta
            )

            promoteToForeground(notification)

            if (!BackgroundExportCoordinator.isExporting.value && action != ACTION_START) {
                releaseLocks()
                stopForegroundCompat()
                stopSelf(startId)
                return START_NOT_STICKY
            }

            acquireLocks()
            startProgressObserver(appLang)
        } catch (e: Throwable) {
            Log.e(TAG, "Error in onStartCommand of ExportForegroundService", e)
            releaseLocks()
            stopSelf(startId)
            return START_NOT_STICKY
        }

        return START_REDELIVER_INTENT
    }

    private fun promoteToForeground(notification: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= 35) {
            try {
                startForeground(
                    NotificationHelper.NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                )
                return
            } catch (e: Throwable) {
                Log.w(TAG, "MEDIA_PROCESSING FGS start failed (${e.message}), falling back to DATA_SYNC")
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                startForeground(
                    NotificationHelper.NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
                return
            } catch (e: Throwable) {
                Log.w(TAG, "DATA_SYNC FGS start failed (${e.message}), falling back to standard startForeground")
            }
        }
        startForeground(NotificationHelper.NOTIFICATION_ID, notification)
    }

    private fun acquireLocks() {
        try {
            if (serviceWakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                serviceWakeLock = pm?.newWakeLock(
                    android.os.PowerManager.PARTIAL_WAKE_LOCK,
                    "YashoraReelgenerator:ExportServiceWakeLock"
                )?.apply {
                    setReferenceCounted(false)
                }
            }
            if (serviceWakeLock?.isHeld == false) {
                serviceWakeLock?.acquire(20 * 60 * 1000L)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "WakeLock acquire skipped: ${e.message}")
        }
        try {
            if (serviceWifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                serviceWifiLock = wm?.createWifiLock(mode, "YashoraReelgenerator:ExportWifiLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (serviceWifiLock?.isHeld == false) {
                serviceWifiLock?.acquire()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "WifiLock acquire skipped: ${e.message}")
        }
    }

    private fun releaseLocks() {
        try {
            if (serviceWakeLock?.isHeld == true) {
                serviceWakeLock?.release()
            }
        } catch (_: Throwable) {}
        try {
            if (serviceWifiLock?.isHeld == true) {
                serviceWifiLock?.release()
            }
        } catch (_: Throwable) {}
    }

    private fun startProgressObserver(appLang: String) {
        observerJob?.cancel()
        observerJob = serviceScope.launch {
            var lastNotifiedPercent = -1
            var lastNotifiedTimeMs = 0L

            data class ProgressSnapshot(
                val active: Boolean,
                val progress: Float,
                val status: String,
                val eta: String?
            )

            combine(
                BackgroundExportCoordinator.isExporting,
                BackgroundExportCoordinator.exportProgress,
                BackgroundExportCoordinator.exportStatus,
                BackgroundExportCoordinator.exportEtaFormatted
            ) { active, progress, status, eta ->
                ProgressSnapshot(active, progress, status, eta)
            }.collect { snap ->
                if (!snap.active) {
                    releaseLocks()
                    stopForegroundCompat()
                    stopSelf()
                    return@collect
                }
                if (snap.progress < 1.0f) {
                    val progressPercent = (snap.progress * 100).toInt().coerceIn(0, 99)
                    val now = System.currentTimeMillis()
                    if (progressPercent != lastNotifiedPercent &&
                        (now - lastNotifiedTimeMs >= 750L || progressPercent == 1 || progressPercent == 99)
                    ) {
                        lastNotifiedPercent = progressPercent
                        lastNotifiedTimeMs = now
                        NotificationHelper.showExportProgressNotification(
                            context = applicationContext,
                            title = "Exporting Video...".localize(appLang),
                            progressPercent = progressPercent,
                            statusText = snap.status.localize(appLang),
                            etaText = snap.eta
                        )
                    }
                }
            }
        }
    }

    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to stop foreground", e)
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "ExportForegroundService onTimeout invoked (startId=$startId, fgsType=$fgsType).")
        if (BackgroundExportCoordinator.isExporting.value && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val notification = NotificationHelper.buildExportProgressNotification(
                    context = this,
                    title = "Exporting Video...",
                    progressPercent = (BackgroundExportCoordinator.exportProgress.value * 100).toInt().coerceIn(1, 99),
                    statusText = BackgroundExportCoordinator.exportStatus.value,
                    etaText = BackgroundExportCoordinator.exportEtaFormatted.value
                )
                startForeground(
                    NotificationHelper.NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
                return
            } catch (e: Throwable) {
                Log.w(TAG, "Fallback re-promotion on timeout failed: ${e.message}")
            }
        }
        releaseLocks()
        stopForegroundCompat()
        stopSelf(startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // Do NOT stop export when user swipes recents or switches apps; keep foreground service alive
        Log.d(TAG, "onTaskRemoved invoked; exportActive=${BackgroundExportCoordinator.isExporting.value}")
    }

    override fun onDestroy() {
        observerJob?.cancel()
        serviceScope.cancel()
        releaseLocks()
        stopForegroundCompat()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ExportForegroundService"
        const val ACTION_START = "com.ritvyom.yashoraReelgenerator.action.START_EXPORT_SERVICE"
        const val ACTION_STOP = "com.ritvyom.yashoraReelgenerator.action.STOP_EXPORT_SERVICE"
        const val ACTION_CANCEL = "com.ritvyom.yashoraReelgenerator.action.CANCEL_EXPORT_SERVICE"
        const val EXTRA_PROGRESS = "extra_progress"
        const val EXTRA_STATUS = "extra_status"
        const val EXTRA_ETA = "extra_eta"
        const val EXTRA_LANGUAGE = "extra_language"

        fun start(
            context: Context,
            progress: Int = 1,
            status: String = "Exporting video...",
            eta: String? = null,
            language: String = "English"
        ) {
            try {
                val intent = Intent(context, ExportForegroundService::class.java).apply {
                    action = ACTION_START
                    putExtra(EXTRA_PROGRESS, progress)
                    putExtra(EXTRA_STATUS, status)
                    putExtra(EXTRA_ETA, eta)
                    putExtra(EXTRA_LANGUAGE, language)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to start ExportForegroundService: ${e.message}")
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, ExportForegroundService::class.java))
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to stop ExportForegroundService: ${e.message}")
            }
        }
    }
}
