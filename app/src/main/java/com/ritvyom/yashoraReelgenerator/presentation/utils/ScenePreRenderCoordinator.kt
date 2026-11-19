package com.ritvyom.yashoraReelgenerator.presentation.utils

import android.content.Context
import android.os.Process
import android.util.Log
import com.ritvyom.yashoraReelgenerator.domain.models.Scene
import com.ritvyom.yashoraReelgenerator.domain.models.WatermarkConfig
import com.ritvyom.yashoraReelgenerator.engine.DeviceCapabilityDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class PreRenderStatus(
    val readyScenes: Int = 0,
    val totalScenes: Int = 0,
    val isPreRendering: Boolean = false
)

/**
 * Coordinates low-priority idle background pre-rendering of silent per-scene MP4 segments
 * while the user edits or reviews their project in VideoEditorScreen.
 *
 * - Immediately pauses & yields hardware codecs when preview playback (`isPlaying`) starts,
 *   active export starts (`BackgroundExportCoordinator.isExporting`), or app leaves foreground.
 * - Excludes audio toggles (voice mute/volume, BG music mute/volume/category, preserveOriginalAudio)
 *   from scene signatures so changing audio settings before Export never invalidates video cache.
 */
object ScenePreRenderCoordinator {
    private const val TAG = "ScenePreRender"
    private const val DEBOUNCE_MS = 1200L
    private const val MAX_CACHE_BYTES = 150L * 1024L * 1024L
    private const val MAX_CACHE_FILES = 30

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var preRenderJob: Job? = null

    private val isPaused = AtomicBoolean(false)

    private val _preRenderStatus = MutableStateFlow(PreRenderStatus())
    val preRenderStatus = _preRenderStatus.asStateFlow()

    fun pauseAndCancel() {
        isPaused.set(true)
        preRenderJob?.cancel()
        preRenderJob = null
        val cur = _preRenderStatus.value
        if (cur.isPreRendering) {
            _preRenderStatus.value = cur.copy(isPreRendering = false)
        }
    }

    fun resume() {
        isPaused.set(false)
    }

    fun schedulePreRender(
        context: Context,
        scenes: List<Scene>,
        aspectRatio: String,
        resolution: String,
        isEnhanceEnabled: Boolean,
        subtitlesEnabled: Boolean,
        watermarkConfig: WatermarkConfig?,
        masterVoicePath: String?,
        isPlayingNow: Boolean
    ) {
        if (scenes.isEmpty() || isPlayingNow || BackgroundExportCoordinator.isExporting.value || isPaused.get()) {
            pauseAndCancel()
            return
        }

        val appContext = context.applicationContext
        val caps = try {
            DeviceCapabilityDetector.getCapabilities(appContext)
        } catch (_: Throwable) {
            null
        }
        if (caps?.isLowRamDevice == true) {
            // Skip speculative background pre-rendering on Android Go / ultra-low-RAM devices
            _preRenderStatus.value = PreRenderStatus(readyScenes = 0, totalScenes = scenes.size, isPreRendering = false)
            return
        }

        preRenderJob?.cancel()
        preRenderJob = scope.launch {
            try {
                delay(DEBOUNCE_MS)
                if (!isActive || isPaused.get() || BackgroundExportCoordinator.isExporting.value) return@launch

                val clampedRes = try {
                    DeviceCapabilityDetector.clampToSupportedResolution(appContext, resolution, aspectRatio)
                } catch (_: Throwable) {
                    resolution
                }
                val (width, height) = ReelVideoCompiler.computeTargetDimensions(clampedRes, aspectRatio)
                val voiceFiles = scenes.map { sc ->
                    sc.customVoiceAudioPath?.let { p -> File(p).takeIf { f -> f.exists() && f.length() > 44 } }
                }
                val masterFile = masterVoicePath?.let { p -> File(p).takeIf { f -> f.exists() && f.length() > 44 } }
                val timings = ReelVideoCompiler.computeSceneTimings(appContext, scenes, voiceFiles, masterFile)

                val signatures = scenes.mapIndexed { idx, sc ->
                    val fc = timings.sceneFramesCounts.getOrElse(idx) { (sc.durationSeconds * 30).coerceAtLeast(1) }
                    ReelVideoCompiler.computeSceneVisualSignature(
                        scene = sc,
                        sceneIndex = idx,
                        width = width,
                        height = height,
                        sceneFramesCount = fc,
                        isEnhanceVideo = isEnhanceEnabled,
                        subtitlesEnabled = subtitlesEnabled,
                        watermarkConfig = watermarkConfig
                    )
                }

                var readyCount = signatures.count { ReelVideoCompiler.getPrecachedSceneFile(appContext, it) != null }
                _preRenderStatus.value = PreRenderStatus(
                    readyScenes = readyCount,
                    totalScenes = scenes.size,
                    isPreRendering = readyCount < scenes.size
                )

                if (readyCount >= scenes.size) {
                    return@launch
                }

                val previousPriority = try {
                    Process.getThreadPriority(Process.myTid())
                } catch (_: Throwable) {
                    Process.THREAD_PRIORITY_DEFAULT
                }
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                } catch (_: Throwable) {}

                try {
                    for (i in scenes.indices) {
                        if (!isActive || isPaused.get() || BackgroundExportCoordinator.isExporting.value) break
                        val sig = signatures[i]
                        if (ReelVideoCompiler.getPrecachedSceneFile(appContext, sig) != null) {
                            continue
                        }
                        val fc = timings.sceneFramesCounts.getOrElse(i) { (scenes[i].durationSeconds * 30).coerceAtLeast(1) }
                        val rendered = ReelVideoCompiler.preRenderSceneIfNeeded(
                            context = appContext,
                            scene = scenes[i],
                            sceneIndex = i,
                            width = width,
                            height = height,
                            sceneFramesCount = fc,
                            isEnhanceVideo = isEnhanceEnabled,
                            subtitlesEnabled = subtitlesEnabled,
                            watermarkConfig = watermarkConfig,
                            isCancelled = { !isActive || isPaused.get() || BackgroundExportCoordinator.isExporting.value }
                        )
                        if (rendered != null) {
                            readyCount = signatures.count { ReelVideoCompiler.getPrecachedSceneFile(appContext, it) != null }
                            _preRenderStatus.value = PreRenderStatus(
                                readyScenes = readyCount,
                                totalScenes = scenes.size,
                                isPreRendering = readyCount < scenes.size
                            )
                        }
                        delay(150L) // Brief cool-down between scenes to preserve UI smoothness & thermals
                    }
                    trimCacheIfNeeded(appContext)
                } finally {
                    try {
                        Process.setThreadPriority(previousPriority)
                    } catch (_: Throwable) {}
                    val finalReady = signatures.count { ReelVideoCompiler.getPrecachedSceneFile(appContext, it) != null }
                    _preRenderStatus.value = PreRenderStatus(
                        readyScenes = finalReady,
                        totalScenes = scenes.size,
                        isPreRendering = false
                    )
                }
            } catch (_: CancellationException) {
                val cur = _preRenderStatus.value
                _preRenderStatus.value = cur.copy(isPreRendering = false)
            } catch (t: Throwable) {
                Log.w(TAG, "Idle pre-render skipped: ${t.message}")
                val cur = _preRenderStatus.value
                _preRenderStatus.value = cur.copy(isPreRendering = false)
            }
        }
    }

    private fun trimCacheIfNeeded(context: Context) {
        try {
            val dir = ReelVideoCompiler.getPrecacheDir(context)
            val files = dir.listFiles()?.filter { it.isFile }?.toMutableList() ?: return
            // Clean up any stale .tmp files left behind from cancelled pre-renders
            files.filter { it.name.endsWith(".tmp") }.forEach {
                try { it.delete() } catch (_: Throwable) {}
            }
            val mp4Files = files.filter { it.name.endsWith(".mp4") }.sortedBy { it.lastModified() }.toMutableList()
            var totalBytes = mp4Files.sumOf { it.length() }
            while (mp4Files.size > MAX_CACHE_FILES || totalBytes > MAX_CACHE_BYTES) {
                val oldest = mp4Files.removeAt(0)
                val sz = oldest.length()
                if (oldest.delete()) {
                    totalBytes -= sz
                }
            }
        } catch (_: Throwable) {}
    }
}
