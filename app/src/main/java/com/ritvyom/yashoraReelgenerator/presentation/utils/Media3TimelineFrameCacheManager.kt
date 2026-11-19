package com.ritvyom.yashoraReelgenerator.presentation.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.util.LruCache
import androidx.media3.common.MediaItem
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import com.ritvyom.yashoraReelgenerator.data.local.Mp4SegmentStorageManager
import com.ritvyom.yashoraReelgenerator.data.repository.ProjectRepository
import com.ritvyom.yashoraReelgenerator.domain.models.Scene
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Stable Timeline Frame-Caching and Media3 Transformer Pipeline Manager.
 *
 * Ensures all video segments and static images are fully verified, pre-cached,
 * and mapped to timeline buffers before final transcoding, completely preventing
 * 'black frame', empty surface underrun, or 'placeholder scene' issues during export.
 */
object Media3TimelineFrameCacheManager {

    private const val TAG = "Media3FrameCache"

    /**
     * In-memory buffer representing a verified timeline segment.
     */
    data class SceneBuffer(
        val sceneIndex: Int,
        val mediaFile: File,
        val isVideo: Boolean,
        val durationUs: Long,
        val anchorFrame: Bitmap,
        var lastValidFrame: Bitmap? = null,
        var sequentialDecoder: SequentialFrameDecoder? = null
    ) {
        fun release() {
            try {
                sequentialDecoder?.release()
                sequentialDecoder = null
            } catch (e: Exception) {
                Log.w(TAG, "Error releasing sequential decoder for scene $sceneIndex", e)
            }
            try {
                if (!anchorFrame.isRecycled) {
                    anchorFrame.recycle()
                }
            } catch (e: Exception) {}
            try {
                if (lastValidFrame != null && lastValidFrame != anchorFrame && !lastValidFrame!!.isRecycled) {
                    lastValidFrame!!.recycle()
                }
            } catch (e: Exception) {}
            lastValidFrame = null
        }
    }

    /**
     * Active caching session for an export execution.
     */
    class TimelineCacheSession(
        val width: Int,
        val height: Int,
        val fps: Int = 30
    ) {
        private val sceneBuffers = ConcurrentHashMap<Int, SceneBuffer>()
        private val frameRingBuffer = object : LruCache<String, Bitmap>(32) {
            override fun sizeOf(key: String, value: Bitmap): Int = 1
        }

        fun putBuffer(index: Int, buffer: SceneBuffer) {
            sceneBuffers[index] = buffer
        }

        fun getBuffer(index: Int): SceneBuffer? = sceneBuffers[index]

        fun getFrameForTimeline(
            sceneIndex: Int,
            frameIndex: Int,
            totalFrames: Int
        ): Bitmap {
            val buffer = sceneBuffers[sceneIndex] ?: return createFallbackAnchorBitmap(width, height, sceneIndex)

            if (!buffer.isVideo) {
                // Static image timeline segment: anchorFrame is 100% pre-buffered and stable
                return buffer.anchorFrame
            }

            // Video segment: attempt progressive frame decode with guaranteed anchor fallback
            var decoded: Bitmap? = null
            val decoder = buffer.sequentialDecoder
            if (decoder != null) {
                try {
                    decoded = decoder.getNextFrame()
                } catch (e: Exception) {
                    Log.w(TAG, "Decoder exception on scene $sceneIndex frame $frameIndex", e)
                }
            }

            if (decoded != null && !decoded.isRecycled) {
                buffer.lastValidFrame = decoded
                return decoded
            }

            // If decoder returned null (e.g. frame delay, EOF seek or transient underrun),
            // seamlessly reuse last valid frame or initial anchor frame.
            val fallback = buffer.lastValidFrame
            if (fallback != null && !fallback.isRecycled) {
                return fallback
            }

            return buffer.anchorFrame
        }

        fun release() {
            sceneBuffers.values.forEach { it.release() }
            sceneBuffers.clear()
            frameRingBuffer.evictAll()
        }
    }

    /**
     * Pre-buffers and maps all scenes into verified local files and anchor frames
     * before transcoding begins.
     */
    fun prepareTimelineBuffers(
        context: Context,
        scenes: List<Scene>,
        perSceneDurations: DoubleArray,
        width: Int,
        height: Int,
        isEnhanceVideo: Boolean = false
    ): TimelineCacheSession {
        val session = TimelineCacheSession(width, height)
        val permMediaDir = context.getExternalFilesDir("YashoraLocalMedia") ?: File(context.filesDir, "YashoraLocalMedia")
        if (!permMediaDir.exists()) permMediaDir.mkdirs()

        for (i in scenes.indices) {
            val scene = scenes[i]
            val durationSec = perSceneDurations.getOrNull(i)?.takeIf { it > 0.05 } ?: scene.durationSeconds.toDouble().coerceAtLeast(1.0)
            val durationUs = (durationSec * 1_000_000L).toLong()

            var rawPath = scene.mediaPath ?: ""
            var verifiedFile: File? = null

            // 1. Check local file existence directly
            if (rawPath.startsWith("/") && File(rawPath).exists() && File(rawPath).length() > 0) {
                verifiedFile = File(rawPath)
            } else {
                // 2. Check repository local media candidates
                val localExisting = ProjectRepository.findExistingLocalMediaFile(context, rawPath)
                if (localExisting != null && localExisting.exists() && localExisting.length() > 0) {
                    verifiedFile = localExisting
                } else {
                    // 3. Check MP4 segment storage manager
                    val cachedSegment = Mp4SegmentStorageManager.getInstance(context).getCachedSegment(rawPath)
                    if (cachedSegment != null && cachedSegment.exists() && cachedSegment.length() > 0) {
                        verifiedFile = cachedSegment
                    }
                }
            }

            // 4. If remote URL, pre-download into permanent local storage
            if (verifiedFile == null && (rawPath.startsWith("http://") || rawPath.startsWith("https://"))) {
                try {
                    val ext = if (rawPath.contains(".mp4", ignoreCase = true) || rawPath.contains("video", ignoreCase = true)) ".mp4" else ".jpg"
                    val hex = Math.abs(rawPath.hashCode()).toString()
                    val targetLocalFile = File(permMediaDir, "prebuf_${hex}$ext")
                    if (targetLocalFile.exists() && targetLocalFile.length() > 0) {
                        verifiedFile = targetLocalFile
                    } else {
                        val downloadedOk = downloadMediaFileDirect(context, rawPath, targetLocalFile)
                        if (downloadedOk && targetLocalFile.exists() && targetLocalFile.length() > 0) {
                            verifiedFile = targetLocalFile
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Pre-download failed for scene ${i + 1}: $rawPath", e)
                }
            }

            // 5. If still missing, resolve curated local asset so we never produce empty frames
            if (verifiedFile == null || !verifiedFile.exists() || verifiedFile.length() == 0L) {
                val targetAspectRatio = if (width > height) "16:9" else if (width == height) "1:1" else "9:16"
                val fallbackAssetPath = LocalAssetFallbackManager.getCuratedFallbackAsset(
                    context = context,
                    sceneIndex = i,
                    style = scene.visualPrompt,
                    aspectRatio = targetAspectRatio
                )
                if (fallbackAssetPath.isNotEmpty() && File(fallbackAssetPath).exists()) {
                    verifiedFile = File(fallbackAssetPath)
                }
            }

            val finalFile = verifiedFile ?: File(permMediaDir, "fallback_scene_$i.png").also {
                if (!it.exists()) {
                    val bmp = createFallbackAnchorBitmap(width, height, i)
                    try {
                        java.io.FileOutputStream(it).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
                    } catch (_: Exception) {}
                }
            }

            val isVideo = isVideoFile(context, finalFile.absolutePath)
            val anchorFrame: Bitmap
            var decoder: SequentialFrameDecoder? = null

            if (isVideo) {
                // Pre-extract anchor frame at t=0
                var extractedBmp: Bitmap? = null
                try {
                    val retriever = MediaMetadataRetriever()
                    retriever.setDataSource(finalFile.absolutePath)
                    extractedBmp = retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST, width, height)
                        ?: retriever.getFrameAtTime(0)
                    retriever.release()
                } catch (e: Exception) {
                    Log.w(TAG, "Anchor frame extraction failed for scene ${i + 1}", e)
                }

                anchorFrame = if (extractedBmp != null) {
                    scaleIfNeeded(extractedBmp, width, height)
                } else {
                    createFallbackAnchorBitmap(width, height, i)
                }

                // Initialize progressive sequential decoder
                try {
                    decoder = SequentialFrameDecoder(finalFile, width, height, isEnhanceVideo = isEnhanceVideo)
                } catch (e: Exception) {
                    Log.e(TAG, "SequentialFrameDecoder init failed for scene ${i + 1}", e)
                    decoder = null
                }
            } else {
                // Image segment: decode and pre-scale to target width & height
                val decodedImage = BitmapFactory.decodeFile(finalFile.absolutePath)
                anchorFrame = if (decodedImage != null) {
                    scaleIfNeeded(decodedImage, width, height)
                } else {
                    createFallbackAnchorBitmap(width, height, i)
                }
            }

            val sceneBuf = SceneBuffer(
                sceneIndex = i,
                mediaFile = finalFile,
                isVideo = isVideo,
                durationUs = durationUs,
                anchorFrame = anchorFrame,
                lastValidFrame = anchorFrame,
                sequentialDecoder = decoder
            )
            session.putBuffer(i, sceneBuf)
            Log.d(TAG, "Mapped scene ${i + 1} to timeline buffer (isVideo=$isVideo, durationUs=$durationUs, file=${finalFile.name})")
        }

        return session
    }

    /**
     * Builds a hardware-accelerated Media3 Transformer Composition from mapped timeline scenes.
     * Accurately assigns durationUs and frameRate to images to avoid Media3 export failures.
     */
    fun buildMedia3Composition(
        context: Context,
        scenes: List<Scene>,
        aspectRatio: String = "9:16",
        session: TimelineCacheSession? = null
    ): Composition {
        val editedMediaItems = mutableListOf<EditedMediaItem>()

        scenes.forEachIndexed { idx, scene ->
            val buf = session?.getBuffer(idx)
            val mediaFile = buf?.mediaFile ?: run {
                val path = scene.mediaPath ?: ""
                if (path.startsWith("/") && File(path).exists()) File(path)
                else {
                    val fallback = LocalAssetFallbackManager.getCuratedFallbackAsset(context, idx, scene.visualPrompt, aspectRatio)
                    File(fallback)
                }
            }

            val fileUri = Uri.fromFile(mediaFile)
            val isVideo = buf?.isVideo ?: isVideoFile(context, mediaFile.absolutePath)
            val durationUs = buf?.durationUs ?: (scene.durationSeconds.toLong() * 1_000_000L).coerceAtLeast(1_000_000L)

            val mediaItemBuilder = MediaItem.Builder().setUri(fileUri)

            if (isVideo) {
                // Video clip: apply clipping configuration to match the exact scene duration
                val clipping = MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionUs(0L)
                    .setEndPositionUs(durationUs)
                    .build()
                mediaItemBuilder.setClippingConfiguration(clipping)
            }

            val mediaItem = mediaItemBuilder.build()

            // Combine Media3 Filter Effects and Transitions
            val effectsList = mutableListOf<androidx.media3.common.Effect>()
            effectsList.addAll(
                Media3FilterEngine.createMedia3Effects(
                    filterName = scene.selectedFilterName,
                    intensityPercent = scene.filterIntensity
                )
            )
            effectsList.addAll(
                Media3TransitionEngine.createMedia3TransitionEffects(
                    transitionType = scene.transitionType,
                    durationMs = (durationUs / 1000L)
                )
            )

            val effects = Effects(emptyList(), effectsList)

            val editedItemBuilder = EditedMediaItem.Builder(mediaItem)
                .setEffects(effects)

            if (!isVideo) {
                // Static image: Media3 Transformer requires durationUs and frameRate explicitly set!
                editedItemBuilder.setDurationUs(durationUs)
                editedItemBuilder.setFrameRate(30)
            }

            editedMediaItems.add(editedItemBuilder.build())
        }

        val sequence = EditedMediaItemSequence(editedMediaItems)
        return Composition.Builder(listOf(sequence))
            .setHdrMode(Composition.HDR_MODE_KEEP_HDR)
            .experimentalSetForceAudioTrack(true)
            .build()
    }

    private fun downloadMediaFileDirect(context: Context, urlStr: String, destFile: File): Boolean {
        return try {
            val url = URL(urlStr)
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 25000
            conn.readTimeout = 25000
            val ua = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36"
            conn.setRequestProperty("User-Agent", ua)
            conn.inputStream.use { input ->
                java.io.FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
            destFile.exists() && destFile.length() > 0
        } catch (e: Exception) {
            Log.e(TAG, "downloadMediaFileDirect failed for $urlStr", e)
            false
        }
    }

    private fun isVideoFile(context: Context, path: String): Boolean {
        val lower = path.lowercase()
        if (lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm") || lower.endsWith(".mov") || lower.endsWith(".3gp")) {
            return true
        }
        return ReelVideoCompiler.isVideoPath(context, path)
    }

    private fun scaleIfNeeded(bmp: Bitmap, targetW: Int, targetH: Int): Bitmap {
        if (bmp.width == targetW && bmp.height == targetH) return bmp
        val scaled = Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
        if (scaled != bmp && !bmp.isRecycled) {
            bmp.recycle()
        }
        return scaled
    }

    private fun createFallbackAnchorBitmap(width: Int, height: Int, sceneIndex: Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        val colors = intArrayOf(
            android.graphics.Color.parseColor("#1C093A"),
            android.graphics.Color.parseColor("#05010E"),
            android.graphics.Color.parseColor("#0D1B2A"),
            android.graphics.Color.parseColor("#1B263B")
        )
        val c1 = colors[(sceneIndex * 2) % colors.size]
        val c2 = colors[(sceneIndex * 2 + 1) % colors.size]
        val shader = android.graphics.LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            c1, c2,
            android.graphics.Shader.TileMode.CLAMP
        )
        val paint = android.graphics.Paint().apply { this.shader = shader }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        return bmp
    }
}
