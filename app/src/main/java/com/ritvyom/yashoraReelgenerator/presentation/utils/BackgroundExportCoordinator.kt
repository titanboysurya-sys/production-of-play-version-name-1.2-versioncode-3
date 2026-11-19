package com.ritvyom.yashoraReelgenerator.presentation.utils

import android.content.Context
import com.ritvyom.yashoraReelgenerator.data.local.entities.ProjectEntity
import com.ritvyom.yashoraReelgenerator.domain.models.Scene
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class CompletedExportResult(
    val project: ProjectEntity?,
    val scenes: List<Scene>,
    val savedPath: String,
    val previewPath: String,
    val completedAtMs: Long = System.currentTimeMillis()
)

/**
 * Application-scoped singleton that owns background video export execution and state.
 * Keeping the export Job and StateFlows here ensures switching to other apps or Activity
 * destruction/recreation never cancels an ongoing export or drops completion results.
 */
object BackgroundExportCoordinator {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    var exportJob: Job? = null

    private val currentExportId = AtomicLong(0L)

    @Volatile
    private var activeCancelToken: AtomicBoolean? = null

    val exportProgress = MutableStateFlow(0f)
    val isExporting = MutableStateFlow(false)
    val isExportingMinimized = MutableStateFlow(false)
    val exportedFilePath = MutableStateFlow<String?>(null)
    val compiledPreviewPath = MutableStateFlow<String?>(null)
    val isExportPendingConfirmation = MutableStateFlow(false)
    val exportStatus = MutableStateFlow("Rendering Final Output File")
    val exportEtaFormatted = MutableStateFlow<String?>(null)
    val exportFps = MutableStateFlow<Float?>(null)
    val exportEtaSeconds = MutableStateFlow<Int?>(null)

    val activeExportProject = MutableStateFlow<ProjectEntity?>(null)
    val activeExportScenes = MutableStateFlow<List<Scene>>(emptyList())
    val completedExportResult = MutableStateFlow<CompletedExportResult?>(null)

    private var exportStartTimeMs = 0L
    private var renderStartTimeMs = 0L
    private val exportProgressHistory = ArrayDeque<Pair<Long, Float>>()
    private var smoothedEtaSeconds: Float? = null
    private var lastUiProgressEmitMs = 0L
    private var lastUiEtaEmitMs = 0L
    private var lastEmittedProgress = -1f

    private const val PREFS_NAME = "yashora_export_checkpoint"
    private const val KEY_ACTIVE = "export_active"
    private const val KEY_PROJECT_ID = "export_project_id"
    private const val KEY_RESOLUTION = "export_resolution"
    private const val KEY_ASPECT_RATIO = "export_aspect_ratio"
    private const val KEY_ENHANCE = "export_enhance"
    private const val KEY_STARTED_AT = "export_started_at"

    data class InterruptedExportInfo(
        val projectId: Int,
        val resolution: String,
        val aspectRatio: String,
        val isEnhance: Boolean,
        val startedAtMs: Long
    )

    val interruptedExportInfo = MutableStateFlow<InterruptedExportInfo?>(null)

    fun markExportStarted(
        context: Context,
        projectId: Int,
        resolution: String,
        aspectRatio: String,
        isEnhance: Boolean
    ) {
        try {
            interruptedExportInfo.value = null
            com.ritvyom.yashoraReelgenerator.core.diagnostics.CrashDiagnostics.setCustomKey("export_resolution", resolution)
            com.ritvyom.yashoraReelgenerator.core.diagnostics.CrashDiagnostics.setCustomKey("export_aspect_ratio", aspectRatio)
            com.ritvyom.yashoraReelgenerator.core.diagnostics.CrashDiagnostics.setCustomKey("export_enhance", isEnhance)
            com.ritvyom.yashoraReelgenerator.core.diagnostics.CrashDiagnostics.logBreadcrumb(
                "Export",
                "Started resolution=$resolution ratio=$aspectRatio enhance=$isEnhance"
            )
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ACTIVE, true)
                .putInt(KEY_PROJECT_ID, projectId)
                .putString(KEY_RESOLUTION, resolution)
                .putString(KEY_ASPECT_RATIO, aspectRatio)
                .putBoolean(KEY_ENHANCE, isEnhance)
                .putLong(KEY_STARTED_AT, System.currentTimeMillis())
                .apply()
        } catch (_: Throwable) {}
    }

    fun markExportFinished(context: Context) {
        try {
            interruptedExportInfo.value = null
            com.ritvyom.yashoraReelgenerator.core.diagnostics.CrashDiagnostics.logBreadcrumb("Export", "Finished")
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ACTIVE, false)
                .apply()
        } catch (_: Throwable) {}
    }

    fun checkAndConsumeInterruptedExport(context: Context): InterruptedExportInfo? {
        if (isExporting.value || exportJob?.isActive == true) return null
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val wasActive = prefs.getBoolean(KEY_ACTIVE, false)
            if (!wasActive) return null
            val startedAt = prefs.getLong(KEY_STARTED_AT, 0L)
            // Only treat as interrupted if within last 30 minutes
            if (System.currentTimeMillis() - startedAt > 30 * 60 * 1000L) {
                prefs.edit().putBoolean(KEY_ACTIVE, false).apply()
                return null
            }
            val info = InterruptedExportInfo(
                projectId = prefs.getInt(KEY_PROJECT_ID, 0),
                resolution = prefs.getString(KEY_RESOLUTION, "1080p") ?: "1080p",
                aspectRatio = prefs.getString(KEY_ASPECT_RATIO, "9:16") ?: "9:16",
                isEnhance = prefs.getBoolean(KEY_ENHANCE, false),
                startedAtMs = startedAt
            )
            interruptedExportInfo.value = info
            info
        } catch (_: Throwable) {
            null
        }
    }

    fun dismissInterruptedExportNotice(context: Context) {
        markExportFinished(context)
    }

    @Synchronized
    fun resetExportSpeedTracker() {
        exportStartTimeMs = 0L
        renderStartTimeMs = 0L
        exportProgressHistory.clear()
        smoothedEtaSeconds = null
        lastUiProgressEmitMs = 0L
        lastUiEtaEmitMs = 0L
        lastEmittedProgress = -1f
        exportEtaFormatted.value = null
        exportFps.value = null
        exportEtaSeconds.value = null
    }

    @Synchronized
    fun publishThrottledProgress(
        overallProgress: Float,
        statusMessage: String,
        isRenderingFrames: Boolean = false,
        frameProgress: Float = 0f,
        totalFrames: Int = 0,
        force: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        val clamped = overallProgress.coerceIn(0f, 1f)
        val progressDelta = kotlin.math.abs(clamped - lastEmittedProgress)
        val elapsedSinceLast = now - lastUiProgressEmitMs

        // Emit UI StateFlow updates at most ~5-6 times per second (every 180ms) unless forced or milestone change
        if (force || elapsedSinceLast >= 180L || progressDelta >= 0.02f || clamped >= 0.99f) {
            lastUiProgressEmitMs = now
            lastEmittedProgress = clamped
            exportProgress.value = clamped
            if (exportStatus.value != statusMessage) {
                exportStatus.value = statusMessage
            }
            updateExportSpeedAndEta(
                currentProgress = clamped,
                isRenderingFrames = isRenderingFrames,
                frameProgress = frameProgress,
                totalFrames = totalFrames
            )
        }
    }

    @Synchronized
    fun updateExportSpeedAndEta(
        currentProgress: Float,
        isRenderingFrames: Boolean = false,
        frameProgress: Float = 0f,
        totalFrames: Int = 0
    ) {
        val now = System.currentTimeMillis()
        if (exportStartTimeMs == 0L) exportStartTimeMs = now

        exportProgressHistory.addLast(now to currentProgress)
        while (exportProgressHistory.size > 2 && (now - exportProgressHistory.first().first) > 5000L) {
            exportProgressHistory.removeFirst()
        }

        val totalElapsedSec = (now - exportStartTimeMs) / 1000f

        if (isRenderingFrames) {
            if (renderStartTimeMs == 0L) {
                renderStartTimeMs = now
            }
            val renderElapsedSec = (now - renderStartTimeMs) / 1000f
            if (renderElapsedSec >= 0.4f && totalFrames > 0) {
                val currentRenderedFrames = (frameProgress * totalFrames).toInt()
                val currentFps = (currentRenderedFrames.toFloat() / renderElapsedSec).coerceIn(0.1f, 120f)
                exportFps.value = currentFps
            }
        }

        val progressRate: Float = if (exportProgressHistory.size >= 2) {
            val oldest = exportProgressHistory.first()
            val timeDeltaSec = (now - oldest.first) / 1000f
            val progressDelta = currentProgress - oldest.second
            if (timeDeltaSec >= 0.6f && progressDelta > 0.0005f) {
                progressDelta / timeDeltaSec
            } else if (totalElapsedSec >= 1.0f && currentProgress > 0.02f) {
                currentProgress / totalElapsedSec
            } else {
                0f
            }
        } else if (totalElapsedSec >= 1.0f && currentProgress > 0.02f) {
            currentProgress / totalElapsedSec
        } else {
            0f
        }

        val remainingProgress = (1.0f - currentProgress).coerceAtLeast(0f)
        if (currentProgress >= 0.98f) {
            exportEtaSeconds.value = 0
            exportEtaFormatted.value = "Almost done..."
            return
        }

        // Throttle ETA text string churn to every 750ms so Compose text layout doesn't churn continuously
        if (now - lastUiEtaEmitMs < 750L && exportEtaFormatted.value != null) {
            return
        }

        if (progressRate > 0.0005f && totalElapsedSec >= 1.2f) {
            val rawEtaSec = remainingProgress / progressRate
            val smoothed = if (smoothedEtaSeconds == null) {
                rawEtaSec
            } else {
                smoothedEtaSeconds!! * 0.72f + rawEtaSec * 0.28f
            }
            smoothedEtaSeconds = smoothed
            val finalSec = Math.round(smoothed).coerceAtLeast(1)
            exportEtaSeconds.value = finalSec
            lastUiEtaEmitMs = now

            val fpsStr = exportFps.value?.let { fps ->
                if (fps > 0f) " (%.1f fps)".format(Locale.US, fps) else ""
            } ?: ""

            val timeStr = if (finalSec < 60) {
                "~$finalSec" + "s remaining"
            } else {
                val mins = finalSec / 60
                val secs = finalSec % 60
                "${mins}m ${secs}s remaining"
            }

            exportEtaFormatted.value = "ETA: $timeStr$fpsStr"
        } else if (exportEtaFormatted.value == null) {
            exportEtaFormatted.value = "Calculating ETA..."
        }
    }

    fun consumeCompletedExportResult() {
        completedExportResult.value = null
    }

    fun isCurrentExport(exportId: Long): Boolean {
        return currentExportId.get() == exportId
    }

    fun isExportJobActive(): Boolean {
        val token = activeCancelToken
        return isExporting.value && (token == null || !token.get()) && exportJob?.isActive == true
    }

    @Synchronized
    fun beginNewExport(
        context: Context,
        projectId: Int,
        resolution: String,
        aspectRatio: String,
        isEnhance: Boolean
    ): Triple<Long, AtomicBoolean, Job?> {
        val previousJob = exportJob
        activeCancelToken?.set(true)
        previousJob?.cancel()

        val newId = currentExportId.incrementAndGet()
        val newToken = AtomicBoolean(false)
        activeCancelToken = newToken

        completedExportResult.value = null
        resetExportSpeedTracker()
        markExportStarted(
            context = context,
            projectId = projectId,
            resolution = resolution,
            aspectRatio = aspectRatio,
            isEnhance = isEnhance
        )
        isExporting.value = true
        isExportingMinimized.value = false

        return Triple(newId, newToken, previousJob)
    }

    @Synchronized
    fun cancelExport(context: Context) {
        activeCancelToken?.set(true)
        // Keep exportJob intact so a subsequent export awaits previousJob.cancelAndJoin()
        // before opening MediaCodec/EGL hardware resources.
        exportJob?.cancel()
        markExportFinished(context)
        resetExportSpeedTracker()
        isExporting.value = false
        isExportingMinimized.value = false
        completedExportResult.value = null
        ExportForegroundService.stop(context)
        NotificationHelper.dismissProgressNotification(context)
    }
}
