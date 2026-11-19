package com.ritvyom.yashoraReelgenerator.presentation.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.ritvyom.yashoraReelgenerator.domain.models.Scene
import com.ritvyom.yashoraReelgenerator.domain.models.getCanvasLayers
import com.ritvyom.yashoraReelgenerator.domain.models.WatermarkConfig
import com.ritvyom.yashoraReelgenerator.domain.models.WatermarkPosition
import com.ritvyom.yashoraReelgenerator.domain.models.WatermarkFontFamily
import com.ritvyom.yashoraReelgenerator.domain.models.WatermarkStyle
import android.graphics.Typeface
import android.opengl.GLES20
import android.opengl.GLUtils
import com.ritvyom.yashoraReelgenerator.engine.egl.EglCore
import com.ritvyom.yashoraReelgenerator.engine.egl.WindowSurface
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URL
import java.nio.ByteBuffer
import kotlin.math.sin

object ReelVideoCompiler {
    private const val TAG = "ReelVideoCompiler"
    private const val FRAME_RATE = 30 // Smooth 30fps video
    private const val BIT_RATE = 6000000 // High quality 6.0 Mbps for crisp 1080p

    // High-performance precomputed Lookup Tables (LUTs) for instantaneous RGB to YUV420 conversions
    private val TABLE_Y_R = IntArray(256) { r -> 66 * r }
    private val TABLE_Y_G = IntArray(256) { g -> 129 * g }
    private val TABLE_Y_B = IntArray(256) { b -> 25 * b + 128 + 4096 } // includes +16 after shr 8

    private val TABLE_U_R = IntArray(256) { r -> -38 * r }
    private val TABLE_U_G = IntArray(256) { g -> -74 * g }
    private val TABLE_U_B = IntArray(256) { b -> 112 * b + 128 + 32768 } // includes +128 after shr 8

    private val TABLE_V_R = IntArray(256) { r -> 112 * r }
    private val TABLE_V_G = IntArray(256) { g -> -94 * g }
    private val TABLE_V_B = IntArray(256) { b -> -18 * b + 128 + 32768 } // includes +128 after shr 8

    private const val CANVAS_BG_COLOR = 0xFF0C0914.toInt()
    internal val yuvThreadPool = java.util.concurrent.Executors.newFixedThreadPool(
        Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
        object : java.util.concurrent.ThreadFactory {
            private val counter = java.util.concurrent.atomic.AtomicInteger(1)
            override fun newThread(r: Runnable): Thread {
                return Thread({
                    try {
                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
                    } catch (_: Throwable) {}
                    r.run()
                }, "yuv-encode-${counter.getAndIncrement()}")
            }
        }
    )

    /**
     * Ultra-fast GPU Hardware Texture Blitter for direct MediaCodec InputSurface.
     * Uses OpenGL ES 2.0 to stream rendered video frames to hardware H.264/AVC encoder
     * with zero CPU YUV conversion and zero memory copying.
     */
    private class GlBitmapBlitter(val width: Int, val height: Int) {
        private var program: Int = 0
        private var textureId: Int = 0
        private var aPositionLoc: Int = 0
        private var aTextureCoordLoc: Int = 0
        private var uTextureLoc: Int = 0
        private val vertexBuffer: java.nio.FloatBuffer

        init {
            // Fullscreen quad with UV mapped to Android Bitmap top-left origin (V inverted)
            val quadCoords = floatArrayOf(
                -1.0f, -1.0f, 0.0f, 1.0f,
                 1.0f, -1.0f, 1.0f, 1.0f,
                -1.0f,  1.0f, 0.0f, 0.0f,
                 1.0f,  1.0f, 1.0f, 0.0f
            )
            vertexBuffer = java.nio.ByteBuffer.allocateDirect(quadCoords.size * 4)
                .order(java.nio.ByteOrder.nativeOrder())
                .asFloatBuffer().apply {
                    put(quadCoords)
                    position(0)
                }

            val vShaderCode = """
                attribute vec4 aPosition;
                attribute vec2 aTextureCoord;
                varying vec2 vTextureCoord;
                void main() {
                    gl_Position = aPosition;
                    vTextureCoord = aTextureCoord;
                }
            """.trimIndent()

            val fShaderCode = """
                precision mediump float;
                varying vec2 vTextureCoord;
                uniform sampler2D uTexture;
                void main() {
                    gl_FragColor = texture2D(uTexture, vTextureCoord);
                }
            """.trimIndent()

            val vShader = loadShader(GLES20.GL_VERTEX_SHADER, vShaderCode)
            val fShader = loadShader(GLES20.GL_FRAGMENT_SHADER, fShaderCode)
            program = GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, vShader)
                GLES20.glAttachShader(it, fShader)
                GLES20.glLinkProgram(it)
            }

            aPositionLoc = GLES20.glGetAttribLocation(program, "aPosition")
            aTextureCoordLoc = GLES20.glGetAttribLocation(program, "aTextureCoord")
            uTextureLoc = GLES20.glGetUniformLocation(program, "uTexture")

            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            textureId = textures[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        fun blit(bitmap: Bitmap, isFirstFrame: Boolean) {
            GLES20.glViewport(0, 0, width, height)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)

            if (isFirstFrame) {
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            } else {
                GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
            }

            vertexBuffer.position(0)
            GLES20.glEnableVertexAttribArray(aPositionLoc)
            GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 4 * 4, vertexBuffer)

            vertexBuffer.position(2)
            GLES20.glEnableVertexAttribArray(aTextureCoordLoc)
            GLES20.glVertexAttribPointer(aTextureCoordLoc, 2, GLES20.GL_FLOAT, false, 4 * 4, vertexBuffer)

            GLES20.glUniform1i(uTextureLoc, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(aPositionLoc)
            GLES20.glDisableVertexAttribArray(aTextureCoordLoc)
        }

        fun release() {
            if (textureId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
                textureId = 0
            }
            if (program != 0) {
                GLES20.glDeleteProgram(program)
                program = 0
            }
        }

        private fun loadShader(type: Int, shaderCode: String): Int {
            return GLES20.glCreateShader(type).also { shader ->
                GLES20.glShaderSource(shader, shaderCode)
                GLES20.glCompileShader(shader)
            }
        }
    }

    /**
     * High-Performance Image & Video Frame Clarity Enhancer
     * Applies adaptive unsharp mask sharpening (Laplacian edge convolution),
     * dynamic micro-contrast tone curves, and rich color vibrance.
     */
    fun enhanceBitmapHighClarity(src: Bitmap, sharpnessStrength: Float = 0.45f): Bitmap {
        val width = src.width
        val height = src.height
        if (width <= 2 || height <= 2) return src

        return try {
            val inPixels = IntArray(width * height)
            src.getPixels(inPixels, 0, width, 0, 0, width, height)
            val outPixels = IntArray(width * height)

            // Fast Micro-Contrast & Dynamic Range LUT
            val contrastLUT = IntArray(256) { i ->
                val normalized = i / 255.0f
                val enhanced = if (normalized < 0.5f) {
                    (2.0f * normalized * normalized * 0.94f) + (0.06f * normalized)
                } else {
                    (1.0f - 2.0f * (1.0f - normalized) * (1.0f - normalized) * 0.94f) + (0.06f * (normalized - 0.5f))
                }
                (enhanced * 255f).toInt().coerceIn(0, 255)
            }

            for (y in 0 until height) {
                val rowOffset = y * width
                val isEdgeY = (y == 0 || y == height - 1)
                val upOffset = if (y > 0) (y - 1) * width else rowOffset
                val downOffset = if (y < height - 1) (y + 1) * width else rowOffset

                for (x in 0 until width) {
                    val idx = rowOffset + x
                    if (isEdgeY || x == 0 || x == width - 1) {
                        outPixels[idx] = inPixels[idx]
                        continue
                    }

                    val c = inPixels[idx]
                    val l = inPixels[idx - 1]
                    val r = inPixels[idx + 1]
                    val u = inPixels[upOffset + x]
                    val d = inPixels[downOffset + x]

                    val a = (c ushr 24) and 0xFF
                    val cr = (c ushr 16) and 0xFF
                    val cg = (c ushr 8) and 0xFF
                    val cb = c and 0xFF

                    // 2D Laplacian High-Frequency Unsharp Delta
                    val deltaR = (4 * cr - ((l ushr 16) and 0xFF) - ((r ushr 16) and 0xFF) - ((u ushr 16) and 0xFF) - ((d ushr 16) and 0xFF)).coerceIn(-64, 64)
                    val deltaG = (4 * cg - ((l ushr 8) and 0xFF) - ((r ushr 8) and 0xFF) - ((u ushr 8) and 0xFF) - ((d ushr 8) and 0xFF)).coerceIn(-64, 64)
                    val deltaB = (4 * cb - (l and 0xFF) - (r and 0xFF) - (u and 0xFF) - (d and 0xFF)).coerceIn(-64, 64)

                    val sr = (cr + (deltaR * sharpnessStrength)).toInt().coerceIn(0, 255)
                    val sg = (cg + (deltaG * sharpnessStrength)).toInt().coerceIn(0, 255)
                    val sb = (cb + (deltaB * sharpnessStrength)).toInt().coerceIn(0, 255)

                    // Vibrancy enhancement (+12%) to remove haziness
                    val avg = (sr + sg + sb) / 3
                    val vr = (avg + (sr - avg) * 1.12f).toInt().coerceIn(0, 255)
                    val vg = (avg + (sg - avg) * 1.12f).toInt().coerceIn(0, 255)
                    val vb = (avg + (sb - avg) * 1.12f).toInt().coerceIn(0, 255)

                    val finalR = contrastLUT[vr]
                    val finalG = contrastLUT[vg]
                    val finalB = contrastLUT[vb]

                    outPixels[idx] = (a shl 24) or (finalR shl 16) or (finalG shl 8) or finalB
                }
            }

            Bitmap.createBitmap(outPixels, width, height, Bitmap.Config.ARGB_8888)
        } catch (t: Throwable) {
            Log.w(TAG, "enhanceBitmapHighClarity skipped due to memory constraint: ${t.message}")
            src
        }
    }

    /**
     * Universal duration detector for both WAV and compressed audio files (MP3, AAC, M4A).
     * Accurately extracts precise speech duration to eliminate trailing video freeze.
     */
    fun getAudioFileDurationSec(context: Context, file: File?): Double {
        if (file == null || !file.exists() || file.length() < 44) return 0.0
        try {
            val wavInfo = WavFileInfo.readWavFile(file)
            if (wavInfo != null && wavInfo.pcmData != null && wavInfo.pcmData.isNotEmpty() && wavInfo.sampleRate > 0) {
                val bytesPerSec = wavInfo.sampleRate * wavInfo.channels * (wavInfo.bitsPerSample / 8)
                if (bytesPerSec > 0) {
                    val sec = wavInfo.pcmData.size.toDouble() / bytesPerSec.toDouble()
                    if (sec > 0.05) return sec
                }
            }
        } catch (_: Exception) {}
        return try {
            val retriever = android.media.MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)
            val durStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
            retriever.release()
            val ms = durStr?.toLongOrNull() ?: 0L
            if (ms > 0) ms.toDouble() / 1000.0 else 0.0
        } catch (_: Exception) {
            0.0
        }
    }

    // Backward-compatible wrapper
    fun compileVideo(
        context: Context,
        scenes: List<Scene>,
        outputFile: File,
        onProgress: (Float) -> Unit
    ): Boolean {
        return compileVideoWithAudio(
            context = context,
            scenes = scenes,
            voiceFiles = emptyList(),
            aspectRatio = "9:16",
            outputFile = outputFile,
            onProgress = onProgress
        )
    }

    // Backward-compatible overload
    fun compileVideoWithAudio(
        context: Context,
        scenes: List<Scene>,
        voiceFiles: List<File?>,
        aspectRatio: String,
        outputFile: File,
        onProgress: (Float) -> Unit
    ): Boolean {
        return compileVideoWithAudio(
            context = context,
            scenes = scenes,
            voiceFiles = voiceFiles,
            aspectRatio = aspectRatio,
            resolution = "1080p",
            outputFile = outputFile,
            bgMusicCategory = "Cinematic",
            bgMusicVolume = 0.3f,
            bgMusicEnabled = true,
            onProgress = onProgress
        )
    }

    private fun renderWatermarkOnCanvas(
        canvas: Canvas,
        width: Int,
        height: Int,
        scaleFactor: Float,
        watermarkConfig: WatermarkConfig?
    ) {
        if (watermarkConfig == null || !watermarkConfig.isEnabled) return
        val rawText = watermarkConfig.text.trim()
        val text = if (rawText.isNotEmpty()) rawText else "Yashora AI Reel Engine"

        val wmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            val baseColor = try {
                Color.parseColor(watermarkConfig.colorHex)
            } catch (e: Exception) {
                Color.WHITE
            }
            color = baseColor
            alpha = (watermarkConfig.opacity.coerceIn(0.1f, 1.0f) * 255).toInt()
            textSize = (watermarkConfig.fontSizeSp.coerceIn(8, 36) * scaleFactor)
            typeface = when (watermarkConfig.fontFamily) {
                WatermarkFontFamily.SANS_SERIF -> Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                WatermarkFontFamily.BOLD_MODERN -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                WatermarkFontFamily.SERIF -> Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                WatermarkFontFamily.MONOSPACE -> Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                WatermarkFontFamily.CURSIVE -> Typeface.create("casual", Typeface.ITALIC)
            }
        }

        val marginX = 28f * scaleFactor
        val marginY = 38f * scaleFactor
        val metrics = wmPaint.fontMetrics
        val textHeight = metrics.descent - metrics.ascent
        val textWidth = wmPaint.measureText(text)

        var x = marginX
        var y = height - marginY
        var align = Paint.Align.LEFT

        when (watermarkConfig.position) {
            WatermarkPosition.BOTTOM_LEFT -> {
                align = Paint.Align.LEFT
                x = marginX
                y = height - marginY
            }
            WatermarkPosition.BOTTOM_RIGHT -> {
                align = Paint.Align.RIGHT
                x = width - marginX
                y = height - marginY
            }
            WatermarkPosition.BOTTOM_CENTER -> {
                align = Paint.Align.CENTER
                x = width / 2f
                y = height - marginY
            }
            WatermarkPosition.TOP_LEFT -> {
                align = Paint.Align.LEFT
                x = marginX
                y = marginY + textHeight
            }
            WatermarkPosition.TOP_RIGHT -> {
                align = Paint.Align.RIGHT
                x = width - marginX
                y = marginY + textHeight
            }
            WatermarkPosition.TOP_CENTER -> {
                align = Paint.Align.CENTER
                x = width / 2f
                y = marginY + textHeight
            }
            WatermarkPosition.CENTER -> {
                align = Paint.Align.CENTER
                x = width / 2f
                y = (height / 2f) + (textHeight / 4f)
            }
        }
        wmPaint.textAlign = align

        when (watermarkConfig.style) {
            WatermarkStyle.PILL_BADGE -> {
                val boxPadX = 12f * scaleFactor
                val boxPadY = 6f * scaleFactor
                val left = when (align) {
                    Paint.Align.LEFT -> x - boxPadX
                    Paint.Align.RIGHT -> x - textWidth - boxPadX
                    Paint.Align.CENTER -> x - (textWidth / 2f) - boxPadX
                }
                val top = y + metrics.ascent - boxPadY
                val right = left + textWidth + (boxPadX * 2f)
                val bottom = y + metrics.descent + boxPadY

                val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    alpha = (watermarkConfig.opacity * 0.65f * 255).toInt().coerceIn(40, 220)
                    style = Paint.Style.FILL
                }
                val pillRect = RectF(left, top, right, bottom)
                canvas.drawRoundRect(pillRect, 8f * scaleFactor, 8f * scaleFactor, bgPaint)
                wmPaint.clearShadowLayer()
            }
            WatermarkStyle.GLOW -> {
                val glowColor = try { Color.parseColor(watermarkConfig.colorHex) } catch (e: Exception) { Color.WHITE }
                wmPaint.setShadowLayer(10f * scaleFactor, 0f, 0f, glowColor)
            }
            WatermarkStyle.SHADOW -> {
                wmPaint.setShadowLayer(4f * scaleFactor, 2f * scaleFactor, 2f * scaleFactor, Color.BLACK)
            }
            WatermarkStyle.NONE -> {
                wmPaint.clearShadowLayer()
            }
        }

        canvas.drawText(text, x, y, wmPaint)
        wmPaint.clearShadowLayer()
    }

    data class SceneTimings(
        val perSceneDurations: DoubleArray,
        val sceneFramesCounts: IntArray,
        val totalFrames: Int
    )

    fun computeTargetDimensions(resolution: String, aspectRatio: String): Pair<Int, Int> {
        val baseShortSide = when {
            resolution.contains("360") -> 360
            resolution.contains("480") -> 480
            resolution.contains("540") -> 540
            resolution.contains("720") -> 720
            resolution.contains("2K", ignoreCase = true) || resolution.contains("1440") -> 1440
            resolution.contains("4K", ignoreCase = true) || resolution.contains("2160") -> 2160
            else -> 1080
        }

        val (rawW, rawH) = when (aspectRatio) {
            "9:16" -> Pair(baseShortSide, (baseShortSide * 16.0 / 9.0).toInt())
            "16:9" -> Pair((baseShortSide * 16.0 / 9.0).toInt(), baseShortSide)
            "1:1" -> Pair(baseShortSide, baseShortSide)
            "4:5" -> Pair(baseShortSide, (baseShortSide * 5.0 / 4.0).toInt())
            "3:4" -> Pair(baseShortSide, (baseShortSide * 4.0 / 3.0).toInt())
            "21:9" -> Pair((baseShortSide * 21.0 / 9.0).toInt(), baseShortSide)
            else -> Pair(baseShortSide, (baseShortSide * 16.0 / 9.0).toInt())
        }

        val width = (Math.round(rawW.toDouble() / 16.0).toInt() * 16).coerceAtLeast(16)
        val height = (Math.round(rawH.toDouble() / 16.0).toInt() * 16).coerceAtLeast(16)
        return Pair(width, height)
    }

    fun computeSceneTimings(
        context: Context,
        scenes: List<Scene>,
        voiceFiles: List<File?>,
        masterVoiceFile: File?
    ): SceneTimings {
        if (scenes.isEmpty()) {
            return SceneTimings(DoubleArray(0), IntArray(0), 0)
        }
        val masterVoiceDuration = if (masterVoiceFile != null && masterVoiceFile.exists() && masterVoiceFile.length() > 44) {
            getAudioFileDurationSec(context, masterVoiceFile)
        } else 0.0

        val hasPerSceneVoices = voiceFiles.any { it != null && it.exists() && it.length() > 44 }
        val perSceneDurations = DoubleArray(scenes.size)
        if (hasPerSceneVoices) {
            for (idx in scenes.indices) {
                val f = voiceFiles.getOrNull(idx)
                val dur = getAudioFileDurationSec(context, f)
                perSceneDurations[idx] = if (dur > 0.05) dur else scenes[idx].durationSeconds.toDouble().coerceAtLeast(1.0)
            }
        } else if (masterVoiceDuration > 0.5) {
            val totalWords = scenes.sumOf { sc ->
                val text = if (sc.narrationText.isNotEmpty()) sc.narrationText else sc.subtitle
                text.split(Regex("\\s+")).count { it.isNotBlank() }.coerceAtLeast(1)
            }.coerceAtLeast(1)

            var allocated = 0.0
            for (idx in scenes.indices) {
                if (idx == scenes.size - 1) {
                    perSceneDurations[idx] = (masterVoiceDuration - allocated).coerceAtLeast(0.5)
                } else {
                    val text = if (scenes[idx].narrationText.isNotEmpty()) scenes[idx].narrationText else scenes[idx].subtitle
                    val count = text.split(Regex("\\s+")).count { it.isNotBlank() }.coerceAtLeast(1)
                    val frac = count.toDouble() / totalWords.toDouble()
                    val dur = (masterVoiceDuration * frac).coerceAtLeast(0.5)
                    perSceneDurations[idx] = dur
                    allocated += dur
                }
            }
        } else {
            for (idx in scenes.indices) {
                val f = voiceFiles.getOrNull(idx)
                val dur = getAudioFileDurationSec(context, f)
                perSceneDurations[idx] = if (dur > 0.05) dur else scenes[idx].durationSeconds.toDouble().coerceAtLeast(1.0)
            }
        }

        val sceneFramesCounts = IntArray(scenes.size)
        var cumulativeAudioTime = 0.0
        var cumulativeFramesTarget = 0
        for (i in scenes.indices) {
            cumulativeAudioTime += perSceneDurations[i]
            val nextCumulativeFramesTarget = Math.round(cumulativeAudioTime * FRAME_RATE).toInt()
            val framesCount = (nextCumulativeFramesTarget - cumulativeFramesTarget).coerceAtLeast(1)
            sceneFramesCounts[i] = framesCount
            cumulativeFramesTarget = nextCumulativeFramesTarget
        }
        return SceneTimings(
            perSceneDurations = perSceneDurations,
            sceneFramesCounts = sceneFramesCounts,
            totalFrames = cumulativeFramesTarget.coerceAtLeast(1)
        )
    }

    fun getPrecacheDir(context: Context): File {
        return File(context.cacheDir, "scene_precache").apply {
            if (!exists()) mkdirs()
        }
    }

    /**
     * Deterministic visual signature for a scene segment.
     * Deliberately EXCLUDES audio toggles (music mute/volume/category, voice mute/volume, preserveOriginalAudio)
     * so audio mix edits never invalidate cached silent visual MP4 segments.
     */
    fun computeSceneVisualSignature(
        scene: Scene,
        sceneIndex: Int,
        width: Int,
        height: Int,
        sceneFramesCount: Int,
        isEnhanceVideo: Boolean,
        subtitlesEnabled: Boolean,
        watermarkConfig: WatermarkConfig?
    ): String {
        val rawPath = scene.mediaPath ?: ""
        val fileFingerprint = if (rawPath.startsWith("/")) {
            val f = File(rawPath)
            if (f.exists()) "${f.length()}:${f.lastModified()}" else "missing"
        } else "remote"

        val wmKey = if (watermarkConfig != null && watermarkConfig.isEnabled) {
            "${watermarkConfig.text}|${watermarkConfig.position}|${watermarkConfig.fontFamily}|${watermarkConfig.style}|${watermarkConfig.colorHex}|${watermarkConfig.opacity}|${watermarkConfig.fontSizeSp}"
        } else "wm_off"

        val payload = buildString {
            append("v1|idx=").append(sceneIndex)
            append("|dim=").append(width).append('x').append(height)
            append("|frames=").append(sceneFramesCount)
            append("|enh=").append(isEnhanceVideo)
            append("|subOn=").append(subtitlesEnabled)
            append("|media=").append(rawPath).append(':').append(fileFingerprint).append(':').append(scene.mediaType).append(':').append(scene.remoteUrl ?: "")
            append("|sub=").append(scene.effectiveSubtitle).append('|').append(scene.captionFont).append('|').append(scene.subtitleColor).append('|').append(scene.subtitleBgColor).append('|').append(scene.subtitleDesign)
            append("|grade=").append(scene.selectedFilterIndex).append('|').append(scene.saturationValue).append('|').append(scene.brightnessValue).append('|').append(scene.warmthValue).append('|').append(scene.vignetteValue)
            append("|xform=").append(scene.maskShape).append('|').append(scene.rotationDegrees).append('|').append(scene.isFlippedHorizontal).append('|').append(scene.isFlippedVertical)
            append("|trans=").append(scene.transitionType).append('|').append(scene.transitionDurationMs)
            append("|txt=").append(scene.textOverlay ?: "").append('|').append(scene.overlayColor).append('|').append(scene.textOverlayFontSize).append('|').append(scene.textOverlayScale).append('|').append(scene.textOverlayX).append('|').append(scene.textOverlayY).append('|').append(scene.textOverlayRotation)
            append("|stk=").append(scene.stickerName).append('|').append(scene.stickerScale).append('|').append(scene.stickerX).append('|').append(scene.stickerY).append('|').append(scene.stickerRotation)
            append("|layers=").append(scene.layersJson)
            append("|wm=").append(wmKey)
        }

        return try {
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
            digest.joinToString("") { "%02x".format(it) }.take(32)
        } catch (_: Exception) {
            payload.hashCode().toString()
        }
    }

    fun getPrecachedSceneFile(context: Context, signature: String): File? {
        val file = File(getPrecacheDir(context), "scene_${signature}.mp4")
        return if (file.exists() && file.length() > 1024L) {
            try { file.setLastModified(System.currentTimeMillis()) } catch (_: Throwable) {}
            file
        } else null
    }

    fun preRenderSceneIfNeeded(
        context: Context,
        scene: Scene,
        sceneIndex: Int,
        width: Int,
        height: Int,
        sceneFramesCount: Int,
        isEnhanceVideo: Boolean,
        subtitlesEnabled: Boolean,
        watermarkConfig: WatermarkConfig?,
        isCancelled: () -> Boolean = { false }
    ): File? {
        if (isCancelled() || Thread.currentThread().isInterrupted) return null
        val signature = computeSceneVisualSignature(
            scene = scene,
            sceneIndex = sceneIndex,
            width = width,
            height = height,
            sceneFramesCount = sceneFramesCount,
            isEnhanceVideo = isEnhanceVideo,
            subtitlesEnabled = subtitlesEnabled,
            watermarkConfig = watermarkConfig
        )
        getPrecachedSceneFile(context, signature)?.let { return it }

        val dir = getPrecacheDir(context)
        val finalFile = File(dir, "scene_${signature}.mp4")
        val tmpFile = File(dir, "scene_${signature}.mp4.tmp")
        try {
            if (tmpFile.exists()) tmpFile.delete()
            val ok = compileSceneSegmentToMp4(
                context = context,
                scene = scene,
                sceneIndex = sceneIndex,
                width = width,
                height = height,
                sceneFramesCount = sceneFramesCount,
                outputFile = tmpFile,
                isEnhanceVideo = isEnhanceVideo,
                watermarkConfig = watermarkConfig,
                subtitlesEnabled = subtitlesEnabled,
                isCancelled = isCancelled
            )
            if (ok && !isCancelled() && !Thread.currentThread().isInterrupted && tmpFile.exists() && tmpFile.length() > 1024L) {
                if (finalFile.exists()) finalFile.delete()
                if (tmpFile.renameTo(finalFile) && finalFile.exists() && finalFile.length() > 1024L) {
                    return finalFile
                }
            }
            if (tmpFile.exists()) tmpFile.delete()
        } catch (t: Throwable) {
            Log.w(TAG, "Scene pre-render segment failed for scene ${sceneIndex + 1}: ${t.message}")
            try { if (tmpFile.exists()) tmpFile.delete() } catch (_: Throwable) {}
        }
        return null
    }

    // Major upgrade helper coordinating parallel visual assembly/precache + late audio muxing
    fun compileVideoWithAudio(
        context: Context,
        scenes: List<Scene>,
        voiceFiles: List<File?>,
        aspectRatio: String,
        resolution: String,
        outputFile: File,
        bgMusicCategory: String = "Cinematic",
        bgMusicVolume: Float = 0.3f,
        bgMusicEnabled: Boolean = true,
        preserveOriginalAudio: Boolean = true,
        isEnhanceVideo: Boolean = false,
        isEnhanceEnabled: Boolean = isEnhanceVideo,
        watermarkConfig: WatermarkConfig? = null,
        masterVoiceFile: File? = null,
        voiceVolume: Float = 1.0f,
        voiceEnabled: Boolean = true,
        customBgMusicPath: String? = null,
        subtitlesEnabled: Boolean = true,
        voiceTrimStartMs: Long = 0L,
        voiceTrimDurationMs: Long = 0L,
        bgMusicTrimStartMs: Long = 0L,
        isAudioCrossfadeEnabled: Boolean = true,
        audioCrossfadeDurationMs: Int = 200,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit
    ): Boolean {
        if (scenes.isEmpty() || isCancelled() || Thread.currentThread().isInterrupted) return false

        val previousTid = android.os.Process.myTid()
        val previousPriority = try {
            android.os.Process.getThreadPriority(previousTid)
        } catch (_: Throwable) {
            android.os.Process.THREAD_PRIORITY_DEFAULT
        }
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
        } catch (_: Throwable) {}

        val effectiveEnhance = isEnhanceEnabled || isEnhanceVideo
        val (width, height) = computeTargetDimensions(resolution, aspectRatio)
        Log.d(TAG, "Compiling video with dimensions: ${width}x${height} in resolution $resolution and aspect ratio: $aspectRatio (Enhance: $effectiveEnhance)")

        val tempSilentVideo = File(context.cacheDir, "temp_silent_${System.currentTimeMillis()}.mp4")
        val tempPcmAudio = File(context.cacheDir, "temp_audio_${System.currentTimeMillis()}.pcm")
        val tempAacAudio = File(context.cacheDir, "temp_audio_${System.currentTimeMillis()}.m4a")

        val parallelExecutor = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val timings = computeSceneTimings(context, scenes, voiceFiles, masterVoiceFile)

            // Run visual track build (reusing scene_precache segments) & audio track build (PCM -> AAC) concurrently
            val videoFuture = parallelExecutor.submit(java.util.concurrent.Callable<Boolean> {
                compileSilentVideoWithPrecache(
                    context = context,
                    scenes = scenes,
                    timings = timings,
                    width = width,
                    height = height,
                    outputFile = tempSilentVideo,
                    isEnhanceVideo = effectiveEnhance,
                    watermarkConfig = watermarkConfig,
                    subtitlesEnabled = subtitlesEnabled,
                    isCancelled = isCancelled
                ) { pr ->
                    onProgress(0.10f + 0.75f * pr)
                }
            })

            val audioFuture = parallelExecutor.submit(java.util.concurrent.Callable<Boolean> {
                val (sampleRate, audioSuccess) = generateTimelineAudio(
                    context = context,
                    voiceFiles = voiceFiles,
                    scenes = scenes,
                    bgMusicCategory = bgMusicCategory,
                    bgMusicVolume = bgMusicVolume,
                    bgMusicEnabled = bgMusicEnabled,
                    preserveOriginalAudio = preserveOriginalAudio,
                    pcmOutputFile = tempPcmAudio,
                    masterVoiceFile = masterVoiceFile,
                    voiceVolume = voiceVolume,
                    voiceEnabled = voiceEnabled,
                    customBgMusicPath = customBgMusicPath,
                    voiceTrimStartMs = voiceTrimStartMs,
                    voiceTrimDurationMs = voiceTrimDurationMs,
                    bgMusicTrimStartMs = bgMusicTrimStartMs,
                    isAudioCrossfadeEnabled = isAudioCrossfadeEnabled,
                    audioCrossfadeDurationMs = audioCrossfadeDurationMs,
                    isCancelled = isCancelled
                )
                if (isCancelled() || Thread.currentThread().isInterrupted) return@Callable false
                if (audioSuccess && tempPcmAudio.exists() && tempPcmAudio.length() > 0) {
                    Log.d(TAG, "Successfully prepared timeline audio PCM. Initiating AAC audio encoding (Stereo)...")
                    encodePcmToAac(tempPcmAudio, tempAacAudio, sampleRate, 2, isCancelled)
                } else {
                    false
                }
            })

            val videoSuccess = try {
                videoFuture.get()
            } catch (e: Exception) {
                Log.e(TAG, "Parallel video task exception", e)
                false
            }
            val pcmEncodingSuccess = try {
                audioFuture.get()
            } catch (e: Exception) {
                Log.e(TAG, "Parallel audio task exception", e)
                false
            }

            if (!videoSuccess || isCancelled() || Thread.currentThread().isInterrupted) {
                Log.e(TAG, "Compilation of raw video track failed or cancelled.")
                return false
            }

            // Final multiplex/remux to join audio and video tracks into MP4
            var compileSuccess = false
            if (pcmEncodingSuccess && tempAacAudio.exists() && tempAacAudio.length() > 0) {
                Log.d(TAG, "Muxing video track & narration track into high-fidelity result file...")
                onProgress(0.90f)

                if (FFmpegVideoWrapper.isFFmpegAvailable()) {
                    Log.d(TAG, "Attempting multiplexing via FFmpeg wrapper...")
                    compileSuccess = FFmpegVideoWrapper.executeFFmpegMux(tempSilentVideo, tempAacAudio, outputFile)
                    if (!compileSuccess && !isCancelled()) {
                        Log.w(TAG, "FFmpeg wrapper mux failed. Falling back to native MediaMuxer.")
                        compileSuccess = mergeVideoAndAudio(tempSilentVideo, tempAacAudio, outputFile, isCancelled)
                    }
                } else {
                    Log.d(TAG, "FFmpeg is not available. Using native MediaMuxer.")
                    compileSuccess = mergeVideoAndAudio(tempSilentVideo, tempAacAudio, outputFile, isCancelled)
                }
            } else {
                // Safe fallback: copy silent video if speech process was empty or failed
                Log.w(TAG, "Audio compiling skipped/failed, fallback to storing silent video.")
                try {
                    tempSilentVideo.copyTo(outputFile, overwrite = true)
                    compileSuccess = true
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to copy clean silent fallback file", e)
                }
            }

            if (isCancelled() || Thread.currentThread().isInterrupted) {
                return false
            }
            onProgress(1.0f)
            return compileSuccess
        } finally {
            parallelExecutor.shutdownNow()
            // Clean up ONLY per-export temporary files; keep scene_precache segments intact for fast re-exports!
            try { tempSilentVideo.delete() } catch (_: Exception) {}
            try { tempPcmAudio.delete() } catch (_: Exception) {}
            try { tempAacAudio.delete() } catch (_: Exception) {}
            if (isCancelled() || Thread.currentThread().isInterrupted) {
                try { if (outputFile.exists()) outputFile.delete() } catch (_: Exception) {}
            }
            try {
                android.os.Process.setThreadPriority(previousPriority)
            } catch (_: Throwable) {}
        }
    }

    private fun compileSilentVideoWithPrecache(
        context: Context,
        scenes: List<Scene>,
        timings: SceneTimings,
        width: Int,
        height: Int,
        outputFile: File,
        isEnhanceVideo: Boolean,
        watermarkConfig: WatermarkConfig?,
        subtitlesEnabled: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit
    ): Boolean {
        val segmentFiles = ArrayList<File>(scenes.size)
        var cacheHits = 0
        var allSegmentsReady = true

        for (i in scenes.indices) {
            if (isCancelled() || Thread.currentThread().isInterrupted) return false
            val scene = scenes[i]
            val framesCount = timings.sceneFramesCounts.getOrElse(i) { (scene.durationSeconds * FRAME_RATE).coerceAtLeast(1) }
            val sig = computeSceneVisualSignature(
                scene = scene,
                sceneIndex = i,
                width = width,
                height = height,
                sceneFramesCount = framesCount,
                isEnhanceVideo = isEnhanceVideo,
                subtitlesEnabled = subtitlesEnabled,
                watermarkConfig = watermarkConfig
            )
            val cached = getPrecachedSceneFile(context, sig)
            val segFile = if (cached != null) {
                cacheHits++
                cached
            } else {
                preRenderSceneIfNeeded(
                    context = context,
                    scene = scene,
                    sceneIndex = i,
                    width = width,
                    height = height,
                    sceneFramesCount = framesCount,
                    isEnhanceVideo = isEnhanceVideo,
                    subtitlesEnabled = subtitlesEnabled,
                    watermarkConfig = watermarkConfig,
                    isCancelled = isCancelled
                )
            }
            if (segFile != null && segFile.exists() && segFile.length() > 1024L) {
                segmentFiles.add(segFile)
            } else {
                allSegmentsReady = false
                break
            }
            onProgress(((i + 1).toFloat() / scenes.size.coerceAtLeast(1)) * 0.85f)
        }

        if (isCancelled() || Thread.currentThread().isInterrupted) return false

        if (allSegmentsReady && segmentFiles.size == scenes.size) {
            Log.i(TAG, "Fast Precache Export: $cacheHits/${scenes.size} scenes reused from disk cache; concatenating ${segmentFiles.size} segments...")
            val concatOk = concatenateSilentMp4Segments(
                segmentFiles = segmentFiles,
                sceneFramesCounts = timings.sceneFramesCounts,
                outputFile = outputFile,
                isCancelled = isCancelled
            ) { p ->
                onProgress(0.85f + 0.15f * p)
            }
            if (concatOk && outputFile.exists() && outputFile.length() > 1024L) {
                return true
            }
            Log.w(TAG, "Segment concatenation failed/mismatched; falling back safely to single-pass compileSilentVideo.")
            try { if (outputFile.exists()) outputFile.delete() } catch (_: Throwable) {}
        }

        return compileSilentVideo(
            context = context,
            scenes = scenes,
            timings = timings,
            width = width,
            height = height,
            outputFile = outputFile,
            isEnhanceVideo = isEnhanceVideo,
            watermarkConfig = watermarkConfig,
            subtitlesEnabled = subtitlesEnabled,
            isCancelled = isCancelled,
            onProgress = onProgress
        )
    }

    @android.annotation.SuppressLint("WrongConstant")
    fun concatenateSilentMp4Segments(
        segmentFiles: List<File>,
        sceneFramesCounts: IntArray,
        outputFile: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit = {}
    ): Boolean {
        if (segmentFiles.isEmpty() || isCancelled() || Thread.currentThread().isInterrupted) return false
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var muxerStopped = false
        var samplesWritten = 0

        try {
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var outTrackIndex = -1
            var expectedMime: String? = null
            var expectedWidth = -1
            var expectedHeight = -1
            var expectedCsd0: ByteArray? = null

            val frameDurationUs = 1_000_000L / FRAME_RATE
            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var baseOffsetUs = 0L
            var lastWrittenGlobalPtsUs = -1L

            for (segIdx in segmentFiles.indices) {
                if (isCancelled() || Thread.currentThread().isInterrupted) return false
                val segFile = segmentFiles[segIdx]
                if (!segFile.exists() || segFile.length() <= 512L) return false

                var extractor: MediaExtractor? = null
                try {
                    extractor = MediaExtractor()
                    extractor.setDataSource(segFile.absolutePath)
                    var videoTrack = -1
                    var trackFormat: MediaFormat? = null
                    for (t in 0 until extractor.trackCount) {
                        val fmt = extractor.getTrackFormat(t)
                        val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
                        if (mime.startsWith("video/")) {
                            videoTrack = t
                            trackFormat = fmt
                            break
                        }
                    }
                    if (videoTrack < 0 || trackFormat == null) return false

                    val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: ""
                    val w = if (trackFormat.containsKey(MediaFormat.KEY_WIDTH)) trackFormat.getInteger(MediaFormat.KEY_WIDTH) else -1
                    val h = if (trackFormat.containsKey(MediaFormat.KEY_HEIGHT)) trackFormat.getInteger(MediaFormat.KEY_HEIGHT) else -1
                    val csd0Buf = if (trackFormat.containsKey("csd-0")) trackFormat.getByteBuffer("csd-0") else null
                    val csd0Bytes = csd0Buf?.let { b ->
                        val dup = b.duplicate()
                        ByteArray(dup.remaining()).also { arr -> dup.get(arr) }
                    }

                    if (segIdx == 0) {
                        expectedMime = mime
                        expectedWidth = w
                        expectedHeight = h
                        expectedCsd0 = csd0Bytes
                        outTrackIndex = muxer.addTrack(trackFormat)
                        muxer.start()
                        muxerStarted = true
                    } else {
                        if (mime != expectedMime || w != expectedWidth || h != expectedHeight) {
                            Log.w(TAG, "Segment $segIdx format mismatch: $mime ${w}x${h} vs $expectedMime ${expectedWidth}x${expectedHeight}")
                            return false
                        }
                        if (expectedCsd0 != null && csd0Bytes != null && !expectedCsd0.contentEquals(csd0Bytes)) {
                            Log.w(TAG, "Segment $segIdx SPS/PPS csd-0 mismatch; falling back to single-pass compile.")
                            return false
                        }
                    }

                    extractor.selectTrack(videoTrack)
                    var segSamples = 0
                    var maxSegPtsUs = 0L
                    while (true) {
                        if (isCancelled() || Thread.currentThread().isInterrupted) return false
                        buffer.clear()
                        val sampleSize = extractor.readSampleData(buffer, 0)
                        if (sampleSize < 0) break

                        val rawPtsUs = extractor.sampleTime.coerceAtLeast(0L)
                        if (rawPtsUs > maxSegPtsUs) maxSegPtsUs = rawPtsUs
                        var targetPtsUs = baseOffsetUs + rawPtsUs
                        if (targetPtsUs <= lastWrittenGlobalPtsUs) {
                            targetPtsUs = lastWrittenGlobalPtsUs + 1L
                        }
                        lastWrittenGlobalPtsUs = targetPtsUs

                        info.offset = 0
                        info.size = sampleSize
                        info.presentationTimeUs = targetPtsUs
                        info.flags = extractor.sampleFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                        buffer.position(0)
                        buffer.limit(sampleSize)
                        muxer.writeSampleData(outTrackIndex, buffer, info)
                        samplesWritten++
                        segSamples++
                        extractor.advance()
                    }
                    if (segSamples == 0) return false

                    val plannedSegDurationUs = sceneFramesCounts.getOrElse(segIdx) { segSamples } * frameDurationUs
                    baseOffsetUs = maxOf(
                        baseOffsetUs + plannedSegDurationUs,
                        lastWrittenGlobalPtsUs + frameDurationUs,
                        baseOffsetUs + maxSegPtsUs + frameDurationUs
                    )
                    onProgress((segIdx + 1).toFloat() / segmentFiles.size.toFloat())
                } finally {
                    try { extractor?.release() } catch (_: Exception) {}
                }
            }
            return muxerStarted && samplesWritten > 0
        } catch (t: Throwable) {
            Log.e(TAG, "concatenateSilentMp4Segments failed: ${t.message}", t)
            return false
        } finally {
            if (muxer != null) {
                try {
                    if (muxerStarted && !muxerStopped && samplesWritten > 0) {
                        muxer.stop()
                        muxerStopped = true
                    }
                } catch (_: Exception) {}
                try { muxer.release() } catch (_: Exception) {}
            }
        }
    }

    private fun resolveSceneMediaSources(
        context: Context,
        scene: Scene,
        sceneIndex: Int,
        isCancelled: () -> Boolean
    ): Pair<String?, File?> {
        if (isCancelled()) return Pair(null, null)
        var resolvedImageSource: String? = null
        var path = scene.mediaPath
        var videoFile: File? = null

        if (!path.isNullOrEmpty()) {
            if (path.contains("1554050857-c84a8abdb5e4")) {
                path = path.replace("1554050857-c84a8abdb5e4", "1579783902614-a3fb3927b6a5")
            }

            val isVideo = isVideoPath(context, path)
            if (isVideo) {
                val isLocal = path.startsWith("/") && File(path).exists()
                if (isLocal) {
                    videoFile = File(path)
                    Log.d(TAG, "Using existing local moving video background for scene ${sceneIndex + 1}: $path")
                } else {
                    val localExistingFile = com.ritvyom.yashoraReelgenerator.data.repository.ProjectRepository.findExistingLocalMediaFile(context, path)
                    if (localExistingFile != null && localExistingFile.exists() && localExistingFile.length() > 0) {
                        videoFile = localExistingFile
                        Log.d(TAG, "Using existing local app storage moving video background for scene ${sceneIndex + 1}, bypassing download: ${localExistingFile.absolutePath}")
                    } else {
                        val cachedVideoFile = getCacheFileForUrl(context, path, "mp4")
                        if (cachedVideoFile.exists() && cachedVideoFile.length() > 0) {
                            videoFile = cachedVideoFile
                            Log.d(TAG, "Using locally cached moving video background for scene ${sceneIndex + 1}, bypassing download: ${cachedVideoFile.absolutePath}")
                        } else {
                            val downloadSuccess = downloadFile(context, path, cachedVideoFile)
                            if (downloadSuccess && cachedVideoFile.exists() && cachedVideoFile.length() > 0) {
                                videoFile = cachedVideoFile
                                Log.d(TAG, "Successfully downloaded moving video background for scene ${sceneIndex + 1} to permanent local media: ${cachedVideoFile.length()} bytes")
                            }
                        }
                    }
                }
            }

            if (videoFile == null) {
                if (path.startsWith("content://") || (path.startsWith("/") && File(path).exists())) {
                    resolvedImageSource = path
                } else if (path.startsWith("http://") || path.startsWith("https://") || path.startsWith("//")) {
                    val localExisting = com.ritvyom.yashoraReelgenerator.data.repository.ProjectRepository.findExistingLocalMediaFile(context, path)
                    if (localExisting != null && localExisting.exists() && localExisting.length() > 0) {
                        resolvedImageSource = localExisting.absolutePath
                    } else {
                        val cachedImg = getCacheFileForUrl(context, path, "jpg")
                        if (cachedImg.exists() && cachedImg.length() > 0) {
                            resolvedImageSource = cachedImg.absolutePath
                        } else {
                            val parsedUrlStr = if (path.startsWith("//")) "https:$path" else path
                            if (downloadFile(context, parsedUrlStr, cachedImg) && cachedImg.exists() && cachedImg.length() > 0) {
                                resolvedImageSource = cachedImg.absolutePath
                            } else {
                                resolvedImageSource = parsedUrlStr
                            }
                        }
                    }
                } else {
                    resolvedImageSource = path
                }
            }
        }
        return Pair(resolvedImageSource, videoFile)
    }

    private class VideoEncoderSession(
        val width: Int,
        val height: Int,
        val isEnhanceVideo: Boolean
    ) {
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var trackIndex = -1
        var muxerStarted = false
        var muxerStopped = false
        var videoSamplesWritten = 0
        var eglCore: EglCore? = null
        var windowSurface: WindowSurface? = null
        var glBlitter: GlBitmapBlitter? = null
        var useHardwareSurface = false
        var chosenColorFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
        var renderBitmap: Bitmap? = null
        lateinit var canvas: Canvas
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val bufferInfo = MediaCodec.BufferInfo()
        var presentationTimeUs = 0L
        var totalFramesInput = 0
        val frameDurationUs = 1000000L / FRAME_RATE

        val scaleFactor: Float = if (width > height) {
            (height.toFloat() / 720f).coerceIn(0.65f, 1.4f)
        } else {
            (width.toFloat() / 576f).coerceIn(0.8f, 2.0f)
        }

        val argbBuffer by lazy(LazyThreadSafetyMode.NONE) { IntArray(width * height) }
        val yuvBuffer by lazy(LazyThreadSafetyMode.NONE) { ByteArray(width * height * 3 / 2) }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f * scaleFactor
            textAlign = Paint.Align.CENTER
            style = Paint.Style.FILL
        }
        val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 24f * scaleFactor
            textAlign = Paint.Align.CENTER
            style = Paint.Style.FILL
        }
        val backgroundBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#99000000")
            style = Paint.Style.FILL
        }
        val brandingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            alpha = 110
            textSize = 14f * scaleFactor
            textAlign = Paint.Align.LEFT
            style = Paint.Style.FILL
        }

        fun setup(outputFile: File) {
            val mimeType = MediaFormat.MIMETYPE_VIDEO_AVC
            val baseBitRate = when {
                width <= 480 -> 1800000
                width <= 720 -> 3500000
                width <= 1080 -> 8000000
                width <= 1440 -> 14000000
                else -> 22000000
            }
            val calculatedBitRate = if (isEnhanceVideo) (baseBitRate * 1.75f).toInt() else baseBitRate

            var hwEncoder: MediaCodec? = null
            try {
                val surfaceFormat = MediaFormat.createVideoFormat(mimeType, width, height).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, calculatedBitRate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                        setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                    }
                }
                hwEncoder = MediaCodec.createEncoderByType(mimeType)
                encoder = hwEncoder
                hwEncoder.configure(surfaceFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val inputSurface = hwEncoder.createInputSurface()
                hwEncoder.start()

                val core = EglCore(flags = EglCore.FLAG_RECORDABLE)
                val winSurf = WindowSurface(core, inputSurface, releaseSurface = true)
                winSurf.makeCurrent()
                val blitter = GlBitmapBlitter(width, height)

                eglCore = core
                windowSurface = winSurf
                glBlitter = blitter
                useHardwareSurface = true
                Log.i(TAG, "⚡ Option A Activated: MediaCodec Hardware Input Surface (GPU Zero-Copy Acceleration) enabled successfully for ${width}x${height}!")
            } catch (e: Throwable) {
                Log.w(TAG, "Hardware Input Surface initialization failed, falling back to ByteBuffer mode: ${e.message}")
                useHardwareSurface = false
                try { glBlitter?.release() } catch (_: Throwable) {}
                try { eglCore?.makeNothingCurrent() } catch (_: Throwable) {}
                try { windowSurface?.releaseEglSurface() } catch (_: Throwable) {}
                try { eglCore?.release() } catch (_: Throwable) {}
                try { hwEncoder?.stop() } catch (_: Throwable) {}
                try { hwEncoder?.release() } catch (_: Throwable) {}
                try { encoder?.release() } catch (_: Throwable) {}
                try { windowSurface?.release() } catch (_: Throwable) {}
                glBlitter = null
                windowSurface = null
                eglCore = null
                encoder = null
                hwEncoder = null

                val fallbackEncoder = MediaCodec.createEncoderByType(mimeType)
                encoder = fallbackEncoder
                chosenColorFormat = selectColorFormat(fallbackEncoder, mimeType)

                val format = MediaFormat.createVideoFormat(mimeType, width, height).apply {
                    setInteger(MediaFormat.KEY_BIT_RATE, calculatedBitRate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, chosenColorFormat)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                        setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                    }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                        val maxDim = Math.max(width, height)
                        val level = when {
                            maxDim <= 720 -> MediaCodecInfo.CodecProfileLevel.AVCLevel31
                            maxDim <= 1280 -> MediaCodecInfo.CodecProfileLevel.AVCLevel31
                            maxDim <= 1920 -> MediaCodecInfo.CodecProfileLevel.AVCLevel4
                            maxDim <= 2560 -> MediaCodecInfo.CodecProfileLevel.AVCLevel5
                            else -> MediaCodecInfo.CodecProfileLevel.AVCLevel51
                        }
                        val profile = if (isEnhanceVideo) {
                            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                        } else {
                            MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline
                        }
                        setInteger(MediaFormat.KEY_PROFILE, profile)
                        setInteger(MediaFormat.KEY_LEVEL, level)
                    }
                }

                try {
                    fallbackEncoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                } catch (ex: Exception) {
                    val basicFormat = MediaFormat.createVideoFormat(mimeType, width, height).apply {
                        setInteger(MediaFormat.KEY_BIT_RATE, calculatedBitRate)
                        setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, chosenColorFormat)
                    }
                    fallbackEncoder.configure(basicFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
                fallbackEncoder.start()
                encoder = fallbackEncoder
            }

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            renderBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            canvas = Canvas(renderBitmap!!)
        }

        fun finalizeStream(isCancelled: () -> Boolean): Boolean {
            if (isCancelled() || Thread.currentThread().isInterrupted) return false
            val enc = encoder ?: return false
            if (useHardwareSurface) {
                try {
                    enc.signalEndOfInputStream()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed signaling hardware EOS", e)
                }
            } else {
                var eosQueued = false
                var dequeueAttempts = 0
                while (!eosQueued && dequeueAttempts < 30 && !isCancelled()) {
                    val inputBufIndex = enc.dequeueInputBuffer(10000)
                    if (inputBufIndex >= 0) {
                        enc.queueInputBuffer(inputBufIndex, 0, 0, presentationTimeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        eosQueued = true
                    } else {
                        drainEncoder(
                            encoder = enc,
                            muxer = muxer,
                            bufferInfo = bufferInfo,
                            timeoutUs = 2500L,
                            isMuxerStarted = { muxerStarted },
                            getTrackIndex = { trackIndex },
                            onSampleWritten = { videoSamplesWritten++ }
                        ) { index ->
                            trackIndex = index
                            muxerStarted = true
                        }
                        dequeueAttempts++
                        try { Thread.sleep(10) } catch (_: Exception) {}
                    }
                }
            }

            var drainAttempts = 0
            while (drainAttempts < 120) {
                if (isCancelled() || Thread.currentThread().isInterrupted) return false
                val status = drainEncoder(
                    encoder = enc,
                    muxer = muxer,
                    bufferInfo = bufferInfo,
                    timeoutUs = 10000L,
                    isMuxerStarted = { muxerStarted },
                    getTrackIndex = { trackIndex },
                    onSampleWritten = { videoSamplesWritten++ }
                ) { index ->
                    trackIndex = index
                    muxerStarted = true
                }
                if (status == 1) break
                drainAttempts++
            }
            return muxerStarted && videoSamplesWritten > 0
        }

        fun release() {
            try {
                if (renderBitmap != null && !renderBitmap!!.isRecycled) {
                    renderBitmap!!.recycle()
                }
                renderBitmap = null
            } catch (_: Exception) {}
            try { glBlitter?.release() } catch (_: Exception) {}
            try { eglCore?.makeNothingCurrent() } catch (_: Exception) {}
            try { windowSurface?.releaseEglSurface() } catch (_: Exception) {}
            try { eglCore?.release() } catch (_: Exception) {}
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try { windowSurface?.release() } catch (_: Exception) {}
            if (muxer != null) {
                try {
                    if (muxerStarted && !muxerStopped && videoSamplesWritten > 0) {
                        muxer!!.stop()
                        muxerStopped = true
                    }
                } catch (_: Exception) {}
                try { muxer!!.release() } catch (_: Exception) {}
            }
        }
    }

    private fun renderSceneFramesToSession(
        context: Context,
        session: VideoEncoderSession,
        scene: Scene,
        sceneIndex: Int,
        imgSource: String?,
        tempVid: File?,
        sceneFramesCount: Int,
        watermarkConfig: WatermarkConfig?,
        subtitlesEnabled: Boolean,
        isCancelled: () -> Boolean,
        onFrameRendered: (Int) -> Unit = {}
    ): Boolean {
        val width = session.width
        val height = session.height
        val scaleFactor = session.scaleFactor
        val isEnhanceVideo = session.isEnhanceVideo
        val canvas = session.canvas
        val paint = session.paint
        val textPaint = session.textPaint
        val overlayPaint = session.overlayPaint
        val backgroundBoxPaint = session.backgroundBoxPaint

        var currentSceneBmp: Bitmap? = null
        var retriever: android.media.MediaMetadataRetriever? = null
        var sequentialDecoder: SequentialFrameDecoder? = null
        var lastValidVideoFrame: Bitmap? = null
        var lastFrameOwnedBySequential = false

        try {
            var sourceFrameCount = 0
            var videoDurationUs = 0L
            if (tempVid != null && tempVid.exists()) {
                try {
                    sequentialDecoder = SequentialFrameDecoder(tempVid, width, height, isEnhanceVideo = isEnhanceVideo)
                } catch (e: Exception) {
                    Log.e(TAG, "SequentialFrameDecoder init failed for scene ${sceneIndex + 1}, falling back to retriever.", e)
                    sequentialDecoder = null
                }

                retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(tempVid.absolutePath)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        val countStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)
                        if (!countStr.isNullOrEmpty()) {
                            sourceFrameCount = countStr.toIntOrNull() ?: 0
                        }
                    }
                    val durStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    if (!durStr.isNullOrEmpty()) {
                        videoDurationUs = (durStr.toLongOrNull() ?: 0L) * 1000L
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed setting media data source for temp video", e)
                    retriever = null
                }
            }

            var bmp: Bitmap? = null
            if (tempVid == null || !tempVid.exists() || sequentialDecoder == null) {
                if (!imgSource.isNullOrEmpty()) {
                    bmp = downloadBitmap(context, imgSource, width, height)
                }
                if (bmp == null && tempVid != null && tempVid.exists()) {
                    try {
                        val fbRet = retriever ?: android.media.MediaMetadataRetriever().apply { setDataSource(tempVid.absolutePath) }
                        bmp = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                            fbRet.getScaledFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST, width, height)
                        } else null
                        if (bmp == null) bmp = fbRet.getFrameAtTime(0)
                        if (fbRet !== retriever) fbRet.release()
                    } catch (_: Throwable) {}
                }
                if (bmp == null) {
                    val targetAspectRatio = if (width > height) "16:9" else if (width == height) "1:1" else "9:16"
                    val fallbackPath = LocalAssetFallbackManager.getCuratedFallbackAsset(
                        context = context,
                        sceneIndex = sceneIndex,
                        style = scene.visualPrompt,
                        aspectRatio = targetAspectRatio
                    )
                    if (fallbackPath.isNotEmpty() && File(fallbackPath).exists()) {
                        bmp = decodeSampledBitmapFromFile(fallbackPath, width, height)
                    }
                }
                if (bmp == null) {
                    val seed = kotlin.math.abs((scene.visualPrompt + sceneIndex).hashCode())
                    bmp = downloadBitmap(context, "https://picsum.photos/seed/$seed/$width/$height", width, height)
                }
                if (bmp == null) {
                    bmp = createProceduralFallbackBitmap(width, height, sceneIndex)
                }
                val maxWorkDim = (Math.max(width, height) * 1.15f).toInt()
                if (bmp.width > maxWorkDim || bmp.height > maxWorkDim) {
                    val scale = maxWorkDim.toFloat() / Math.max(bmp.width, bmp.height)
                    val targetW = (bmp.width * scale).toInt().coerceAtLeast(1)
                    val targetH = (bmp.height * scale).toInt().coerceAtLeast(1)
                    val scaled = Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
                    bmp.recycle()
                    bmp = scaled
                }
                if (isEnhanceVideo) {
                    val sharpBmp = enhanceBitmapHighClarity(bmp)
                    if (sharpBmp != bmp) {
                        bmp.recycle()
                        bmp = sharpBmp
                    }
                }
            }
            currentSceneBmp = bmp

            val curTypeface = getTypefaceByName(scene.captionFont, context)
            textPaint.typeface = curTypeface
            overlayPaint.typeface = curTypeface

            val colorPaint = Paint(paint).apply {
                isFilterBitmap = true
                isAntiAlias = true
                if (isEnhanceVideo) {
                    val cm = android.graphics.ColorMatrix()
                    val baseSat = (scene.saturationValue * 1.10f).coerceIn(0.5f, 2.0f)
                    cm.setSaturation(baseSat)
                    val contrastScale = 1.08f
                    val contrastTranslate = (-0.5f * contrastScale + 0.5f) * 255f + 3f
                    val contrastMatrix = android.graphics.ColorMatrix(floatArrayOf(
                        contrastScale, 0f, 0f, 0f, contrastTranslate,
                        0f, contrastScale, 0f, 0f, contrastTranslate,
                        0f, 0f, contrastScale, 0f, contrastTranslate,
                        0f, 0f, 0f, 1f, 0f
                    ))
                    cm.postConcat(contrastMatrix)
                    if (scene.brightnessValue != 0f || scene.warmthValue != 0f) {
                        val matrixArray = cm.array
                        if (scene.brightnessValue != 0f) {
                            val brightOffset = (scene.brightnessValue / 100f) * 255f
                            matrixArray[4] = matrixArray[4] + brightOffset
                            matrixArray[9] = matrixArray[9] + brightOffset
                            matrixArray[14] = matrixArray[14] + brightOffset
                        }
                        if (scene.warmthValue != 0f) {
                            val warmthOffset = (scene.warmthValue / 100f) * 40f
                            matrixArray[4] = matrixArray[4] + warmthOffset
                            matrixArray[14] = matrixArray[14] - warmthOffset
                        }
                        cm.set(matrixArray)
                    }
                    colorFilter = android.graphics.ColorMatrixColorFilter(cm)
                } else if (scene.saturationValue != 1.0f || scene.brightnessValue != 0f || scene.warmthValue != 0f) {
                    val cm = android.graphics.ColorMatrix()
                    cm.setSaturation(scene.saturationValue)
                    if (scene.brightnessValue != 0f) {
                        val brightOffset = (scene.brightnessValue / 100f) * 255f
                        val matrixArray = cm.array
                        matrixArray[4] = matrixArray[4] + brightOffset
                        matrixArray[9] = matrixArray[9] + brightOffset
                        matrixArray[14] = matrixArray[14] + brightOffset
                        cm.set(matrixArray)
                    }
                    if (scene.warmthValue != 0f) {
                        val warmthOffset = (scene.warmthValue / 100f) * 40f
                        val matrixArray = cm.array
                        matrixArray[4] = matrixArray[4] + warmthOffset
                        matrixArray[14] = matrixArray[14] - warmthOffset
                        cm.set(matrixArray)
                    }
                    colorFilter = android.graphics.ColorMatrixColorFilter(cm)
                }
            }

            val filter = EditorConstants.FILTERS.getOrNull(scene.selectedFilterIndex)
            val tintPaint: Paint? = if (filter != null && filter.tintColor.alpha > 0f) {
                Paint().apply {
                    color = Color.argb(
                        (filter.tintColor.alpha * 255).toInt(),
                        (filter.tintColor.red * 255).toInt(),
                        (filter.tintColor.green * 255).toInt(),
                        (filter.tintColor.blue * 255).toInt()
                    )
                    style = Paint.Style.FILL
                }
            } else null

            val maskPath: android.graphics.Path? = when (scene.maskShape) {
                "Circle" -> android.graphics.Path().apply {
                    addCircle(width / 2f, height / 2f, Math.min(width, height) / 2f, android.graphics.Path.Direction.CW)
                }
                "Rectangle" -> android.graphics.Path().apply {
                    val margin = 20f * scaleFactor
                    addRoundRect(
                        margin, margin, width - margin, height - margin,
                        24f * scaleFactor, 24f * scaleFactor,
                        android.graphics.Path.Direction.CW
                    )
                }
                else -> null
            }

            val overlayText = scene.textOverlay?.takeIf { it.isNotEmpty() }
            val overlayBoxRect: RectF?
            val overlayTextY: Float
            val overlayTextX: Float
            if (overlayText != null) {
                val parsedColor = try { Color.parseColor(scene.overlayColor) } catch (e: Exception) { Color.WHITE }
                overlayPaint.color = parsedColor
                val curFontSize = (scene.textOverlayFontSize.coerceIn(12f, 60f) * scaleFactor * scene.textOverlayScale.coerceIn(0.4f, 4.0f))
                overlayPaint.textSize = curFontSize
                val rect = Rect()
                overlayPaint.getTextBounds(overlayText, 0, overlayText.length, rect)
                val boxW = rect.width() + (24 * scaleFactor).toInt()
                val boxH = rect.height() + (16 * scaleFactor).toInt()
                val centerX = width * scene.textOverlayX.coerceIn(0.05f, 0.95f)
                val centerY = height * scene.textOverlayY.coerceIn(0.05f, 0.95f)
                overlayBoxRect = RectF(
                    centerX - boxW / 2f,
                    centerY - boxH / 2f,
                    centerX + boxW / 2f,
                    centerY + boxH / 2f
                )
                overlayTextX = centerX
                overlayTextY = centerY + rect.height() / 2f - 2f * scaleFactor
            } else {
                overlayBoxRect = null
                overlayTextX = 0f
                overlayTextY = 0f
            }

            val stickerText = scene.stickerName.takeIf { it.isNotEmpty() && it != "None" }
            val stickerSize = (46f * scaleFactor * scene.stickerScale.coerceIn(0.4f, 4.0f))
            val stickerX = width * scene.stickerX.coerceIn(0.05f, 0.95f)
            val stickerY = height * scene.stickerY.coerceIn(0.05f, 0.95f)
            val stickerPaint = if (stickerText != null) {
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textAlign = Paint.Align.CENTER
                    textSize = stickerSize
                }
            } else null

            val sceneLayers = scene.getCanvasLayers()
            val subtitle = scene.effectiveSubtitle
            val subtitleLines: List<String>
            val subtitleBoxRect: RectF?
            val subtitleDrawBox: Boolean
            val aspectRatio = width.toFloat() / height.toFloat().coerceAtLeast(1f)
            val isLandscapeVideo = aspectRatio > 1.15f
            val isWidescreenVideo = aspectRatio >= 1.6f

            val subtitleTextSize = when {
                isWidescreenVideo -> 15.5f * scaleFactor
                isLandscapeVideo -> 17.5f * scaleFactor
                aspectRatio >= 0.95f -> 20f * scaleFactor
                else -> 24f * scaleFactor
            }
            val subtitleLineHeight = subtitleTextSize * 1.34f
            val subtitlePaddingVert = if (isLandscapeVideo) 7.5f * scaleFactor else 14f * scaleFactor
            val subtitlePaddingHoriz = if (isLandscapeVideo) 14f * scaleFactor else 20f * scaleFactor
            val subtitleBgColor: Int
            val subtitleUseGlow: Boolean
            val subtitleUseStroke: Boolean
            val subtitleStrokeWidth = if (isLandscapeVideo) 3.2f * scaleFactor else 5f * scaleFactor
            val subtitleStrokeColor: Int
            val subtitleGlowColor: Int

            if (subtitlesEnabled && subtitle.isNotEmpty()) {
                val defaultColorStr = scene.subtitleColor.ifEmpty { "#FFFFFF" }
                val defaultBgColorStr = scene.subtitleBgColor.ifEmpty { "#99000000" }
                val resolvedTextColor: Int

                when (scene.subtitleDesign) {
                    "Rainbow Pop" -> {
                        resolvedTextColor = Color.parseColor("#FFE600")
                        subtitleBgColor = Color.TRANSPARENT
                        subtitleDrawBox = false
                        subtitleUseGlow = false
                        subtitleUseStroke = true
                        subtitleStrokeColor = Color.BLACK
                        subtitleGlowColor = 0
                    }
                    "MrBeast Punch" -> {
                        resolvedTextColor = Color.parseColor("#FFFF00")
                        subtitleBgColor = Color.TRANSPARENT
                        subtitleDrawBox = false
                        subtitleUseGlow = false
                        subtitleUseStroke = true
                        subtitleStrokeColor = Color.BLACK
                        subtitleGlowColor = 0
                    }
                    "Alex Hormozi" -> {
                        resolvedTextColor = Color.WHITE
                        subtitleBgColor = Color.parseColor("#E6111116")
                        subtitleDrawBox = true
                        subtitleUseGlow = false
                        subtitleUseStroke = false
                        subtitleStrokeColor = 0
                        subtitleGlowColor = 0
                    }
                    "TikTok Yellow" -> {
                        resolvedTextColor = Color.parseColor("#FFE600")
                        subtitleBgColor = Color.parseColor("#CC111111")
                        subtitleDrawBox = true
                        subtitleUseGlow = false
                        subtitleUseStroke = false
                        subtitleStrokeColor = 0
                        subtitleGlowColor = 0
                    }
                    "Cyber Neon" -> {
                        resolvedTextColor = Color.parseColor("#00F0FF")
                        subtitleBgColor = Color.TRANSPARENT
                        subtitleDrawBox = false
                        subtitleUseGlow = true
                        subtitleUseStroke = false
                        subtitleStrokeColor = 0
                        subtitleGlowColor = Color.parseColor("#00F0FF")
                    }
                    "Fire Energy" -> {
                        resolvedTextColor = Color.parseColor("#FF5722")
                        subtitleBgColor = Color.TRANSPARENT
                        subtitleDrawBox = false
                        subtitleUseGlow = false
                        subtitleUseStroke = true
                        subtitleStrokeColor = Color.parseColor("#1B0A02")
                        subtitleGlowColor = 0
                    }
                    "Hot Pink Style" -> {
                        resolvedTextColor = Color.parseColor("#FFFFFF")
                        subtitleBgColor = Color.parseColor("#FF007F")
                        subtitleDrawBox = true
                        subtitleUseGlow = false
                        subtitleUseStroke = false
                        subtitleStrokeColor = 0
                        subtitleGlowColor = 0
                    }
                    "Minimal Borderless", "Clean Minimal" -> {
                        resolvedTextColor = try { Color.parseColor(defaultColorStr) } catch (e: Exception) { Color.WHITE }
                        subtitleBgColor = Color.TRANSPARENT
                        subtitleDrawBox = false
                        subtitleUseGlow = false
                        subtitleUseStroke = false
                        subtitleStrokeColor = 0
                        subtitleGlowColor = 0
                    }
                    "Double Outline" -> {
                        resolvedTextColor = try { Color.parseColor(defaultColorStr) } catch (e: Exception) { Color.WHITE }
                        subtitleBgColor = Color.TRANSPARENT
                        subtitleDrawBox = false
                        subtitleUseGlow = false
                        subtitleUseStroke = true
                        subtitleStrokeColor = Color.BLACK
                        subtitleGlowColor = 0
                    }
                    "Royal Gold" -> {
                        resolvedTextColor = Color.parseColor("#FFD700")
                        subtitleBgColor = Color.parseColor("#E61A1502")
                        subtitleDrawBox = true
                        subtitleUseGlow = false
                        subtitleUseStroke = false
                        subtitleStrokeColor = 0
                        subtitleGlowColor = 0
                    }
                    else -> {
                        resolvedTextColor = try { Color.parseColor(defaultColorStr) } catch (e: Exception) { Color.WHITE }
                        subtitleBgColor = try { Color.parseColor(defaultBgColorStr) } catch (e: Exception) { Color.parseColor("#99000000") }
                        subtitleDrawBox = true
                        subtitleUseGlow = false
                        subtitleUseStroke = false
                        subtitleStrokeColor = 0
                        subtitleGlowColor = 0
                    }
                }

                textPaint.color = resolvedTextColor
                textPaint.textSize = subtitleTextSize

                val widthFraction = when {
                    isWidescreenVideo -> 0.60f
                    isLandscapeVideo -> 0.68f
                    aspectRatio >= 0.95f -> 0.78f
                    else -> 0.88f
                }
                val maxSubtitleWidth = width * widthFraction
                val wordsPerLine = if (isWidescreenVideo) 6 else if (isLandscapeVideo) 6 else 5
                subtitleLines = splitTextToLines(subtitle, textPaint, maxSubtitleWidth, maxWordsPerLine = wordsPerLine)

                var maxLineWidth = 0f
                for (l in subtitleLines) {
                    val lw = textPaint.measureText(l)
                    if (lw > maxLineWidth) maxLineWidth = lw
                }
                val finalBoxWidth = (maxLineWidth + (subtitlePaddingHoriz * 2f)).coerceAtMost(maxSubtitleWidth)
                val boxLeft = (width - finalBoxWidth) / 2f
                val boxRight = boxLeft + finalBoxWidth
                val totalTextHeight = subtitleLines.size * subtitleLineHeight
                val boxHeight = totalTextHeight + (subtitlePaddingVert * 2f)

                val bottomMargin = when {
                    isWidescreenVideo -> 34f * scaleFactor
                    isLandscapeVideo -> 44f * scaleFactor
                    else -> 115f * scaleFactor
                }
                val boxBottom = height - bottomMargin
                val boxTop = boxBottom - boxHeight

                subtitleBoxRect = RectF(boxLeft, boxTop, boxRight, boxBottom)
            } else {
                subtitleLines = emptyList()
                subtitleBoxRect = null
                subtitleDrawBox = false
                subtitleBgColor = 0
                subtitleUseGlow = false
                subtitleUseStroke = false
                subtitleStrokeColor = 0
                subtitleGlowColor = 0
            }

            val precomputedStrokePaint: Paint? = if (subtitleUseStroke) {
                Paint(textPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = subtitleStrokeWidth
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                    color = subtitleStrokeColor
                }
            } else null

            val precomputedFillPaint = Paint(textPaint).apply {
                style = Paint.Style.FILL
                if (subtitleUseGlow) {
                    setShadowLayer(8f * scaleFactor, 0f, 0f, subtitleGlowColor)
                } else {
                    setShadowLayer(3f * scaleFactor, 1.5f * scaleFactor, 1.5f * scaleFactor, Color.BLACK)
                }
            }

            val isMultiColorSubtitle = scene.subtitleDesign == "Rainbow Pop" ||
                    scene.subtitleDesign == "MrBeast Punch" ||
                    scene.subtitleDesign == "Alex Hormozi" ||
                    scene.subtitleDesign == "Fire Energy" ||
                    scene.subtitleDesign == "Cyber Neon" ||
                    scene.subtitleDesign == "Hot Pink Style" ||
                    scene.subtitleDesign == "Royal Gold"
            val preparedSubtitleLines = ArrayList<PreparedSubtitleLine>()
            if (subtitleLines.isNotEmpty() && subtitleBoxRect != null) {
                for (lineIdx in subtitleLines.indices) {
                    val lineText = subtitleLines[lineIdx]
                    val lineY = subtitleBoxRect.top + subtitlePaddingVert + (lineIdx + 0.75f) * subtitleLineHeight

                    if (isMultiColorSubtitle) {
                        val words = lineText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                        if (words.isNotEmpty()) {
                            val spaceWidth = (textPaint.measureText(" ") * 1.35f).coerceAtLeast(12f * scaleFactor)
                            val prepWords = ArrayList<PreparedSubtitleWord>(words.size)
                            var totalW = 0f
                            for (wIdx in words.indices) {
                                val w = words[wIdx]
                                val wW = textPaint.measureText(w)
                                totalW += wW
                                val wordColor = when (scene.subtitleDesign) {
                                    "Rainbow Pop" -> when (wIdx % 5) {
                                        0 -> Color.parseColor("#FFE600")
                                        1 -> Color.parseColor("#00F0FF")
                                        2 -> Color.parseColor("#FF007F")
                                        3 -> Color.parseColor("#00FF66")
                                        else -> Color.parseColor("#FF6D00")
                                    }
                                    "MrBeast Punch" -> when (wIdx % 3) {
                                        0 -> Color.parseColor("#FFFF00")
                                        1 -> Color.parseColor("#00FF66")
                                        else -> Color.WHITE
                                    }
                                    "Alex Hormozi" -> when (wIdx % 2) {
                                        1 -> Color.parseColor("#FFE600")
                                        else -> Color.WHITE
                                    }
                                    "Fire Energy" -> when (wIdx % 3) {
                                        0 -> Color.parseColor("#FF5722")
                                        1 -> Color.parseColor("#FFD600")
                                        else -> Color.WHITE
                                    }
                                    "Cyber Neon" -> when (wIdx % 3) {
                                        0 -> Color.parseColor("#00F0FF")
                                        1 -> Color.parseColor("#FF00E5")
                                        else -> Color.WHITE
                                    }
                                    "Hot Pink Style" -> when (wIdx % 3) {
                                        0 -> Color.parseColor("#FF007F")
                                        1 -> Color.parseColor("#C084FC")
                                        else -> Color.WHITE
                                    }
                                    "Royal Gold" -> when (wIdx % 3) {
                                        0 -> Color.parseColor("#FFD700")
                                        1 -> Color.parseColor("#FFA000")
                                        else -> Color.WHITE
                                    }
                                    else -> textPaint.color
                                }
                                prepWords.add(PreparedSubtitleWord(w, wordColor, wW))
                            }
                            val fullLineWidth = totalW + spaceWidth * (words.size - 1).coerceAtLeast(0)
                            val startX = (width - fullLineWidth) / 2f
                            preparedSubtitleLines.add(PreparedSubtitleLine(lineText, lineY, prepWords, fullLineWidth, startX))
                        }
                    } else {
                        preparedSubtitleLines.add(PreparedSubtitleLine(lineText, lineY, null, 0f, width / 2f))
                    }
                }
            }

            val preparedCanvasLayers = ArrayList<PreparedCanvasLayer>()
            if (sceneLayers.isNotEmpty()) {
                for (layer in sceneLayers) {
                    if (!layer.isVisible) continue
                    if (layer.type == "TEXT" && layer.content.isNotEmpty()) {
                        val layerText = layer.content.uppercase()
                        val layerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = try { Color.parseColor(layer.color) } catch (e: Exception) { Color.WHITE }
                            textSize = 24f * scaleFactor * layer.scale.coerceIn(0.3f, 4.0f)
                            textAlign = Paint.Align.CENTER
                            style = Paint.Style.FILL
                            typeface = when (layer.font) {
                                "Sans-Serif" -> Typeface.SANS_SERIF
                                "Serif" -> Typeface.SERIF
                                "Monospace" -> Typeface.MONOSPACE
                                "Display Bold" -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                                "TikTok Style" -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                                "Insta Premium" -> Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
                                else -> Typeface.DEFAULT_BOLD
                            }
                        }
                        val textBounds = Rect()
                        layerPaint.getTextBounds(layerText, 0, layerText.length, textBounds)
                        val boxW = textBounds.width() + (24 * scaleFactor).toInt()
                        val boxH = textBounds.height() + (16 * scaleFactor).toInt()
                        val centerX = width * layer.x.coerceIn(0.05f, 0.95f)
                        val centerY = height * layer.y.coerceIn(0.05f, 0.95f)
                        val layerBox = RectF(
                            centerX - boxW / 2f,
                            centerY - boxH / 2f,
                            centerX + boxW / 2f,
                            centerY + boxH / 2f
                        )
                        val drawY = centerY + textBounds.height() / 2f - 2f * scaleFactor
                        preparedCanvasLayers.add(PreparedCanvasLayer("TEXT", layerText, centerX, drawY, layer.rotation, layerPaint, layerBox))
                    } else if (layer.type == "STICKER" && layer.content.isNotEmpty() && layer.content != "None") {
                        val stSize = 46f * scaleFactor * layer.scale.coerceIn(0.3f, 4.0f)
                        val stPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            textAlign = Paint.Align.CENTER
                            textSize = stSize
                        }
                        val stX = width * layer.x.coerceIn(0.05f, 0.95f)
                        val stY = height * layer.y.coerceIn(0.05f, 0.95f)
                        preparedCanvasLayers.add(PreparedCanvasLayer("STICKER", layer.content, stX, stY, layer.rotation, stPaint, null))
                    }
                }
            }

            val precomputedVigPaint: Paint? = if (scene.vignetteValue > 0f) {
                val vigRadius = kotlin.math.hypot(width / 2f, height / 2f)
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = android.graphics.RadialGradient(
                        width / 2f,
                        height / 2f,
                        vigRadius,
                        intArrayOf(Color.TRANSPARENT, Color.argb((scene.vignetteValue * 220).toInt().coerceIn(0, 255), 0, 0, 0)),
                        floatArrayOf(0.35f, 1.0f),
                        Shader.TileMode.CLAMP
                    )
                }
            } else null

            val dimPaint = Paint().apply {
                color = Color.argb(165, 12, 9, 20)
                style = Paint.Style.FILL
            }

            val srcRect = Rect()
            val dstRect = RectF()
            val bgDstRect = RectF()
            val enc = session.encoder ?: return false

            for (frame in 0 until sceneFramesCount) {
                if (isCancelled() || Thread.currentThread().isInterrupted) return false

                canvas.drawColor(CANVAS_BG_COLOR)

                var frameBmp: Bitmap? = null
                var frameFromSeq = false
                if (sequentialDecoder != null) {
                    try {
                        frameBmp = sequentialDecoder.getNextFrame()
                        if (frameBmp != null) frameFromSeq = true
                    } catch (e: Exception) {
                        Log.w(TAG, "SequentialFrameDecoder failed to retrieve next frame for scene ${sceneIndex + 1}", e)
                    }
                }

                if (frameBmp == null && retriever != null && lastValidVideoFrame == null) {
                    val targetFrameIdx = if (sourceFrameCount > 0) (frame % sourceFrameCount) else -1
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P && targetFrameIdx >= 0) {
                        try {
                            frameBmp = retriever.getFrameAtIndex(targetFrameIdx)
                        } catch (e: Exception) {
                            Log.w(TAG, "getFrameAtIndex failed for index $targetFrameIdx", e)
                        }
                    }

                    if (frameBmp == null) {
                        val targetTimeUs = (frame * 1000000L) / FRAME_RATE
                        val timeUs = if (videoDurationUs > 0) targetTimeUs % videoDurationUs else targetTimeUs
                        try {
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                                try {
                                    frameBmp = retriever.getScaledFrameAtTime(
                                        timeUs,
                                        android.media.MediaMetadataRetriever.OPTION_CLOSEST,
                                        width,
                                        height
                                    )
                                } catch (ex: Exception) {
                                    Log.w(TAG, "retriever.getScaledFrameAtTime failed, trying getFrameAtTime", ex)
                                }
                            }
                            if (frameBmp == null) {
                                frameBmp = retriever.getFrameAtTime(timeUs, android.media.MediaMetadataRetriever.OPTION_CLOSEST)
                                    ?: retriever.getFrameAtTime(timeUs)
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed getting video frame at $timeUs Us", e)
                        }
                    }
                }

                if (frameBmp != null) {
                    if (isEnhanceVideo && !frameFromSeq) {
                        val sharpFrame = enhanceBitmapHighClarity(frameBmp)
                        if (sharpFrame != frameBmp) {
                            frameBmp.recycle()
                            frameBmp = sharpFrame
                        }
                    }
                    if (!lastFrameOwnedBySequential && lastValidVideoFrame != null && lastValidVideoFrame != frameBmp && !lastValidVideoFrame.isRecycled) {
                        try { lastValidVideoFrame.recycle() } catch (_: Throwable) {}
                    }
                    lastValidVideoFrame = frameBmp
                    lastFrameOwnedBySequential = frameFromSeq
                }

                val activeBmpToDraw = if (lastValidVideoFrame != null && !lastValidVideoFrame.isRecycled) {
                    lastValidVideoFrame
                } else if (bmp != null && !bmp.isRecycled) {
                    bmp
                } else {
                    if (bmp == null) {
                        val generated = createProceduralFallbackBitmap(width, height, sceneIndex)
                        bmp = generated
                        currentSceneBmp = generated
                        generated
                    } else {
                        createProceduralFallbackBitmap(width, height, sceneIndex)
                    }
                }

                srcRect.set(0, 0, activeBmpToDraw.width, activeBmpToDraw.height)
                val scaleX = width.toFloat() / activeBmpToDraw.width
                val scaleY = height.toFloat() / activeBmpToDraw.height
                val aspectDisparity = if (scaleX > scaleY) scaleX / scaleY else scaleY / scaleX
                val isAspectMismatch = aspectDisparity > 1.25f
                val baseScale = if (isAspectMismatch) Math.min(scaleX, scaleY) else Math.max(scaleX, scaleY)

                val progress = frame.toFloat() / sceneFramesCount.coerceAtLeast(1)
                val effectType = sceneIndex % 4
                var currentScale = baseScale
                var dX = 0f
                val dY = 0f

                when (effectType) {
                    0 -> currentScale = baseScale * (1.0f + 0.08f * progress)
                    1 -> currentScale = baseScale * (1.08f - 0.08f * progress)
                    2 -> {
                        currentScale = baseScale * 1.08f
                        val maxPanOffset = (width * 0.04f)
                        dX = maxPanOffset - (progress * 2f * maxPanOffset)
                    }
                    3 -> {
                        currentScale = baseScale * (1.02f + 0.06f * progress)
                        val maxPanOffset = (width * 0.03f)
                        dX = -maxPanOffset + (progress * 2f * maxPanOffset)
                    }
                }

                val dW = activeBmpToDraw.width * currentScale
                val dH = activeBmpToDraw.height * currentScale
                val left = (width - dW) / 2 + dX
                val top = (height - dH) / 2 + dY
                dstRect.set(left, top, left + dW, top + dH)

                canvas.save()
                if (scene.rotationDegrees != 0) {
                    canvas.rotate(scene.rotationDegrees.toFloat(), width / 2f, height / 2f)
                }
                val sX = if (scene.isFlippedHorizontal) -1f else 1f
                val sY = if (scene.isFlippedVertical) -1f else 1f
                if (scene.isFlippedHorizontal || scene.isFlippedVertical) {
                    canvas.scale(sX, sY, width / 2f, height / 2f)
                }
                if (maskPath != null) {
                    canvas.clipPath(maskPath)
                }

                if (isAspectMismatch) {
                    val bgScale = Math.max(scaleX, scaleY)
                    val bgW = activeBmpToDraw.width * bgScale
                    val bgH = activeBmpToDraw.height * bgScale
                    val bgLeft = (width - bgW) / 2f
                    val bgTop = (height - bgH) / 2f
                    bgDstRect.set(bgLeft, bgTop, bgLeft + bgW, bgTop + bgH)
                    canvas.drawBitmap(activeBmpToDraw, srcRect, bgDstRect, colorPaint)
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
                }

                canvas.drawBitmap(activeBmpToDraw, srcRect, dstRect, colorPaint)
                canvas.restore()

                if (tintPaint != null) {
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), tintPaint)
                }

                if (preparedCanvasLayers.isNotEmpty()) {
                    for (layer in preparedCanvasLayers) {
                        if (layer.type == "TEXT") {
                            if (layer.rotation != 0f) {
                                canvas.save()
                                canvas.rotate(layer.rotation, layer.boxRect!!.centerX(), layer.boxRect.centerY())
                            }
                            canvas.drawRoundRect(layer.boxRect!!, 8f * scaleFactor, 8f * scaleFactor, backgroundBoxPaint)
                            canvas.drawText(layer.content, layer.x, layer.y, layer.paint)
                            if (layer.rotation != 0f) canvas.restore()
                        } else if (layer.type == "STICKER") {
                            if (layer.rotation != 0f) {
                                canvas.save()
                                canvas.rotate(layer.rotation, layer.x, layer.y)
                            }
                            canvas.drawText(layer.content, layer.x, layer.y, layer.paint)
                            if (layer.rotation != 0f) canvas.restore()
                        }
                    }
                } else {
                    if (overlayText != null && overlayBoxRect != null) {
                        val textRot = scene.textOverlayRotation
                        if (textRot != 0f) {
                            canvas.save()
                            canvas.rotate(textRot, overlayBoxRect.centerX(), overlayBoxRect.centerY())
                        }
                        canvas.drawRoundRect(overlayBoxRect, 8f * scaleFactor, 8f * scaleFactor, backgroundBoxPaint)
                        canvas.drawText(overlayText.uppercase(), overlayTextX, overlayTextY, overlayPaint)
                        if (textRot != 0f) canvas.restore()
                    }
                    if (stickerText != null && stickerPaint != null) {
                        val stRot = scene.stickerRotation
                        if (stRot != 0f) {
                            canvas.save()
                            canvas.rotate(stRot, stickerX, stickerY)
                        }
                        canvas.drawText(stickerText, stickerX, stickerY, stickerPaint)
                        if (stRot != 0f) canvas.restore()
                    }
                }

                if (preparedSubtitleLines.isNotEmpty() && subtitleBoxRect != null) {
                    if (subtitleDrawBox) {
                        backgroundBoxPaint.color = subtitleBgColor
                        canvas.drawRoundRect(subtitleBoxRect, 12f * scaleFactor, 12f * scaleFactor, backgroundBoxPaint)
                    }
                    if (isMultiColorSubtitle) {
                        precomputedFillPaint.textAlign = Paint.Align.LEFT
                        precomputedStrokePaint?.textAlign = Paint.Align.LEFT
                        val spaceWidth = (textPaint.measureText(" ") * 1.35f).coerceAtLeast(12f * scaleFactor)
                        for (pLine in preparedSubtitleLines) {
                            val words = pLine.words ?: continue
                            var curX = pLine.startX
                            for (pw in words) {
                                precomputedFillPaint.color = pw.color
                                if (precomputedStrokePaint != null) {
                                    canvas.drawText(pw.text, curX, pLine.lineY, precomputedStrokePaint)
                                }
                                canvas.drawText(pw.text, curX, pLine.lineY, precomputedFillPaint)
                                curX += pw.width + spaceWidth
                            }
                        }
                    } else {
                        precomputedFillPaint.textAlign = Paint.Align.CENTER
                        precomputedStrokePaint?.textAlign = Paint.Align.CENTER
                        for (pLine in preparedSubtitleLines) {
                            if (precomputedStrokePaint != null) {
                                canvas.drawText(pLine.lineText, pLine.startX, pLine.lineY, precomputedStrokePaint)
                            }
                            canvas.drawText(pLine.lineText, pLine.startX, pLine.lineY, precomputedFillPaint)
                        }
                    }
                }

                if (scene.transitionType.isNotBlank() && !scene.transitionType.equals("None", ignoreCase = true) && scene.transitionDurationMs > 0L) {
                    Media3TransitionEngine.drawTransition(
                        canvas = canvas,
                        width = width,
                        height = height,
                        frameIndex = frame,
                        totalFrames = sceneFramesCount,
                        transitionType = scene.transitionType,
                        transitionDurationMs = scene.transitionDurationMs,
                        fps = FRAME_RATE
                    )
                }

                if (precomputedVigPaint != null) {
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), precomputedVigPaint)
                }

                renderWatermarkOnCanvas(canvas, width, height, scaleFactor, watermarkConfig)

                if (session.useHardwareSurface && session.windowSurface != null && session.glBlitter != null) {
                    if (isCancelled() || Thread.currentThread().isInterrupted) return false
                    session.glBlitter!!.blit(session.renderBitmap!!, session.totalFramesInput == 0)
                    session.windowSurface!!.setPresentationTime(session.presentationTimeUs * 1000L)
                    session.windowSurface!!.swapBuffers()
                    session.presentationTimeUs += session.frameDurationUs
                    session.totalFramesInput++

                    drainEncoder(
                        encoder = enc,
                        muxer = session.muxer,
                        bufferInfo = session.bufferInfo,
                        timeoutUs = 0L,
                        isMuxerStarted = { session.muxerStarted },
                        getTrackIndex = { session.trackIndex },
                        onSampleWritten = { session.videoSamplesWritten++ }
                    ) { index ->
                        session.trackIndex = index
                        session.muxerStarted = true
                    }
                } else {
                    var inputBufIndex = -1
                    var attempts = 0
                    while (inputBufIndex < 0 && attempts < 100) {
                        if (isCancelled() || Thread.currentThread().isInterrupted) return false
                        attempts++
                        inputBufIndex = enc.dequeueInputBuffer(5000L)
                        if (inputBufIndex >= 0) {
                            if (session.totalFramesInput == 0) {
                                val params = android.os.Bundle().apply {
                                    putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                                }
                                try { enc.setParameters(params) } catch (_: Exception) {}
                            }
                            getNV21Optimized(width, height, session.renderBitmap!!, session.argbBuffer, session.yuvBuffer, session.chosenColorFormat)
                            val inputBuffer = enc.getInputBuffer(inputBufIndex)!!
                            inputBuffer.clear()
                            val bytesToPut = Math.min(session.yuvBuffer.size, inputBuffer.remaining())
                            inputBuffer.put(session.yuvBuffer, 0, bytesToPut)
                            inputBuffer.position(0)
                            enc.queueInputBuffer(inputBufIndex, 0, bytesToPut, session.presentationTimeUs, 0)
                            session.presentationTimeUs += session.frameDurationUs
                            session.totalFramesInput++
                        } else {
                            drainEncoder(
                                encoder = enc,
                                muxer = session.muxer,
                                bufferInfo = session.bufferInfo,
                                timeoutUs = 10000L,
                                isMuxerStarted = { session.muxerStarted },
                                getTrackIndex = { session.trackIndex },
                                onSampleWritten = { session.videoSamplesWritten++ }
                            ) { index ->
                                session.trackIndex = index
                                session.muxerStarted = true
                            }
                            try { Thread.sleep(3) } catch (_: Throwable) {}
                        }
                    }

                    drainEncoder(
                        encoder = enc,
                        muxer = session.muxer,
                        bufferInfo = session.bufferInfo,
                        timeoutUs = 0L,
                        isMuxerStarted = { session.muxerStarted },
                        getTrackIndex = { session.trackIndex },
                        onSampleWritten = { session.videoSamplesWritten++ }
                    ) { index ->
                        session.trackIndex = index
                        session.muxerStarted = true
                    }
                }

                if (session.totalFramesInput % 8 == 0) {
                    Thread.yield()
                }
                onFrameRendered(frame)
            }
            return true
        } finally {
            if (!lastFrameOwnedBySequential) {
                try {
                    lastValidVideoFrame?.let { if (!it.isRecycled) it.recycle() }
                } catch (_: Exception) {}
            }
            lastValidVideoFrame = null
            try { sequentialDecoder?.release() } catch (_: Exception) {}
            try { retriever?.release() } catch (_: Exception) {}
            try {
                currentSceneBmp?.let { b -> if (!b.isRecycled) b.recycle() }
                currentSceneBmp = null
            } catch (_: Throwable) {}
        }
    }

    private fun compileSceneSegmentToMp4(
        context: Context,
        scene: Scene,
        sceneIndex: Int,
        width: Int,
        height: Int,
        sceneFramesCount: Int,
        outputFile: File,
        isEnhanceVideo: Boolean,
        watermarkConfig: WatermarkConfig?,
        subtitlesEnabled: Boolean,
        isCancelled: () -> Boolean
    ): Boolean {
        if (isCancelled() || Thread.currentThread().isInterrupted) return false
        val session = VideoEncoderSession(width, height, isEnhanceVideo)
        return try {
            val (imgSource, tempVid) = resolveSceneMediaSources(context, scene, sceneIndex, isCancelled)
            if (isCancelled() || Thread.currentThread().isInterrupted) return false
            session.setup(outputFile)
            val rendered = renderSceneFramesToSession(
                context = context,
                session = session,
                scene = scene,
                sceneIndex = sceneIndex,
                imgSource = imgSource,
                tempVid = tempVid,
                sceneFramesCount = sceneFramesCount,
                watermarkConfig = watermarkConfig,
                subtitlesEnabled = subtitlesEnabled,
                isCancelled = isCancelled
            )
            if (!rendered || isCancelled() || Thread.currentThread().isInterrupted) return false
            session.finalizeStream(isCancelled)
        } catch (t: Throwable) {
            Log.e(TAG, "compileSceneSegmentToMp4 failed for scene ${sceneIndex + 1}: ${t.message}", t)
            false
        } finally {
            session.release()
        }
    }

    private fun compileSilentVideo(
        context: Context,
        scenes: List<Scene>,
        timings: SceneTimings,
        width: Int,
        height: Int,
        outputFile: File,
        isEnhanceVideo: Boolean = false,
        watermarkConfig: WatermarkConfig? = null,
        subtitlesEnabled: Boolean = true,
        isCancelled: () -> Boolean = { false },
        onProgress: (Float) -> Unit
    ): Boolean {
        val tempVideoFiles = ArrayList<File?>()
        val sceneImageSources = ArrayList<String?>()
        val session = VideoEncoderSession(width, height, isEnhanceVideo)

        try {
            if (isCancelled() || Thread.currentThread().isInterrupted) return false

            val threadPoolSize = 4.coerceAtMost(scenes.size.coerceAtLeast(1))
            val executor = java.util.concurrent.Executors.newFixedThreadPool(threadPoolSize)
            try {
                val futures = scenes.indices.map { i ->
                    executor.submit(java.util.concurrent.Callable {
                        resolveSceneMediaSources(context, scenes[i], i, isCancelled)
                    })
                }
                for (res in futures.map { it.get() }) {
                    sceneImageSources.add(res.first)
                    tempVideoFiles.add(res.second)
                }
            } finally {
                executor.shutdownNow()
            }
            if (isCancelled() || Thread.currentThread().isInterrupted) return false

            session.setup(outputFile)
            val totalFramesAcrossAllScenes = timings.totalFrames.coerceAtLeast(1)
            var cumulativeFramesBeforeScene = 0
            var lastCompilerProgressMs = 0L

            for (i in scenes.indices) {
                if (isCancelled() || Thread.currentThread().isInterrupted) return false
                val scene = scenes[i]
                val sceneFramesCount = timings.sceneFramesCounts.getOrElse(i) { (scene.durationSeconds * FRAME_RATE).coerceAtLeast(1) }

                val ok = renderSceneFramesToSession(
                    context = context,
                    session = session,
                    scene = scene,
                    sceneIndex = i,
                    imgSource = sceneImageSources.getOrNull(i),
                    tempVid = tempVideoFiles.getOrNull(i),
                    sceneFramesCount = sceneFramesCount,
                    watermarkConfig = watermarkConfig,
                    subtitlesEnabled = subtitlesEnabled,
                    isCancelled = isCancelled
                ) { frame ->
                    val currentGlobalFrame = (cumulativeFramesBeforeScene + frame + 1).coerceAtLeast(1)
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastCompilerProgressMs >= 120L || currentGlobalFrame >= totalFramesAcrossAllScenes) {
                        lastCompilerProgressMs = nowMs
                        onProgress((currentGlobalFrame.toFloat() / totalFramesAcrossAllScenes).coerceIn(0f, 1f))
                    }
                }
                if (!ok) return false
                cumulativeFramesBeforeScene += sceneFramesCount
                lastCompilerProgressMs = System.currentTimeMillis()
                onProgress((cumulativeFramesBeforeScene.toFloat() / totalFramesAcrossAllScenes).coerceIn(0f, 1f))
            }

            return session.finalizeStream(isCancelled)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed compiling silent video file", t)
            return false
        } finally {
            session.release()
        }
    }

    private fun drainEncoder(
        encoder: MediaCodec,
        muxer: MediaMuxer?,
        bufferInfo: MediaCodec.BufferInfo,
        timeoutUs: Long = 2500L,
        isMuxerStarted: () -> Boolean,
        getTrackIndex: () -> Int,
        onSampleWritten: () -> Unit = {},
        onFormatChanged: (Int) -> Unit
    ): Int {
        var eosStatus = 0
        while (true) {
            val encoderStatus = encoder.dequeueOutputBuffer(bufferInfo, timeoutUs)
            if (encoderStatus == MediaCodec.INFO_TRY_AGAIN_LATER) {
                break
            } else if (encoderStatus == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val newFormat = encoder.outputFormat
                if (muxer != null && !isMuxerStarted()) {
                    val videoTrack = muxer.addTrack(newFormat)
                    muxer.start()
                    onFormatChanged(videoTrack)
                }
            } else if (encoderStatus >= 0) {
                val encodedData = encoder.getOutputBuffer(encoderStatus)!!
                val originalFlags = bufferInfo.flags
                if ((originalFlags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                    bufferInfo.size = 0
                }

                if (bufferInfo.size > 0 && muxer != null && isMuxerStarted()) {
                    encodedData.position(bufferInfo.offset)
                    encodedData.limit(bufferInfo.offset + bufferInfo.size)
                    val writeInfo = MediaCodec.BufferInfo().apply {
                        set(
                            bufferInfo.offset,
                            bufferInfo.size,
                            bufferInfo.presentationTimeUs,
                            originalFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                        )
                    }
                    val trkIdx = getTrackIndex()
                    val targetTrack = if (trkIdx >= 0) trkIdx else 0
                    muxer.writeSampleData(targetTrack, encodedData, writeInfo)
                    onSampleWritten()
                }

                encoder.releaseOutputBuffer(encoderStatus, false)

                if ((originalFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    eosStatus = 1
                    break
                }
            }
        }
        return eosStatus
    }

    private fun splitTextToLines(text: String, paint: Paint, maxWidth: Float, maxWordsPerLine: Int = 6): List<String> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val lines = ArrayList<String>()
        var currentLine = StringBuilder()
        var currentWordCount = 0

        for (word in words) {
            val testLine = if (currentLine.isEmpty()) word else "${currentLine} $word"
            val width = paint.measureText(testLine)
            if ((width > maxWidth || currentWordCount >= maxWordsPerLine) && currentLine.isNotEmpty()) {
                lines.add(currentLine.toString())
                currentLine = StringBuilder(word)
                currentWordCount = 1
            } else {
                currentLine.append(if (currentLine.isEmpty()) word else " $word")
                currentWordCount++
            }
        }
        if (currentLine.isNotEmpty()) {
            lines.add(currentLine.toString())
        }
        return lines
    }

    private class PreparedSubtitleWord(val text: String, val color: Int, val width: Float)
    private class PreparedSubtitleLine(
        val lineText: String,
        val lineY: Float,
        val words: List<PreparedSubtitleWord>?,
        val totalLineWidth: Float,
        val startX: Float
    )
    private class PreparedCanvasLayer(
        val type: String,
        val content: String,
        val x: Float,
        val y: Float,
        val rotation: Float,
        val paint: Paint,
        val boxRect: RectF?
    )

    private fun selectColorFormat(encoder: android.media.MediaCodec, mimeType: String): Int {
        try {
            val codecInfo = encoder.codecInfo
            val capabilities = codecInfo.getCapabilitiesForType(mimeType)
            for (colorFormat in capabilities.colorFormats) {
                if (colorFormat == android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar) {
                    return colorFormat
                }
            }
            for (colorFormat in capabilities.colorFormats) {
                if (colorFormat == android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) {
                    return colorFormat
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error selecting color format", e)
        }
        return android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
    }

    private fun encodeYUV420Planar(yuv420p: ByteArray, argb: IntArray, width: Int, height: Int) {
        val frameSize = width * height
        val numThreads = 4
        if (height >= 128) {
            val futures = ArrayList<java.util.concurrent.Future<*>>(numThreads)
            val chunkRows = (height / numThreads / 2) * 2 // ensure even chunk size
            for (t in 0 until numThreads) {
                val startRow = t * chunkRows
                val endRow = if (t == numThreads - 1) height else (t + 1) * chunkRows
                futures.add(yuvThreadPool.submit {
                    for (j in startRow until endRow step 2) {
                        val row1Offset = j * width
                        val row2Offset = row1Offset + width
                        var uIndex = frameSize + (j / 2) * (width / 2)
                        var vIndex = frameSize + (frameSize ushr 2) + (j / 2) * (width / 2)
                        for (i in 0 until width step 2) {
                            val rgb1 = argb[row1Offset + i]
                            val r1 = (rgb1 ushr 16) and 0xff
                            val g1 = (rgb1 ushr 8) and 0xff
                            val b1 = rgb1 and 0xff
                            yuv420p[row1Offset + i] = ((TABLE_Y_R[r1] + TABLE_Y_G[g1] + TABLE_Y_B[b1]) ushr 8).toByte()
                            yuv420p[uIndex++] = ((TABLE_U_R[r1] + TABLE_U_G[g1] + TABLE_U_B[b1]) ushr 8).toByte()
                            yuv420p[vIndex++] = ((TABLE_V_R[r1] + TABLE_V_G[g1] + TABLE_V_B[b1]) ushr 8).toByte()

                            val rgb2 = argb[row1Offset + i + 1]
                            val r2 = (rgb2 ushr 16) and 0xff
                            val g2 = (rgb2 ushr 8) and 0xff
                            val b2 = rgb2 and 0xff
                            yuv420p[row1Offset + i + 1] = ((TABLE_Y_R[r2] + TABLE_Y_G[g2] + TABLE_Y_B[b2]) ushr 8).toByte()

                            val rgb3 = argb[row2Offset + i]
                            val r3 = (rgb3 ushr 16) and 0xff
                            val g3 = (rgb3 ushr 8) and 0xff
                            val b3 = rgb3 and 0xff
                            yuv420p[row2Offset + i] = ((TABLE_Y_R[r3] + TABLE_Y_G[g3] + TABLE_Y_B[b3]) ushr 8).toByte()

                            val rgb4 = argb[row2Offset + i + 1]
                            val r4 = (rgb4 ushr 16) and 0xff
                            val g4 = (rgb4 ushr 8) and 0xff
                            val b4 = rgb4 and 0xff
                            yuv420p[row2Offset + i + 1] = ((TABLE_Y_R[r4] + TABLE_Y_G[g4] + TABLE_Y_B[b4]) ushr 8).toByte()
                        }
                    }
                })
            }
            try {
                for (f in futures) {
                    f.get()
                }
                return
            } catch (e: Exception) {
                Log.w(TAG, "Parallel YUV planar encoding fallback", e)
            }
        }

        // Single-threaded fallback
        for (j in 0 until height step 2) {
            val row1Offset = j * width
            val row2Offset = row1Offset + width
            var uIndex = frameSize + (j / 2) * (width / 2)
            var vIndex = frameSize + (frameSize ushr 2) + (j / 2) * (width / 2)
            for (i in 0 until width step 2) {
                val rgb1 = argb[row1Offset + i]
                val r1 = (rgb1 ushr 16) and 0xff
                val g1 = (rgb1 ushr 8) and 0xff
                val b1 = rgb1 and 0xff
                yuv420p[row1Offset + i] = ((TABLE_Y_R[r1] + TABLE_Y_G[g1] + TABLE_Y_B[b1]) ushr 8).toByte()
                yuv420p[uIndex++] = ((TABLE_U_R[r1] + TABLE_U_G[g1] + TABLE_U_B[b1]) ushr 8).toByte()
                yuv420p[vIndex++] = ((TABLE_V_R[r1] + TABLE_V_G[g1] + TABLE_V_B[b1]) ushr 8).toByte()

                val rgb2 = argb[row1Offset + i + 1]
                val r2 = (rgb2 ushr 16) and 0xff
                val g2 = (rgb2 ushr 8) and 0xff
                val b2 = rgb2 and 0xff
                yuv420p[row1Offset + i + 1] = ((TABLE_Y_R[r2] + TABLE_Y_G[g2] + TABLE_Y_B[b2]) ushr 8).toByte()

                val rgb3 = argb[row2Offset + i]
                val r3 = (rgb3 ushr 16) and 0xff
                val g3 = (rgb3 ushr 8) and 0xff
                val b3 = rgb3 and 0xff
                yuv420p[row2Offset + i] = ((TABLE_Y_R[r3] + TABLE_Y_G[g3] + TABLE_Y_B[b3]) ushr 8).toByte()

                val rgb4 = argb[row2Offset + i + 1]
                val r4 = (rgb4 ushr 16) and 0xff
                val g4 = (rgb4 ushr 8) and 0xff
                val b4 = rgb4 and 0xff
                yuv420p[row2Offset + i + 1] = ((TABLE_Y_R[r4] + TABLE_Y_G[g4] + TABLE_Y_B[b4]) ushr 8).toByte()
            }
        }
    }

    private fun getNV21Optimized(
        inputWidth: Int,
        inputHeight: Int,
        bitmap: Bitmap,
        argb: IntArray,
        yuv: ByteArray,
        colorFormat: Int
    ) {
        bitmap.getPixels(argb, 0, inputWidth, 0, 0, inputWidth, inputHeight)
        if (colorFormat == android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar) {
            encodeYUV420Planar(yuv, argb, inputWidth, inputHeight)
        } else {
            encodeYUV420SP(yuv, argb, inputWidth, inputHeight)
        }
    }

    private fun getNV21(inputWidth: Int, inputHeight: Int, bitmap: Bitmap): ByteArray {
        val argb = IntArray(inputWidth * inputHeight)
        bitmap.getPixels(argb, 0, inputWidth, 0, 0, inputWidth, inputHeight)

        val yuv = ByteArray(inputWidth * inputHeight * 3 / 2)
        encodeYUV420SP(yuv, argb, inputWidth, inputHeight)
        return yuv
    }

    private fun encodeYUV420SP(yuv420sp: ByteArray, argb: IntArray, width: Int, height: Int) {
        val frameSize = width * height
        val numThreads = 4
        if (height >= 128) {
            val futures = ArrayList<java.util.concurrent.Future<*>>(numThreads)
            val chunkRows = (height / numThreads / 2) * 2 // ensure even chunk size
            for (t in 0 until numThreads) {
                val startRow = t * chunkRows
                val endRow = if (t == numThreads - 1) height else (t + 1) * chunkRows
                futures.add(yuvThreadPool.submit {
                    for (j in startRow until endRow step 2) {
                        val row1Offset = j * width
                        val row2Offset = row1Offset + width
                        var uvIndex = frameSize + (j / 2) * width
                        for (i in 0 until width step 2) {
                            val rgb1 = argb[row1Offset + i]
                            val r1 = (rgb1 ushr 16) and 0xff
                            val g1 = (rgb1 ushr 8) and 0xff
                            val b1 = rgb1 and 0xff
                            yuv420sp[row1Offset + i] = ((TABLE_Y_R[r1] + TABLE_Y_G[g1] + TABLE_Y_B[b1]) ushr 8).toByte()
                            yuv420sp[uvIndex++] = ((TABLE_U_R[r1] + TABLE_U_G[g1] + TABLE_U_B[b1]) ushr 8).toByte()
                            yuv420sp[uvIndex++] = ((TABLE_V_R[r1] + TABLE_V_G[g1] + TABLE_V_B[b1]) ushr 8).toByte()

                            val rgb2 = argb[row1Offset + i + 1]
                            val r2 = (rgb2 ushr 16) and 0xff
                            val g2 = (rgb2 ushr 8) and 0xff
                            val b2 = rgb2 and 0xff
                            yuv420sp[row1Offset + i + 1] = ((TABLE_Y_R[r2] + TABLE_Y_G[g2] + TABLE_Y_B[b2]) ushr 8).toByte()

                            val rgb3 = argb[row2Offset + i]
                            val r3 = (rgb3 ushr 16) and 0xff
                            val g3 = (rgb3 ushr 8) and 0xff
                            val b3 = rgb3 and 0xff
                            yuv420sp[row2Offset + i] = ((TABLE_Y_R[r3] + TABLE_Y_G[g3] + TABLE_Y_B[b3]) ushr 8).toByte()

                            val rgb4 = argb[row2Offset + i + 1]
                            val r4 = (rgb4 ushr 16) and 0xff
                            val g4 = (rgb4 ushr 8) and 0xff
                            val b4 = rgb4 and 0xff
                            yuv420sp[row2Offset + i + 1] = ((TABLE_Y_R[r4] + TABLE_Y_G[g4] + TABLE_Y_B[b4]) ushr 8).toByte()
                        }
                    }
                })
            }
            try {
                for (f in futures) {
                    f.get()
                }
                return
            } catch (e: Exception) {
                Log.w(TAG, "Parallel YUV SP encoding fallback", e)
            }
        }

        // Single-threaded fallback
        for (j in 0 until height step 2) {
            val row1Offset = j * width
            val row2Offset = row1Offset + width
            var uvIndex = frameSize + (j / 2) * width
            for (i in 0 until width step 2) {
                val rgb1 = argb[row1Offset + i]
                val r1 = (rgb1 ushr 16) and 0xff
                val g1 = (rgb1 ushr 8) and 0xff
                val b1 = rgb1 and 0xff
                yuv420sp[row1Offset + i] = ((TABLE_Y_R[r1] + TABLE_Y_G[g1] + TABLE_Y_B[b1]) ushr 8).toByte()
                yuv420sp[uvIndex++] = ((TABLE_U_R[r1] + TABLE_U_G[g1] + TABLE_U_B[b1]) ushr 8).toByte()
                yuv420sp[uvIndex++] = ((TABLE_V_R[r1] + TABLE_V_G[g1] + TABLE_V_B[b1]) ushr 8).toByte()

                val rgb2 = argb[row1Offset + i + 1]
                val r2 = (rgb2 ushr 16) and 0xff
                val g2 = (rgb2 ushr 8) and 0xff
                val b2 = rgb2 and 0xff
                yuv420sp[row1Offset + i + 1] = ((TABLE_Y_R[r2] + TABLE_Y_G[g2] + TABLE_Y_B[b2]) ushr 8).toByte()

                val rgb3 = argb[row2Offset + i]
                val r3 = (rgb3 ushr 16) and 0xff
                val g3 = (rgb3 ushr 8) and 0xff
                val b3 = rgb3 and 0xff
                yuv420sp[row2Offset + i] = ((TABLE_Y_R[r3] + TABLE_Y_G[g3] + TABLE_Y_B[b3]) ushr 8).toByte()

                val rgb4 = argb[row2Offset + i + 1]
                val r4 = (rgb4 ushr 16) and 0xff
                val g4 = (rgb4 ushr 8) and 0xff
                val b4 = rgb4 and 0xff
                yuv420sp[row2Offset + i + 1] = ((TABLE_Y_R[r4] + TABLE_Y_G[g4] + TABLE_Y_B[b4]) ushr 8).toByte()
            }
        }
    }

    private fun getCacheFileForUrl(context: Context, url: String, extension: String): File {
        val permDir = context.getExternalFilesDir("YashoraLocalMedia") ?: File(context.filesDir, "YashoraLocalMedia")
        if (!permDir.exists()) {
            permDir.mkdirs()
        }
        val hexString = try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val hash = digest.digest(url.toByteArray(Charsets.UTF_8))
            hash.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            url.hashCode().toString()
        }
        return File(permDir, "media_$hexString.$extension")
    }

    private fun downloadFile(context: Context, urlStr: String, destFile: File): Boolean {
        if (urlStr.startsWith("content://") || urlStr.startsWith("file://") || urlStr.startsWith("/")) {
            try {
                if (urlStr.startsWith("/")) {
                    val file = File(urlStr)
                    if (file.exists()) {
                        file.inputStream().use { input ->
                            java.io.FileOutputStream(destFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                        return true
                    }
                } else {
                    val uri = android.net.Uri.parse(urlStr)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        java.io.FileOutputStream(destFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                    return true
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to copy local path to temp file: $urlStr", e)
                return false
            }
        }
        try {
            val url = java.net.URL(urlStr)
            val connection = url.openConnection() as java.net.HttpURLConnection
            connection.connectTimeout = 30000
            connection.readTimeout = 30000
            val ua = when {
                urlStr.contains("nekos.best", ignoreCase = true) ->
                    "YashoraReelGenerator (Ritvyom@gmail.com)"
                urlStr.contains("wikimedia.org", ignoreCase = true) || urlStr.contains("wikipedia.org", ignoreCase = true) ->
                    "YashoraReelGenerator/2.0 (https://ai.studio; yashoratechnologies@gmail.com) Android/14 OkHttp/4.12"
                else ->
                    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
            }
            connection.setRequestProperty("User-Agent", ua)
            connection.inputStream.use { input ->
                java.io.FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to download media file: $urlStr", e)
            return false
        }
    }

    fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }

    fun decodeSampledBitmapFromFile(path: String, reqWidth: Int = 1080, reqHeight: Int = 1920): Bitmap? {
        return try {
            val file = File(path)
            if (!file.exists() || file.length() == 0L) return null
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(path, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null

            val sampleSize = calculateInSampleSize(options, reqWidth, reqHeight)
            val decodeOptions = BitmapFactory.Options().apply {
                inJustDecodeBounds = false
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(path, decodeOptions)
        } catch (t: Throwable) {
            Log.e(TAG, "decodeSampledBitmapFromFile failed for $path", t)
            null
        }
    }

    private fun downloadBitmap(context: Context, urlStr: String, targetWidth: Int = 1080, targetHeight: Int = 1920): Bitmap? {
        if (urlStr.startsWith("content://") || urlStr.startsWith("file://") || urlStr.startsWith("/")) {
            try {
                if (urlStr.startsWith("/")) {
                    return decodeSampledBitmapFromFile(urlStr, targetWidth, targetHeight)
                } else if (urlStr.startsWith("file://")) {
                    return decodeSampledBitmapFromFile(urlStr.removePrefix("file://"), targetWidth, targetHeight)
                } else {
                    val uri = android.net.Uri.parse(urlStr)
                    val tempFile = File(context.cacheDir, "temp_uri_${System.currentTimeMillis()}.tmp")
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        java.io.FileOutputStream(tempFile).use { output ->
                            stream.copyTo(output)
                        }
                    }
                    val bmp = decodeSampledBitmapFromFile(tempFile.absolutePath, targetWidth, targetHeight)
                    try { tempFile.delete() } catch (_: Throwable) {}
                    return bmp
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to decode local path bitmap: $urlStr", t)
                return null
            }
        }
        
        // Check local storage and disk cache first
        try {
            val localMediaFile = com.ritvyom.yashoraReelgenerator.data.repository.ProjectRepository.findExistingLocalMediaFile(context, urlStr)
            if (localMediaFile != null && localMediaFile.exists() && localMediaFile.length() > 0) {
                val localBmp = decodeSampledBitmapFromFile(localMediaFile.absolutePath, targetWidth, targetHeight)
                if (localBmp != null) {
                    Log.d(TAG, "Image found in local app storage, bypassing network download: $urlStr -> ${localMediaFile.absolutePath}")
                    return localBmp
                }
            }

            val cachedFile = getCacheFileForUrl(context, urlStr, "jpg")
            if (cachedFile.exists() && cachedFile.length() > 0) {
                val cachedBmp = decodeSampledBitmapFromFile(cachedFile.absolutePath, targetWidth, targetHeight)
                if (cachedBmp != null) {
                    Log.d(TAG, "Image found in local disk cache, bypassing network: $urlStr")
                    return cachedBmp
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to load cached bitmap: $urlStr", t)
        }

        // On cache miss, download safely to disk then decode sampled
        val tempImgFile = File(context.cacheDir, "temp_img_${System.currentTimeMillis()}.jpg")
        val parsedUrlStr = if (urlStr.startsWith("//")) "https:$urlStr" else urlStr
        val downloadSuccess = downloadFile(context, parsedUrlStr, tempImgFile)
        if (downloadSuccess && tempImgFile.exists() && tempImgFile.length() > 0) {
            val bmp = decodeSampledBitmapFromFile(tempImgFile.absolutePath, targetWidth, targetHeight)
            if (bmp != null) {
                // Save to cache
                try {
                    val cachedFile = getCacheFileForUrl(context, urlStr, "jpg")
                    tempImgFile.copyTo(cachedFile, overwrite = true)
                    Log.d(TAG, "Successfully cached newly downloaded image: $urlStr")
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed to write image to disk cache: $urlStr", t)
                }
                try { tempImgFile.delete() } catch (_: Throwable) {}
                return bmp
            }
        }
        try { tempImgFile.delete() } catch (_: Throwable) {}

        // Direct stream fallback download as last resort
        try {
            val url = java.net.URL(urlStr)
            val connection = url.openConnection() as java.net.HttpURLConnection
            connection.connectTimeout = 25000
            connection.readTimeout = 25000
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/115.0.0.0 Safari/537.36")
            val tempFile = File(context.cacheDir, "temp_stream_net_${System.currentTimeMillis()}.tmp")
            connection.inputStream.use { stream ->
                java.io.FileOutputStream(tempFile).use { output ->
                    stream.copyTo(output)
                }
            }
            val bmp = decodeSampledBitmapFromFile(tempFile.absolutePath, targetWidth, targetHeight)
            try { tempFile.delete() } catch (_: Throwable) {}
            return bmp
        } catch (t: Throwable) {
            Log.e(TAG, "Failed downloading bitmap from url: $urlStr", t)
            return null
        }
    }

    private fun createProceduralFallbackBitmap(width: Int, height: Int, sceneIndex: Int): Bitmap {
        val w = width.coerceAtLeast(720)
        val h = height.coerceAtLeast(1280)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        val colors = when (sceneIndex % 5) {
            0 -> intArrayOf(Color.parseColor("#1e1b4b"), Color.parseColor("#312e81"), Color.parseColor("#4338ca"))
            1 -> intArrayOf(Color.parseColor("#0f172a"), Color.parseColor("#1e293b"), Color.parseColor("#334155"))
            2 -> intArrayOf(Color.parseColor("#14532d"), Color.parseColor("#15803d"), Color.parseColor("#22c55e"))
            3 -> intArrayOf(Color.parseColor("#7c2d12"), Color.parseColor("#c2410c"), Color.parseColor("#f97316"))
            else -> intArrayOf(Color.parseColor("#581c87"), Color.parseColor("#7e22ce"), Color.parseColor("#a855f7"))
        }

        val shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), colors, null, Shader.TileMode.CLAMP)
        paint.shader = shader
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)

        paint.shader = null
        paint.color = Color.WHITE
        paint.alpha = 20
        canvas.drawCircle(w * 0.5f, h * 0.4f, w * 0.35f, paint)

        return bitmap
    }

    // Custom real-time linear interpolation audio resampler to standardize sample rates & channels
    private fun resamplePcm(
        srcBytes: ByteArray,
        srcSampleRate: Int,
        destSampleRate: Int,
        srcChannels: Int,
        destChannels: Int
    ): ByteArray {
        val safeSrcChannels = srcChannels.coerceAtLeast(1)
        val safeDestChannels = destChannels.coerceAtLeast(1)

        if (srcSampleRate == destSampleRate && safeSrcChannels == safeDestChannels) {
            return srcBytes
        }
        
        try {
            // Convert srcBytes to ShortArray (little-endian)
            val srcShortsSize = srcBytes.size / 2
            val srcShorts = ShortArray(srcShortsSize)
            for (i in 0 until srcShortsSize) {
                val low = srcBytes[i * 2].toInt() and 0xFF
                val high = srcBytes[i * 2 + 1].toInt()
                srcShorts[i] = ((high shl 8) or low).toShort()
            }
            
            // Total input frames
            val inputFrameCount = srcShortsSize / safeSrcChannels
            if (inputFrameCount <= 0) return srcBytes

            // 1. Separate input channels
            val inputChannelsData = Array(safeSrcChannels) { ShortArray(inputFrameCount) }
            for (frame in 0 until inputFrameCount) {
                for (ch in 0 until safeSrcChannels) {
                    val idx = frame * safeSrcChannels + ch
                    if (idx < srcShortsSize) {
                        inputChannelsData[ch][frame] = srcShorts[idx]
                    }
                }
            }

            // 2. Resample each channel
            val scale = srcSampleRate.toDouble() / destSampleRate.toDouble()
            val outputFrameCount = (inputFrameCount / scale).toInt().coerceAtLeast(1)
            val resampledChannelsData = Array(safeSrcChannels) { ShortArray(outputFrameCount) }

            if (srcSampleRate == destSampleRate) {
                for (ch in 0 until safeSrcChannels) {
                    System.arraycopy(inputChannelsData[ch], 0, resampledChannelsData[ch], 0, outputFrameCount.coerceAtMost(inputFrameCount))
                }
            } else {
                for (ch in 0 until safeSrcChannels) {
                    val srcChData = inputChannelsData[ch]
                    val destChData = resampledChannelsData[ch]
                    for (i in 0 until outputFrameCount) {
                        val srcIndexFloat = i * scale
                        val srcIndex = srcIndexFloat.toInt()
                        val nextIndex = (srcIndex + 1).coerceAtMost(inputFrameCount - 1)
                        val t = (srcIndexFloat - srcIndex).toFloat()
                        
                        val val1 = srcChData[srcIndex].toInt()
                        val val2 = srcChData[nextIndex].toInt()
                        destChData[i] = (val1 + t * (val2 - val1)).toInt().toShort()
                    }
                }
            }

            // 3. Map resampled channels to destination channels
            val finalShortsSize = outputFrameCount * safeDestChannels
            val finalShorts = ShortArray(finalShortsSize)

            for (frame in 0 until outputFrameCount) {
                for (ch in 0 until safeDestChannels) {
                    val outSample: Short = when {
                        // If source channel exists, use it
                        ch < safeSrcChannels -> resampledChannelsData[ch][frame]
                        // Otherwise, fallback: duplicate first channel
                        safeSrcChannels > 0 -> resampledChannelsData[0][frame]
                        else -> 0
                    }
                    val idx = frame * safeDestChannels + ch
                    if (idx < finalShortsSize) {
                        finalShorts[idx] = outSample
                    }
                }
            }

            // Convert ShortArray back to ByteArray (little-endian)
            val destBytes = ByteArray(finalShorts.size * 2)
            for (i in finalShorts.indices) {
                val value = finalShorts[i].toInt()
                destBytes[i * 2] = (value and 0xFF).toByte()
                destBytes[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
            }
            
            return destBytes
        } catch (e: Exception) {
            Log.e(TAG, "Resampling PCM failed, returning un-resampled source bytes as fallback", e)
            return srcBytes
        }
    }

    /**
     * Decodes the audio track from a video or audio file (MP4, MKV, MOV, M4A, etc.) into linear PCM bytes.
     * Resamples the decoded audio to standard 44.1kHz stereo PCM so it cleanly mixes with the project timeline.
     */
    fun decodeAudioTrackToPcm(
        context: Context,
        mediaPath: String,
        targetSampleRate: Int = 44100,
        targetChannels: Int = 2,
        maxDurationMs: Long = 60000L,
        isCancelled: () -> Boolean = { false }
    ): ByteArray? {
        if (isCancelled() || Thread.currentThread().isInterrupted) return null
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            if (mediaPath.startsWith("content://")) {
                extractor.setDataSource(context, android.net.Uri.parse(mediaPath), null)
            } else if (mediaPath.startsWith("http://") || mediaPath.startsWith("https://")) {
                val cachedFile = getCacheFileForUrl(context, mediaPath, "mp4")
                if (cachedFile.exists() && cachedFile.length() > 0) {
                    extractor.setDataSource(cachedFile.absolutePath)
                } else {
                    extractor.setDataSource(mediaPath)
                }
            } else {
                val file = File(mediaPath)
                if (file.exists()) {
                    extractor.setDataSource(file.absolutePath)
                } else {
                    val found = com.ritvyom.yashoraReelgenerator.data.repository.ProjectRepository.findExistingLocalMediaFile(context, mediaPath)
                    if (found != null && found.exists()) {
                        extractor.setDataSource(found.absolutePath)
                    } else {
                        Log.w(TAG, "Audio extraction media file not found: $mediaPath")
                        return null
                    }
                }
            }

            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = format
                    break
                }
            }

            if (audioTrackIndex < 0 || audioFormat == null) {
                Log.d(TAG, "No audio track found in media file: $mediaPath")
                return null
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = audioFormat.getString(MediaFormat.KEY_MIME)!!
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val srcSampleRate = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44100
            val srcChannels = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2

            val bufferInfo = MediaCodec.BufferInfo()
            var isInputEOS = false
            var isOutputEOS = false
            val timeoutUs = 5000L
            val maxUs = if (maxDurationMs > 0) maxDurationMs * 1000L else Long.MAX_VALUE

            val rawDecodedStream = java.io.ByteArrayOutputStream()
            var loopSafety = 0

            while (!isOutputEOS && loopSafety < 10000) {
                if (isCancelled() || Thread.currentThread().isInterrupted) {
                    return null
                }
                loopSafety++
                if (!isInputEOS) {
                    val inIndex = codec.dequeueInputBuffer(timeoutUs)
                    if (inIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inIndex)
                        if (inputBuffer != null) {
                            inputBuffer.clear()
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0 || (extractor.sampleTime > maxUs)) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                isInputEOS = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
                if (outIndex >= 0) {
                    val outputBuffer = codec.getOutputBuffer(outIndex)
                    if (outputBuffer != null && bufferInfo.size > 0) {
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                        val chunk = ByteArray(bufferInfo.size)
                        outputBuffer.get(chunk)
                        rawDecodedStream.write(chunk)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        isOutputEOS = true
                    }
                }
            }

            val decodedRawPcm = rawDecodedStream.toByteArray()
            if (decodedRawPcm.isEmpty()) {
                return null
            }

            return resamplePcm(
                srcBytes = decodedRawPcm,
                srcSampleRate = srcSampleRate,
                destSampleRate = targetSampleRate,
                srcChannels = srcChannels,
                destChannels = targetChannels
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed extracting audio track from $mediaPath: ${e.message}")
            return null
        } finally {
            try { codec?.stop(); codec?.release() } catch (e: Exception) {}
            try { extractor.release() } catch (e: Exception) {}
        }
    }

    private fun applyVolumeToPcm(pcm: ByteArray, volume: Float): ByteArray {
        if (volume == 1.0f) return pcm
        val clampedVol = volume.coerceIn(0f, 2.0f)
        if (clampedVol == 0f) return ByteArray(pcm.size)
        val result = ByteArray(pcm.size)
        val shorts = pcm.size / 2
        for (i in 0 until shorts) {
            val low = pcm[i * 2].toInt() and 0xFF
            val high = pcm[i * 2 + 1].toInt()
            val sample = ((high shl 8) or low).toShort().toFloat() * clampedVol
            val clampedSample = com.ritvyom.yashoraReelgenerator.engine.audio.AudioMixerEngine.softLimit(sample)
            result[i * 2] = (clampedSample.toInt() and 0xFF).toByte()
            result[i * 2 + 1] = ((clampedSample.toInt() shr 8) and 0xFF).toByte()
        }
        return result
    }

    private fun getBgMusicPcm(
        context: Context,
        category: String,
        targetSampleRate: Int,
        targetChannels: Int,
        totalLengthBytes: Int,
        isCancelled: () -> Boolean = { false }
    ): ByteArray {
        val bgBytes = ByteArray(totalLengthBytes)
        if (isCancelled() || Thread.currentThread().isInterrupted) return bgBytes
        // 1. Try to load ambient_loop from assets
        var loopBytes: ByteArray? = null
        try {
            val assetName = "sfx/ambient_loop.wav.b64"
            val input = context.assets.open(assetName)
            val b64String = input.bufferedReader().use { it.readText() }.replace(Regex("\\s+"), "")
            val decodedWavBytes = android.util.Base64.decode(b64String, android.util.Base64.DEFAULT)
            val info = WavFileInfo.readWavFileFromBytes(decodedWavBytes)
            if (info != null) {
                loopBytes = resamplePcm(
                    srcBytes = info.pcmData,
                    srcSampleRate = info.sampleRate,
                    destSampleRate = targetSampleRate,
                    srcChannels = info.channels,
                    destChannels = targetChannels
                )
            }
        } catch (e: Exception) {
            Log.e("BgMusic", "Failed loading ambient loop from assets", e)
        }

        // 2. Fallback or procedural enhancement: generate cozy synthesizer chord progression based on selected genre!
        val sampleRateDouble = targetSampleRate.toDouble()
        val totalSamples = totalLengthBytes / (targetChannels * 2)
        val shortBuffer = ShortArray(totalSamples * targetChannels)

        // Decode loop if available
        var loopShorts: ShortArray? = null
        if (loopBytes != null) {
            val size = loopBytes.size / 2
            loopShorts = ShortArray(size)
            for (i in 0 until size) {
                val low = loopBytes[i * 2].toInt() and 0xFF
                val high = loopBytes[i * 2 + 1].toInt()
                loopShorts[i] = ((high shl 8) or low).toShort()
            }
        }

        // Category-based chord progressions (frequencies in Hz)
        val chords = when (category) {
            "Emotional" -> listOf(
                listOf(261.63f, 329.63f, 392.00f, 523.25f), // C Major
                listOf(220.00f, 261.63f, 329.63f, 440.00f), // A Minor
                listOf(349.23f, 440.00f, 523.25f, 698.46f), // F Major
                listOf(293.66f, 349.23f, 440.00f, 587.33f)  // D Minor
            )
            "Cinematic" -> listOf(
                listOf(196.00f, 246.94f, 293.66f, 392.00f), // G Major
                listOf(220.00f, 261.63f, 329.63f, 440.00f), // A Minor
                listOf(174.61f, 220.00f, 261.63f, 349.23f), // F Major
                listOf(164.81f, 196.00f, 246.94f, 329.63f)  // E Minor
            )
            "Motivational", "Happy" -> listOf(
                listOf(261.63f, 329.63f, 392.00f, 523.25f), // C Major
                listOf(293.66f, 349.23f, 440.00f, 587.33f), // G Major
                listOf(220.00f, 261.63f, 329.63f, 440.00f), // A Minor
                listOf(349.23f, 440.00f, 523.25f, 698.46f)  // F Major
            )
            "Technology" -> listOf(
                listOf(110.00f, 165.00f, 220.00f, 330.00f), // A5 open
                listOf(130.81f, 196.00f, 261.63f, 392.00f), // C5 open
                listOf(146.83f, 220.00f, 293.66f, 440.00f), // D5 open
                listOf(98.00f,  146.83f, 196.00f, 293.66f)  // G5 open
            )
            "Horror" -> listOf(
                listOf(220.00f, 233.08f, 311.13f, 440.00f), // A diminished
                listOf(220.00f, 261.63f, 277.18f, 415.30f)  // Dark chromatics
            )
            else -> listOf(
                listOf(261.63f, 329.63f, 392.00f, 523.25f), // C Major
                listOf(349.23f, 440.00f, 523.25f, 698.46f)  // F Major
            )
        }

        val chordDurationSeconds = 4.0
        val chordSamples = (chordDurationSeconds * targetSampleRate).toInt()

        for (i in 0 until totalSamples) {
            if ((i and 0xFFF) == 0 && (isCancelled() || Thread.currentThread().isInterrupted)) {
                return bgBytes
            }
            val t = i.toDouble() / sampleRateDouble
            
            // Loop ambient track if available, as a beautiful acoustic backdrop!
            var ambientVal = 0.0
            if (loopShorts != null && loopShorts.isNotEmpty()) {
                val idx = if (targetChannels == 2) {
                    (i * 2) % loopShorts.size
                } else {
                    i % loopShorts.size
                }
                ambientVal = loopShorts[idx].toDouble() / Short.MAX_VALUE.toDouble()
            }

            // Procedural synth pad for warm chords
            val chordIndex = ((i / chordSamples) % chords.size)
            val activeChords = chords[chordIndex]
            
            var synthVal = 0.0
            for (freq in activeChords) {
                // Gentle sine wave with subtle LFO
                val lfo = 1.0 + 0.15 * sin(2.0 * Math.PI * 0.5 * t)
                val phase = 2.0 * Math.PI * freq * t
                synthVal += sin(phase) * lfo
            }
            synthVal = (synthVal / activeChords.size) * 0.25 // scale down to not clip

            // Multi-genre stylistic filters:
            if (category == "Horror") {
                val creepLfo = sin(2.0 * Math.PI * 6.0 * t) * 4.0
                val phase = 2.0 * Math.PI * (110.0 + creepLfo) * t
                synthVal += sin(phase) * 0.15
            }

            // Blend ambient track and synth pad
            val blendedVal = if (loopShorts != null) {
                (ambientVal * 0.5) + (synthVal * 0.5)
            } else {
                synthVal
            }

            val sampleShort = (blendedVal * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

            if (targetChannels == 2) {
                shortBuffer[i * 2] = sampleShort
                shortBuffer[i * 2 + 1] = sampleShort
            } else {
                shortBuffer[i] = sampleShort
            }
        }

        // Convert back to bytes
        for (i in shortBuffer.indices) {
            val value = shortBuffer[i].toInt()
            bgBytes[i * 2] = (value and 0xFF).toByte()
            bgBytes[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }

        return bgBytes
    }

    // Composes continuous timeline audio track synchronized to slide durations with Stereo Audio and Background Music support
    fun generateTimelineAudio(
        context: Context,
        voiceFiles: List<File?>,
        scenes: List<Scene>,
        bgMusicCategory: String,
        bgMusicVolume: Float,
        bgMusicEnabled: Boolean,
        preserveOriginalAudio: Boolean = true,
        pcmOutputFile: File,
        masterVoiceFile: File? = null,
        voiceVolume: Float = 1.0f,
        voiceEnabled: Boolean = true,
        customBgMusicPath: String? = null,
        voiceTrimStartMs: Long = 0L,
        voiceTrimDurationMs: Long = 0L,
        bgMusicTrimStartMs: Long = 0L,
        isAudioCrossfadeEnabled: Boolean = true,
        audioCrossfadeDurationMs: Int = 200,
        isCancelled: () -> Boolean = { false }
    ): Pair<Int, Boolean> {
        val sampleRate = 44100
        val channels = 2
        val bitsPerSample = 16
        val bytesPerSecond = sampleRate * channels * (bitsPerSample / 8)
        if (isCancelled() || Thread.currentThread().isInterrupted) return Pair(sampleRate, false)
 
        var fos: FileOutputStream? = null
        val tempVoicePcmFile = File(context.cacheDir, "temp_voice_raw_${System.currentTimeMillis()}.pcm")
        var tempVoiceFos: FileOutputStream? = null
        val sceneBoundaryBytes = mutableListOf<Long>()
        
        var cumulativeAudioTime = 0.0
        var cumulativeBytesTarget = 0L
  
        try {
            tempVoiceFos = FileOutputStream(tempVoicePcmFile)

            val hasPerSceneVoices = voiceFiles.any { it != null && it.exists() && it.length() > 44 }
            var masterVoiceHandled = false
            if (!hasPerSceneVoices && masterVoiceFile != null && masterVoiceFile.exists() && masterVoiceFile.length() > 44) {
                try {
                    var masterPcm: ByteArray? = null
                    val mInfo = WavFileInfo.readWavFile(masterVoiceFile)
                    if (mInfo != null && mInfo.pcmData.isNotEmpty()) {
                        masterPcm = resamplePcm(
                            srcBytes = mInfo.pcmData,
                            srcSampleRate = mInfo.sampleRate,
                            destSampleRate = sampleRate,
                            srcChannels = mInfo.channels,
                            destChannels = channels
                        )
                    } else {
                        // Resilient fallback for compressed voice formats (MP3 / AAC / M4A)
                        masterPcm = decodeAudioTrackToPcm(
                            context = context,
                            mediaPath = masterVoiceFile.absolutePath,
                            targetSampleRate = sampleRate,
                            targetChannels = channels,
                            maxDurationMs = 600000L,
                            isCancelled = isCancelled
                        )
                    }

                    if (isCancelled() || Thread.currentThread().isInterrupted) return Pair(sampleRate, false)

                    if (masterPcm != null && masterPcm.isNotEmpty()) {
                        tempVoiceFos.write(masterPcm)
                        // Add only a small 150ms room-tone pad so last syllable isn't abruptly cut, avoiding frozen dead time
                        val naturalTailBytes = (bytesPerSecond * 0.15).toInt()
                        tempVoiceFos.write(ByteArray(naturalTailBytes))
                        masterVoiceHandled = true
                        Log.d(TAG, "generateTimelineAudio: Master Voice track loaded successfully (${masterPcm.size} bytes)")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "generateTimelineAudio: Error reading masterVoiceFile, falling back to per-scene loop", e)
                }
            }

            if (!masterVoiceHandled) {
                for (i in scenes.indices) {
                if (isCancelled() || Thread.currentThread().isInterrupted) return Pair(sampleRate, false)
                val scene = scenes[i]
                val f = voiceFiles.getOrNull(i)
                
                var pcmData: ByteArray? = null
                if (f != null && f.exists() && f.length() >= 44) {
                    val info = WavFileInfo.readWavFile(f)
                    if (info != null) {
                        // Dynamically resample to target timeline sample rate & channels to fix pitch/robotic glitch
                        pcmData = resamplePcm(
                            srcBytes = info.pcmData,
                            srcSampleRate = info.sampleRate,
                            destSampleRate = sampleRate,
                            srcChannels = info.channels,
                            destChannels = channels
                        )
                    } else {
                        // File exists but is non-WAV (e.g. MP3 from ElevenLabs or AAC) -> Decode with MediaCodec!
                        try {
                            pcmData = decodeAudioTrackToPcm(
                                context = context,
                                mediaPath = f.absolutePath,
                                targetSampleRate = sampleRate,
                                targetChannels = channels,
                                maxDurationMs = ((scene.durationSeconds + 2) * 1000L),
                                isCancelled = isCancelled
                            )
                            Log.d(TAG, "Decoded ElevenLabs MP3 voice file (${f.name}) via MediaCodec: ${pcmData?.size ?: 0} bytes")
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed decoding voice file: ${f.absolutePath}", e)
                        }
                    }
                }

                // 2. If no TTS voice file, check for custom voice recording / imported audio track
                if (pcmData == null && !scene.customVoiceAudioPath.isNullOrEmpty()) {
                    try {
                        pcmData = decodeAudioTrackToPcm(
                            context = context,
                            mediaPath = scene.customVoiceAudioPath!!,
                            targetSampleRate = sampleRate,
                            targetChannels = channels,
                            maxDurationMs = (scene.durationSeconds * 1000L),
                            isCancelled = isCancelled
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed reading customVoiceAudioPath: ${scene.customVoiceAudioPath}", e)
                    }
                }

                // 3. User Original Video Audio Preservation:
                // If scene contains an imported or recorded video, extract its original voice & audio track when preserveOriginalAudio is true!
                if (pcmData == null && preserveOriginalAudio && !scene.mediaPath.isNullOrEmpty() && (scene.mediaType == "VIDEO" || isVideoPath(context, scene.mediaPath))) {
                    try {
                        Log.d(TAG, "Extracting original video audio track from scene ${i + 1}: ${scene.mediaPath}")
                        pcmData = decodeAudioTrackToPcm(
                            context = context,
                            mediaPath = scene.mediaPath!!,
                            targetSampleRate = sampleRate,
                            targetChannels = channels,
                            maxDurationMs = (scene.durationSeconds * 1000L),
                            isCancelled = isCancelled
                        )
                        if (pcmData != null) {
                            Log.d(TAG, "Successfully extracted ${pcmData.size} bytes of original video audio from scene ${i + 1}!")
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed extracting video audio for scene ${i + 1}", e)
                    }
                }

                // 4. Apply scene volume adjustment if volume is customized
                if (pcmData != null && scene.volume != 1.0f) {
                    pcmData = applyVolumeToPcm(pcmData, scene.volume)
                }

                // 5. Anti-pop: Apply gentle 15ms zero-crossing micro-envelope at scene start, preserving 100% of the speech tail without word truncation
                if (pcmData != null && isAudioCrossfadeEnabled && i > 0) {
                    val microFadeMs = 15 // Gentle 15ms anti-pop, keeping full voice tail intact
                    com.ritvyom.yashoraReelgenerator.engine.audio.AudioMixerEngine.applyEqualPowerFadeIn(
                        pcm = pcmData,
                        fadeDurationMs = microFadeMs,
                        sampleRate = sampleRate,
                        channels = channels
                    )
                }
 
                val voiceDurationSecondsFloat = if (pcmData != null) {
                    pcmData.size.toDouble() / bytesPerSecond
                } else {
                    0.0
                }
 
                val effectiveDuration = if (voiceDurationSecondsFloat > 0.0) {
                    voiceDurationSecondsFloat
                } else {
                    scene.durationSeconds.toDouble().coerceAtLeast(1.0)
                }
 
                cumulativeAudioTime += effectiveDuration
                val nextCumulativeBytesTarget = Math.round(cumulativeAudioTime * bytesPerSecond).toLong()
                
                var rawSegmentBytesCount = (nextCumulativeBytesTarget - cumulativeBytesTarget).toInt()
                // Align to stereo frame boundary (4 bytes per frame: 2 channels * 2 bytes/sample)
                if (rawSegmentBytesCount % 4 != 0) {
                    rawSegmentBytesCount += 4 - (rawSegmentBytesCount % 4)
                }
                
                val targetBytesCount = if (pcmData != null) {
                    pcmData.size.coerceAtLeast(rawSegmentBytesCount)
                } else {
                    rawSegmentBytesCount
                }
                
                cumulativeBytesTarget += targetBytesCount
                sceneBoundaryBytes.add(cumulativeBytesTarget)
 
                if (pcmData != null) {
                    tempVoiceFos.write(pcmData)
                    if (pcmData.size < targetBytesCount) {
                        val silenceNeeded = targetBytesCount - pcmData.size
                        tempVoiceFos.write(ByteArray(silenceNeeded))
                    }
                } else {
                    tempVoiceFos.write(ByteArray(targetBytesCount))
                }
            }
            }
            tempVoiceFos.close()
            tempVoiceFos = null

            // Read the full voice PCM file
            val rawVoiceBytes = tempVoicePcmFile.readBytes()
            val totalDurationSec = scenes.sumOf { it.durationSeconds }.coerceAtLeast(1)
            val minBytesExpected = totalDurationSec * bytesPerSecond
            val fullVoiceBytes = if (rawVoiceBytes.isNotEmpty()) rawVoiceBytes else ByteArray(minBytesExpected)
            
            // Apply Voiceover Trim
            val voiceBytes = if (fullVoiceBytes.isNotEmpty() && (voiceTrimStartMs > 0 || voiceTrimDurationMs > 0)) {
                val startByte = ((voiceTrimStartMs * bytesPerSecond) / 1000).toInt().coerceIn(0, fullVoiceBytes.size)
                val targetDurationMs = if (voiceTrimDurationMs > 0) voiceTrimDurationMs else (((fullVoiceBytes.size.toDouble() / bytesPerSecond) * 1000L).toLong() - voiceTrimStartMs).coerceAtLeast(0L)
                val durationBytes = ((targetDurationMs * bytesPerSecond) / 1000).toInt().coerceAtLeast(0)
                val endByte = (startByte + durationBytes).coerceIn(startByte, fullVoiceBytes.size)
                if (startByte < fullVoiceBytes.size && endByte > startByte) {
                    val trimmed = fullVoiceBytes.copyOfRange(startByte, endByte)
                    if (trimmed.size < minBytesExpected) {
                        val padded = ByteArray(minBytesExpected)
                        System.arraycopy(trimmed, 0, padded, 0, trimmed.size)
                        padded
                    } else trimmed
                } else fullVoiceBytes
            } else fullVoiceBytes
            
            // Check if project has user's own video(s)
            val hasUserVideoClips = scenes.any {
                !it.mediaPath.isNullOrEmpty() &&
                (it.mediaType == "VIDEO" || isVideoPath(context, it.mediaPath)) &&
                (it.visualPrompt.contains("Imported", ignoreCase = true) || it.narrationText.isBlank() || it.mediaPath?.contains("user_media") == true)
            }

            // User requirement: Background music is for AI-generated reels.
            // If user imported their own video and preserveOriginalAudio is true, original audio is preserved without default AI bg music unless explicitly selected!
            val shouldApplyBgMusic = bgMusicEnabled && (
                !hasUserVideoClips || 
                !preserveOriginalAudio || 
                (!bgMusicCategory.equals("None", ignoreCase = true) && !bgMusicCategory.equals("Cinematic", ignoreCase = true) && bgMusicVolume > 0f) ||
                rawVoiceBytes.isEmpty()
            )

            if (isCancelled() || Thread.currentThread().isInterrupted) return Pair(sampleRate, false)

            // Generate background music of the exact same length
            val targetCategory = if (bgMusicCategory.equals("None", ignoreCase = true)) "Cinematic" else bgMusicCategory
            val bgBytes = if (shouldApplyBgMusic && voiceBytes.isNotEmpty()) {
                if (!customBgMusicPath.isNullOrEmpty() && (File(customBgMusicPath).exists() || customBgMusicPath.startsWith("content://"))) {
                    try {
                        val maxDurMs = ((voiceBytes.size.toDouble() / bytesPerSecond) * 1000L).toLong().coerceAtLeast(5000L) + bgMusicTrimStartMs
                        val customPcm = decodeAudioTrackToPcm(context, customBgMusicPath, sampleRate, channels, maxDurMs, isCancelled)
                        if (isCancelled() || Thread.currentThread().isInterrupted) return Pair(sampleRate, false)
                        if (customPcm != null && customPcm.isNotEmpty()) {
                            val startByte = ((bgMusicTrimStartMs * bytesPerSecond) / 1000).toInt().coerceIn(0, customPcm.size)
                            val sourcePcm = if (startByte > 0 && startByte < customPcm.size) customPcm.copyOfRange(startByte, customPcm.size) else customPcm
                            val loopedCustom = ByteArray(voiceBytes.size)
                            var written = 0
                            val baseSource = if (sourcePcm.isNotEmpty()) sourcePcm else customPcm
                            while (written < voiceBytes.size) {
                                val toCopy = (voiceBytes.size - written).coerceAtMost(baseSource.size)
                                System.arraycopy(baseSource, 0, loopedCustom, written, toCopy)
                                written += toCopy
                            }
                            Log.d(TAG, "Custom background music decoded & looped successfully (${loopedCustom.size} bytes)")
                            loopedCustom
                        } else {
                            getBgMusicPcm(context, targetCategory, sampleRate, channels, voiceBytes.size, isCancelled)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error decoding custom background music track: $customBgMusicPath, falling back to genre $targetCategory", e)
                        getBgMusicPcm(context, targetCategory, sampleRate, channels, voiceBytes.size, isCancelled)
                    }
                } else {
                    getBgMusicPcm(context, targetCategory, sampleRate, channels, voiceBytes.size, isCancelled)
                }
            } else {
                ByteArray(0)
            }

            if (isCancelled() || Thread.currentThread().isInterrupted) return Pair(sampleRate, false)

            val effectiveVoiceVol = if (voiceEnabled) voiceVolume.coerceIn(0f, 2.5f) else 0f
            val effectiveBgVol = if (bgMusicEnabled) bgMusicVolume.coerceIn(0f, 2.5f) else 0f

            // Blend voice and bg music sample by sample with smooth crossfading
            fos = FileOutputStream(pcmOutputFile)
            val mixedBytes = ByteArray(voiceBytes.size)
            val shortSize = voiceBytes.size / 2
            val transitionWindowSamples = ((audioCrossfadeDurationMs.toLong() * sampleRate) / 1000L).toInt()
            val sceneBoundarySampleIndices = sceneBoundaryBytes.map { (it / 4).toInt() }
            
            for (i in 0 until shortSize) {
                if ((i and 0xFFFF) == 0 && i > 0) {
                    if (isCancelled() || Thread.currentThread().isInterrupted) return Pair(sampleRate, false)
                    Thread.yield()
                }
                val vLow = voiceBytes[i * 2].toInt() and 0xFF
                val vHigh = voiceBytes[i * 2 + 1].toInt()
                val voiceSample = ((vHigh shl 8) or vLow).toShort().toFloat()

                var bgSample = 0f
                if (shouldApplyBgMusic && bgBytes.size > i * 2 + 1) {
                    val bgLow = bgBytes[i * 2].toInt() and 0xFF
                    val bgHigh = bgBytes[i * 2 + 1].toInt()
                    bgSample = ((bgHigh shl 8) or bgLow).toShort().toFloat()
                }

                // Dynamic Crossfade Envelope around scene transitions (zero lambda allocations)
                val dynamicBgVol = if (isAudioCrossfadeEnabled && sceneBoundarySampleIndices.isNotEmpty()) {
                    val frameIndex = i / 2
                    val hasVoiceNearby = kotlin.math.abs(voiceSample) > 250f
                    val duckedVol = effectiveBgVol * 0.75f
                    com.ritvyom.yashoraReelgenerator.engine.audio.AudioMixerEngine.calculateSceneTransitionDuckingEnvelope(
                        sampleIndex = frameIndex,
                        sceneBoundarySamples = sceneBoundarySampleIndices,
                        transitionWindowSamples = transitionWindowSamples,
                        hasVoice = hasVoiceNearby,
                        normalMusicVol = effectiveBgVol,
                        duckedMusicVol = duckedVol
                    )
                } else {
                    effectiveBgVol
                }

                // Voice audio and background music mixed with smooth crossfading
                val mixedSample = (voiceSample * effectiveVoiceVol) + (bgSample * dynamicBgVol)
                // Use professional soft-limiting / cubic saturation from AudioMixerEngine to eliminate harsh digital clipping
                val mixedShort = com.ritvyom.yashoraReelgenerator.engine.audio.AudioMixerEngine.softLimit(mixedSample)

                mixedBytes[i * 2] = (mixedShort.toInt() and 0xFF).toByte()
                mixedBytes[i * 2 + 1] = ((mixedShort.toInt() shr 8) and 0xFF).toByte()
            }
            
            fos.write(mixedBytes)
            Log.d(TAG, "Successfully prepared timeline audio of size: ${mixedBytes.size} bytes (bgMusic: $shouldApplyBgMusic, userVideo: $hasUserVideoClips)")
            return Pair(sampleRate, true)
        } catch (e: Exception) {
            Log.e(TAG, "Failed assembling timeline PCM file", e)
            return Pair(sampleRate, false)
        } finally {
            try { tempVoiceFos?.close() } catch (e: Exception) {}
            try { fos?.close() } catch (e: Exception) {}
            try { if (tempVoicePcmFile.exists()) tempVoicePcmFile.delete() } catch (e: Exception) {}
        }
    }

    // Encodes PCM linear bytes to audio compression AAC file format standard
    private fun encodePcmToAac(
        pcmFile: File,
        aacFile: File,
        sampleRate: Int,
        channels: Int,
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        if (isCancelled() || Thread.currentThread().isInterrupted) return false
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var fis: FileInputStream? = null
        var muxerStarted = false
        var muxerStopped = false
        var audioSamplesWritten = 0
        try {
            if (!pcmFile.exists() || pcmFile.length() == 0L) return false
            fis = FileInputStream(pcmFile)
            val audioMimeType = MediaFormat.MIMETYPE_AUDIO_AAC
            codec = MediaCodec.createEncoderByType(audioMimeType)
            val format = MediaFormat.createAudioFormat(audioMimeType, sampleRate, channels)
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 128000)
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1024 * 16)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(aacFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var audioTrackIndex = -1

            val bufferInfo = MediaCodec.BufferInfo()
            val tempPcmBuffer = ByteArray(1024 * 4)
            var presentationTimeUs = 0L
            var totalBytesRead = 0L
            var inputEos = false
            var outputEos = false

            while (!outputEos) {
                if (isCancelled() || Thread.currentThread().isInterrupted) {
                    return false
                }
                // Queue Input Buffer
                if (!inputEos) {
                    val inputBufIndex = codec.dequeueInputBuffer(10000)
                    if (inputBufIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputBufIndex)!!
                        inputBuffer.clear()
                        val limit = inputBuffer.remaining().coerceAtMost(tempPcmBuffer.size)
                        val bytesRead = fis.read(tempPcmBuffer, 0, limit)
                        if (bytesRead <= 0) {
                            codec.queueInputBuffer(
                                inputBufIndex,
                                0,
                                0,
                                presentationTimeUs,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputEos = true
                            Log.d(TAG, "Audio Encoder input EOF reached. Queued BUFFER_FLAG_END_OF_STREAM.")
                        } else {
                            inputBuffer.put(tempPcmBuffer, 0, bytesRead)
                            inputBuffer.position(0)
                            codec.queueInputBuffer(
                                inputBufIndex,
                                0,
                                bytesRead,
                                presentationTimeUs,
                                0
                            )
                            totalBytesRead += bytesRead
                            val sampleCount = totalBytesRead / (channels * 2)
                            presentationTimeUs = (1000000L * sampleCount) / sampleRate
                        }
                    }
                }

                // Dequeue Output buffers
                while (true) {
                    if (isCancelled() || Thread.currentThread().isInterrupted) {
                        return false
                    }
                    val outputBufIndex = codec.dequeueOutputBuffer(bufferInfo, 10000)
                    if (outputBufIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        break
                    } else if (outputBufIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val newFormat = codec.outputFormat
                        if (!muxerStarted) {
                            audioTrackIndex = muxer.addTrack(newFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    } else if (outputBufIndex >= 0) {
                        val encodedData = codec.getOutputBuffer(outputBufIndex)!!
                        val originalFlags = bufferInfo.flags
                        if ((originalFlags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            bufferInfo.size = 0
                        }
                        if (bufferInfo.size > 0 && muxerStarted && audioTrackIndex >= 0) {
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            val writeInfo = MediaCodec.BufferInfo().apply {
                                set(
                                    bufferInfo.offset,
                                    bufferInfo.size,
                                    bufferInfo.presentationTimeUs,
                                    originalFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                                )
                            }
                            muxer.writeSampleData(audioTrackIndex, encodedData, writeInfo)
                            audioSamplesWritten++
                        }
                        codec.releaseOutputBuffer(outputBufIndex, false)
                        if ((originalFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputEos = true
                            Log.d(TAG, "Audio Encoder output EOF successfully drained from codec.")
                            break
                        }
                    }
                }
            }
            return muxerStarted && audioSamplesWritten > 0
        } catch (e: Exception) {
            Log.e(TAG, "Failed encoding PCM to AAC standard audio file", e)
            return false
        } finally {
            try { fis?.close() } catch (e: Exception) {}
            try { codec?.stop() } catch (e: Exception) {}
            try { codec?.release() } catch (e: Exception) {}
            if (muxer != null) {
                try {
                    if (muxerStarted && !muxerStopped && audioSamplesWritten > 0) {
                        muxer.stop()
                        muxerStopped = true
                    }
                } catch (e: Exception) {}
                try { muxer.release() } catch (e: Exception) {}
            }
        }
    }

    // Remix/multiplex standalone silent video stream and audio stream into a single MP4 container
    @android.annotation.SuppressLint("WrongConstant")
    fun mergeVideoAndAudio(
        videoFile: File,
        audioFile: File,
        outputFile: File,
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        if (isCancelled() || Thread.currentThread().isInterrupted) return false
        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var muxerStopped = false
        var videoSamplesWritten = 0
        var audioSamplesWritten = 0
        try {
            videoExtractor = MediaExtractor()
            videoExtractor.setDataSource(videoFile.absolutePath)

            audioExtractor = MediaExtractor()
            audioExtractor.setDataSource(audioFile.absolutePath)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            // Collect Video Track Metadata (verify at least 1 sample exists before adding track)
            var videoTrackIdx = -1
            for (i in 0 until videoExtractor.trackCount) {
                val format = videoExtractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/")) {
                    videoExtractor.selectTrack(i)
                    if (videoExtractor.sampleTime >= 0L) {
                        videoTrackIdx = muxer.addTrack(format)
                    } else {
                        videoExtractor.unselectTrack(i)
                    }
                    break
                }
            }

            // Collect Audio Track Metadata (verify at least 1 sample exists before adding track)
            var audioTrackIdx = -1
            for (i in 0 until audioExtractor.trackCount) {
                val format = audioExtractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioExtractor.selectTrack(i)
                    if (audioExtractor.sampleTime >= 0L) {
                        audioTrackIdx = muxer.addTrack(format)
                    } else {
                        audioExtractor.unselectTrack(i)
                    }
                    break
                }
            }

            if (videoTrackIdx < 0 && audioTrackIdx < 0) {
                Log.w(TAG, "No readable video or audio tracks found to mux.")
                return false
            }

            // Start Muxing
            muxer.start()
            muxerStarted = true

            val byteCapacity = 1024 * 1024
            val writeBuffer = ByteBuffer.allocate(byteCapacity)
            val info = MediaCodec.BufferInfo()

            var videoDone = (videoTrackIdx < 0)
            var audioDone = (audioTrackIdx < 0)

            while (!videoDone || !audioDone) {
                if (isCancelled() || Thread.currentThread().isInterrupted) {
                    Log.d(TAG, "Muxing split aborted via task cancel/interrupt.")
                    return false
                }

                val videoTime = if (!videoDone) videoExtractor.sampleTime else Long.MAX_VALUE
                val audioTime = if (!audioDone) audioExtractor.sampleTime else Long.MAX_VALUE

                val writeVideo = !videoDone && (audioDone || videoTime <= audioTime)

                if (writeVideo) {
                    writeBuffer.clear()
                    val sampleSize = videoExtractor.readSampleData(writeBuffer, 0)
                    if (sampleSize < 0) {
                        videoDone = true
                    } else {
                        info.offset = 0
                        info.size = sampleSize
                        info.presentationTimeUs = Math.max(0L, videoExtractor.sampleTime)
                        info.flags = videoExtractor.sampleFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                        writeBuffer.position(0)
                        writeBuffer.limit(sampleSize)
                        muxer.writeSampleData(videoTrackIdx, writeBuffer, info)
                        videoSamplesWritten++
                        videoExtractor.advance()
                    }
                } else if (!audioDone) {
                    writeBuffer.clear()
                    val sampleSize = audioExtractor.readSampleData(writeBuffer, 0)
                    if (sampleSize < 0) {
                        audioDone = true
                    } else {
                        info.offset = 0
                        info.size = sampleSize
                        info.presentationTimeUs = Math.max(0L, audioExtractor.sampleTime)
                        info.flags = audioExtractor.sampleFlags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                        writeBuffer.position(0)
                        writeBuffer.limit(sampleSize)
                        muxer.writeSampleData(audioTrackIdx, writeBuffer, info)
                        audioSamplesWritten++
                        audioExtractor.advance()
                    }
                }
            }

            Log.d(TAG, "Audio and Video components joined successfully.")
            return (videoSamplesWritten > 0 || audioSamplesWritten > 0)
        } catch (e: Exception) {
            Log.e(TAG, "Failed merging video track and audio audio tracks", e)
            return false
        } finally {
            try { videoExtractor?.release() } catch (e: Exception) {}
            try { audioExtractor?.release() } catch (e: Exception) {}
            if (muxer != null) {
                try {
                    if (muxerStarted && !muxerStopped && (videoSamplesWritten > 0 || audioSamplesWritten > 0)) {
                        muxer.stop()
                        muxerStopped = true
                    }
                } catch (e: Exception) {}
                try { muxer.release() } catch (e: Exception) {}
            }
        }
    }

    private fun getTypefaceByName(name: String?, context: Context? = null): android.graphics.Typeface {
        return com.ritvyom.yashoraReelgenerator.engine.text.FontManager.getTypeface(context, name, isBold = true)
    }

    fun isVideoPath(context: Context, path: String?): Boolean {
        if (path.isNullOrEmpty()) return false
        val lower = path.lowercase()
        val cleanLower = lower.substringBefore('?').substringBefore('#')
        if (cleanLower.endsWith(".jpg") || cleanLower.endsWith(".jpeg") ||
            cleanLower.endsWith(".png") || cleanLower.endsWith(".webp") ||
            cleanLower.endsWith(".gif") || cleanLower.endsWith(".bmp")) {
            return false
        }
        if (lower.contains(".mp4") || lower.contains(".3gp") || lower.contains(".3gpp") ||
            lower.contains(".mkv") || lower.contains(".webm") || lower.contains(".mov") ||
            lower.contains(".avi") || lower.contains("video") || lower.contains(".m4v")) {
            return true
        }
        if (path.startsWith("content://")) {
            try {
                val mime = context.contentResolver.getType(android.net.Uri.parse(path))
                if (mime != null) {
                    if (mime.startsWith("video/")) return true
                    if (mime.startsWith("image/")) return false
                }
            } catch (e: Exception) {}
        }
        val retriever = android.media.MediaMetadataRetriever()
        try {
            if (path.startsWith("content://")) {
                retriever.setDataSource(context, android.net.Uri.parse(path))
            } else if (path.startsWith("/")) {
                retriever.setDataSource(path)
            } else {
                retriever.setDataSource(path, HashMap<String, String>())
            }
            val hasVideo = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
            retriever.release()
            return hasVideo == "yes"
        } catch (e: Exception) {
            try { retriever.release() } catch (ex: Exception) {}
        }
        return false
    }

    private fun drawSceneFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        bmp: Bitmap?,
        frameIndex: Int,
        totalFrames: Int,
        sceneIndex: Int,
        scene: Scene,
        scaleFactor: Float,
        textPaint: Paint,
        overlayPaint: Paint,
        backgroundBoxPaint: Paint,
        brandingPaint: Paint,
        paint: Paint,
        watermarkConfig: WatermarkConfig? = null
    ) {
        val progress = frameIndex.toFloat() / totalFrames.coerceAtLeast(1)
        
        canvas.drawColor(Color.parseColor("#0C0914"))
        
        if (bmp != null) {
            val srcRect = Rect(0, 0, bmp.width, bmp.height)
            val scaleX = width.toFloat() / bmp.width
            val scaleY = height.toFloat() / bmp.height
            val baseScale = Math.max(scaleX, scaleY)
            
            // Alternating cinematic Ken Burns zoom and pan modes
            val effectType = sceneIndex % 4
            var currentScale = baseScale
            var dX = 0f
            var dY = 0f
            
            when (effectType) {
                0 -> { // Ken Burns Zoom In
                    val scaleMul = 1.0f + 0.12f * progress
                    currentScale = baseScale * scaleMul
                }
                1 -> { // Ken Burns Zoom Out
                    val scaleMul = 1.12f - 0.12f * progress
                    currentScale = baseScale * scaleMul
                }
                2 -> { // Smooth Right-to-Left Pan with constant comfortable boundary scale
                    currentScale = baseScale * 1.12f
                    val maxPanOffset = (width * 0.06f)
                    dX = maxPanOffset - (progress * 2f * maxPanOffset)
                }
                3 -> { // Smooth Left-to-Right Pan + subtle Zoom In
                    val scaleMul = 1.02f + 0.08f * progress
                    currentScale = baseScale * scaleMul
                    val maxPanOffset = (width * 0.04f)
                    dX = -maxPanOffset + (progress * 2f * maxPanOffset)
                }
            }
            
            val dW = bmp.width * currentScale
            val dH = bmp.height * currentScale
            val left = (width - dW) / 2 + dX
            val top = (height - dH) / 2 + dY
            val dstRect = RectF(left, top, left + dW, top + dH)
            
            canvas.save()
            
            if (scene.rotationDegrees != 0) {
                canvas.rotate(scene.rotationDegrees.toFloat(), width / 2f, height / 2f)
            }
            
            val sX = if (scene.isFlippedHorizontal) -1f else 1f
            val sY = if (scene.isFlippedVertical) -1f else 1f
            if (scene.isFlippedHorizontal || scene.isFlippedVertical) {
                canvas.scale(sX, sY, width / 2f, height / 2f)
            }
            
            if (scene.maskShape == "Circle") {
                val path = android.graphics.Path().apply {
                    addCircle(width / 2f, height / 2f, Math.min(width, height) / 2f, android.graphics.Path.Direction.CW)
                }
                canvas.clipPath(path)
            } else if (scene.maskShape == "Rectangle") {
                val path = android.graphics.Path().apply {
                    val margin = 20f * scaleFactor
                    addRoundRect(
                        margin, margin, width - margin, height - margin,
                        24f * scaleFactor, 24f * scaleFactor,
                        android.graphics.Path.Direction.CW
                    )
                }
                canvas.clipPath(path)
            }
            
            val colorPaint = Paint(paint).apply {
                val cm = android.graphics.ColorMatrix()
                cm.setSaturation(scene.saturationValue)
                if (scene.brightnessValue != 0f) {
                    val brightOffset = (scene.brightnessValue / 100f) * 255f
                    val matrixArray = cm.array
                    matrixArray[4] = matrixArray[4] + brightOffset
                    matrixArray[9] = matrixArray[9] + brightOffset
                    matrixArray[14] = matrixArray[14] + brightOffset
                    cm.set(matrixArray)
                }
                if (scene.warmthValue != 0f) {
                    val warmthOffset = (scene.warmthValue / 100f) * 40f
                    val matrixArray = cm.array
                    matrixArray[4] = matrixArray[4] + warmthOffset
                    matrixArray[14] = matrixArray[14] - warmthOffset
                    cm.set(matrixArray)
                }
                colorFilter = android.graphics.ColorMatrixColorFilter(cm)
            }

            canvas.drawBitmap(bmp, srcRect, dstRect, colorPaint)
            canvas.restore()
        } else {
            // High-fidelity active dynamic wave background for text-only narration cards!
            val color1 = blendColors(Color.parseColor("#1C093A"), Color.parseColor("#3C096C"), progress)
            val color2 = Color.parseColor("#05010E")
            val grad = android.graphics.LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                color1, color2,
                android.graphics.Shader.TileMode.CLAMP
            )
            paint.shader = grad
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            paint.shader = null
        }
        
        // Scene Transitions: Seamless Fade, Wipe, Slide, Dissolve via Media3 Transition Engine
        if (scene.transitionType.isNotBlank() && !scene.transitionType.equals("None", ignoreCase = true) && scene.transitionDurationMs > 0L) {
            Media3TransitionEngine.drawTransition(
                canvas = canvas,
                width = width,
                height = height,
                frameIndex = frameIndex,
                totalFrames = totalFrames,
                transitionType = scene.transitionType,
                transitionDurationMs = scene.transitionDurationMs,
                fps = 30
            )
        }

        // Selected filter tint
        val filter = EditorConstants.FILTERS.getOrNull(scene.selectedFilterIndex)
        if (filter != null && filter.tintColor.alpha > 0f) {
            val tintPaint = Paint().apply {
                color = Color.argb(
                    (filter.tintColor.alpha * 255).toInt(),
                    (filter.tintColor.red * 255).toInt(),
                    (filter.tintColor.green * 255).toInt(),
                    (filter.tintColor.blue * 255).toInt()
                )
                style = Paint.Style.FILL
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), tintPaint)
        }
        
        val curTypeface = getTypefaceByName(scene.captionFont)
        textPaint.typeface = curTypeface
        overlayPaint.typeface = curTypeface
        
        // Centered header text overlay (e.g. key point, title, intro)
        scene.textOverlay?.let { over ->
            if (over.isNotEmpty()) {
                val parsedColor = try {
                    Color.parseColor(scene.overlayColor)
                } catch (e: Exception) {
                    Color.WHITE
                }
                overlayPaint.color = parsedColor
                
                val rect = Rect()
                overlayPaint.getTextBounds(over, 0, over.length, rect)
                val boxW = rect.width() + (24 * scaleFactor).toInt()
                val boxH = rect.height() + (16 * scaleFactor).toInt()
                val boxRect = RectF(
                    (width - boxW) / 2f,
                    80f * scaleFactor,
                    (width + boxW) / 2f,
                    80f * scaleFactor + boxH
                )
                canvas.drawRoundRect(boxRect, 8f * scaleFactor, 8f * scaleFactor, backgroundBoxPaint)
                
                canvas.drawText(
                    over.uppercase(),
                    width / 2f,
                    80f * scaleFactor + boxH / 2f + rect.height() / 2f - 2f * scaleFactor,
                    overlayPaint
                )
            }
        }
        
        // Wrap narration text/subtitles inside a bottom translucent modern pill box
        // Guaranteed visible subtitles: falls back to narrationText if subtitle is empty or generic
        val subtitle = scene.effectiveSubtitle
        if (subtitle.isNotEmpty()) {
            val defaultColorStr = scene.subtitleColor.ifEmpty { "#FFFFFF" }
            val defaultBgColorStr = scene.subtitleBgColor.ifEmpty { "#99000000" }
            
            val aspectRatio = width.toFloat() / height.toFloat().coerceAtLeast(1f)
            val isLandscapeVideo = aspectRatio > 1.15f
            val isWidescreenVideo = aspectRatio >= 1.6f
            val adaptiveScale = if (isLandscapeVideo) (height.toFloat() / 720f).coerceIn(0.65f, 1.35f) else (width.toFloat() / 576f).coerceIn(0.8f, 2.0f)
            val subTextSize = when {
                isWidescreenVideo -> 15.5f * adaptiveScale
                isLandscapeVideo -> 17.5f * adaptiveScale
                aspectRatio >= 0.95f -> 20f * adaptiveScale
                else -> 24f * adaptiveScale
            }
            val subLineHeight = subTextSize * 1.34f
            val subPaddingVert = if (isLandscapeVideo) 7.5f * adaptiveScale else 14f * adaptiveScale
            val subPaddingHoriz = if (isLandscapeVideo) 14f * adaptiveScale else 20f * adaptiveScale
            val subStrokeWidth = if (isLandscapeVideo) 3.2f * adaptiveScale else 5f * adaptiveScale

            val resolvedTextColor: Int
            val resolvedBgColor: Int
            val drawBackgroundBox: Boolean
            val useGlow: Boolean
            val useStroke: Boolean
            val strokeColor: Int
            val glowColor: Int
            
            when (scene.subtitleDesign) {
                "Rainbow Pop" -> {
                    resolvedTextColor = Color.parseColor("#FFE600")
                    resolvedBgColor = Color.TRANSPARENT
                    drawBackgroundBox = false
                    useGlow = false
                    useStroke = true
                    strokeColor = Color.BLACK
                    glowColor = 0
                }
                "MrBeast Punch" -> {
                    resolvedTextColor = Color.parseColor("#FFFF00")
                    resolvedBgColor = Color.TRANSPARENT
                    drawBackgroundBox = false
                    useGlow = false
                    useStroke = true
                    strokeColor = Color.BLACK
                    glowColor = 0
                }
                "Alex Hormozi" -> {
                    resolvedTextColor = Color.WHITE
                    resolvedBgColor = Color.parseColor("#E6111116")
                    drawBackgroundBox = true
                    useGlow = false
                    useStroke = false
                    strokeColor = 0
                    glowColor = 0
                }
                "TikTok Yellow" -> {
                    resolvedTextColor = Color.parseColor("#FFE600")
                    resolvedBgColor = Color.parseColor("#CC111111")
                    drawBackgroundBox = true
                    useGlow = false
                    useStroke = false
                    strokeColor = 0
                    glowColor = 0
                }
                "Cyber Neon" -> {
                    resolvedTextColor = Color.parseColor("#00F0FF")
                    resolvedBgColor = Color.TRANSPARENT
                    drawBackgroundBox = false
                    useGlow = true
                    useStroke = false
                    strokeColor = 0
                    glowColor = Color.parseColor("#00F0FF")
                }
                "Fire Energy" -> {
                    resolvedTextColor = Color.parseColor("#FF5722")
                    resolvedBgColor = Color.TRANSPARENT
                    drawBackgroundBox = false
                    useGlow = false
                    useStroke = true
                    strokeColor = Color.parseColor("#1B0A02")
                    glowColor = 0
                }
                "Hot Pink Style" -> {
                    resolvedTextColor = Color.parseColor("#FFFFFF")
                    resolvedBgColor = Color.parseColor("#FF007F")
                    drawBackgroundBox = true
                    useGlow = false
                    useStroke = false
                    strokeColor = 0
                    glowColor = 0
                }
                "Minimal Borderless", "Clean Minimal" -> {
                    resolvedTextColor = try { Color.parseColor(defaultColorStr) } catch (e: Exception) { Color.WHITE }
                    resolvedBgColor = Color.TRANSPARENT
                    drawBackgroundBox = false
                    useGlow = false
                    useStroke = false
                    strokeColor = 0
                    glowColor = 0
                }
                "Double Outline" -> {
                    resolvedTextColor = try { Color.parseColor(defaultColorStr) } catch (e: Exception) { Color.WHITE }
                    resolvedBgColor = Color.TRANSPARENT
                    drawBackgroundBox = false
                    useGlow = false
                    useStroke = true
                    strokeColor = Color.BLACK
                    glowColor = 0
                }
                "Royal Gold" -> {
                    resolvedTextColor = Color.parseColor("#FFD700")
                    resolvedBgColor = Color.parseColor("#E61A1502")
                    drawBackgroundBox = true
                    useGlow = false
                    useStroke = false
                    strokeColor = 0
                    glowColor = 0
                }
                else -> { // "Classic Box"
                    resolvedTextColor = try { Color.parseColor(defaultColorStr) } catch (e: Exception) { Color.WHITE }
                    resolvedBgColor = try { Color.parseColor(defaultBgColorStr) } catch (e: Exception) { Color.parseColor("#99000000") }
                    drawBackgroundBox = true
                    useGlow = false
                    useStroke = false
                    strokeColor = 0
                    glowColor = 0
                }
            }
            
            textPaint.color = resolvedTextColor
            textPaint.textSize = subTextSize

            val widthFraction = when {
                isWidescreenVideo -> 0.60f // Restrict to max 60% of screen width in 16:9 widescreen
                isLandscapeVideo -> 0.68f  // Restrict to max 68% for standard landscape
                aspectRatio >= 0.95f -> 0.78f // Max 78% for square
                else -> 0.88f // Max 88% for portrait
            }
            val maxSubWidth = width * widthFraction
            val wordsPerLine = if (isWidescreenVideo) 6 else if (isLandscapeVideo) 6 else 5
            val lines = splitTextToLines(subtitle, textPaint, maxSubWidth, maxWordsPerLine = wordsPerLine)
            
            var maxLineWidth = 0f
            for (l in lines) {
                val lw = textPaint.measureText(l)
                if (lw > maxLineWidth) maxLineWidth = lw
            }
            val finalBoxWidth = (maxLineWidth + (subPaddingHoriz * 2f)).coerceAtMost(maxSubWidth)
            val boxLeft = (width - finalBoxWidth) / 2f
            val boxRight = boxLeft + finalBoxWidth
            val totalTextHeight = lines.size * subLineHeight
            val boxHeight = totalTextHeight + (subPaddingVert * 2f)

            val bottomMargin = when {
                isWidescreenVideo -> 34f * adaptiveScale
                isLandscapeVideo -> 44f * adaptiveScale
                else -> 115f * adaptiveScale
            }
            val boxBottom = height - bottomMargin
            val boxTop = boxBottom - boxHeight
            val boxRect = RectF(boxLeft, boxTop, boxRight, boxBottom)
            
            if (drawBackgroundBox) {
                backgroundBoxPaint.color = resolvedBgColor
                canvas.drawRoundRect(boxRect, 12f * adaptiveScale, 12f * adaptiveScale, backgroundBoxPaint)
            }

            val strokePaint = if (useStroke) {
                Paint(textPaint).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = subStrokeWidth
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                    color = strokeColor
                }
            } else null

            val fillPaint = Paint(textPaint).apply {
                style = Paint.Style.FILL
            }
            
            if (useGlow) {
                fillPaint.setShadowLayer(8f * adaptiveScale, 0f, 0f, glowColor)
            } else {
                fillPaint.setShadowLayer(3f * adaptiveScale, 1.5f * adaptiveScale, 1.5f * adaptiveScale, Color.BLACK)
            }

            val isMultiColor = scene.subtitleDesign == "Rainbow Pop" ||
                    scene.subtitleDesign == "MrBeast Punch" ||
                    scene.subtitleDesign == "Alex Hormozi" ||
                    scene.subtitleDesign == "Fire Energy" ||
                    scene.subtitleDesign == "Cyber Neon" ||
                    scene.subtitleDesign == "Hot Pink Style" ||
                    scene.subtitleDesign == "Royal Gold"
            
            for (lineIdx in lines.indices) {
                val lineText = lines[lineIdx]
                val lineY = boxRect.top + subPaddingVert + (lineIdx + 0.75f) * subLineHeight

                if (isMultiColor) {
                    fillPaint.textAlign = Paint.Align.LEFT
                    strokePaint?.textAlign = Paint.Align.LEFT

                    val words = lineText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                    if (words.isEmpty()) continue

                    val wordWidths = FloatArray(words.size)
                    for (wIdx in words.indices) {
                        wordWidths[wIdx] = fillPaint.measureText(words[wIdx])
                    }
                    val spaceWidth = (fillPaint.measureText(" ") * 1.35f).coerceAtLeast(12f * adaptiveScale)
                    val totalLineWidth = wordWidths.sum() + spaceWidth * (words.size - 1).coerceAtLeast(0)
                    var curX = (width - totalLineWidth) / 2f

                    for (wIdx in words.indices) {
                        val word = words[wIdx]
                        val wordColor = when (scene.subtitleDesign) {
                            "Rainbow Pop" -> when (wIdx % 5) {
                                0 -> Color.parseColor("#FFE600")
                                1 -> Color.parseColor("#00F0FF")
                                2 -> Color.parseColor("#FF007F")
                                3 -> Color.parseColor("#00FF66")
                                else -> Color.parseColor("#FF6D00")
                            }
                            "MrBeast Punch" -> when (wIdx % 3) {
                                0 -> Color.parseColor("#FFFF00")
                                1 -> Color.parseColor("#00FF66")
                                else -> Color.WHITE
                            }
                            "Alex Hormozi" -> when (wIdx % 2) {
                                1 -> Color.parseColor("#FFE600")
                                else -> Color.WHITE
                            }
                            "Fire Energy" -> when (wIdx % 3) {
                                0 -> Color.parseColor("#FF5722")
                                1 -> Color.parseColor("#FFD600")
                                else -> Color.WHITE
                            }
                            "Cyber Neon" -> when (wIdx % 3) {
                                0 -> Color.parseColor("#00F0FF")
                                1 -> Color.parseColor("#FF00E5")
                                else -> Color.WHITE
                            }
                            "Hot Pink Style" -> when (wIdx % 3) {
                                0 -> Color.parseColor("#FF007F")
                                1 -> Color.parseColor("#C084FC")
                                else -> Color.WHITE
                            }
                            "Royal Gold" -> when (wIdx % 3) {
                                0 -> Color.parseColor("#FFD700")
                                1 -> Color.parseColor("#FFA000")
                                else -> Color.WHITE
                            }
                            else -> textPaint.color
                        }

                        fillPaint.color = wordColor

                        if (strokePaint != null) {
                            canvas.drawText(word, curX, lineY, strokePaint)
                        }
                        canvas.drawText(word, curX, lineY, fillPaint)

                        curX += wordWidths[wIdx] + spaceWidth
                    }
                } else {
                    fillPaint.textAlign = Paint.Align.CENTER
                    strokePaint?.textAlign = Paint.Align.CENTER

                    if (strokePaint != null) {
                        canvas.drawText(lineText, width / 2f, lineY, strokePaint)
                    }
                    canvas.drawText(lineText, width / 2f, lineY, fillPaint)
                }
            }
            fillPaint.clearShadowLayer()
        }
        
        // Soft watermark
        renderWatermarkOnCanvas(canvas, width, height, scaleFactor, watermarkConfig)
    }

    private fun blendColors(color1: Int, color2: Int, ratio: Float): Int {
        val r = (Color.red(color1) * (1 - ratio) + Color.red(color2) * ratio).toInt()
        val g = (Color.green(color1) * (1 - ratio) + Color.green(color2) * ratio).toInt()
        val b = (Color.blue(color1) * (1 - ratio) + Color.blue(color2) * ratio).toInt()
        return Color.rgb(r, g, b)
    }

    private fun fillImageFromBitmap(image: android.media.Image, bitmap: Bitmap) {
        val width = image.width
        val height = image.height
        val argb = IntArray(width * height)
        bitmap.getPixels(argb, 0, width, 0, 0, width, height)
        
        val planes = image.planes
        val yPlane = planes[0].buffer
        val uPlane = planes[1].buffer
        val vPlane = planes[2].buffer
        
        val yRowStride = planes[0].rowStride
        val uRowStride = planes[1].rowStride
        val vRowStride = planes[2].rowStride
        
        val yPixelStride = planes[0].pixelStride
        val uPixelStride = planes[1].pixelStride
        val vPixelStride = planes[2].pixelStride
        
        yPlane.clear()
        uPlane.clear()
        vPlane.clear()
        
        // Stuff Y plane
        for (y in 0 until height) {
            yPlane.position(y * yRowStride)
            for (x in 0 until width) {
                val rgb = argb[y * width + x]
                val r = (rgb shr 16) and 0xff
                val g = (rgb shr 8) and 0xff
                val b = rgb and 0xff
                var yVal = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yVal = yVal.coerceIn(0, 255)
                yPlane.put(yVal.toByte())
            }
        }
        
        // Stuff UV planes (Interleaved or Planar depending on Pixel Stride)
        val uvHeight = height / 2
        val uvWidth = width / 2
        for (y in 0 until uvHeight) {
            val uPos = y * uRowStride
            val vPos = y * vRowStride
            
            for (x in 0 until uvWidth) {
                val x0 = x * 2
                val y0 = y * 2
                val c00 = argb[y0 * width + x0]
                val c01 = argb[y0 * width + (x0 + 1).coerceAtMost(width - 1)]
                val c10 = argb[(y0 + 1).coerceAtMost(height - 1) * width + x0]
                val c11 = argb[(y0 + 1).coerceAtMost(height - 1) * width + (x0 + 1).coerceAtMost(width - 1)]
                
                val r = (((c00 shr 16) and 0xff) + ((c01 shr 16) and 0xff) + ((c10 shr 16) and 0xff) + ((c11 shr 16) and 0xff)) / 4
                val g = (((c00 shr 8) and 0xff) + ((c01 shr 8) and 0xff) + ((c10 shr 8) and 0xff) + ((c11 shr 8) and 0xff)) / 4
                val b = ((c00 and 0xff) + (c01 and 0xff) + (c10 and 0xff) + (c11 and 0xff)) / 4
                
                var uVal = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                var vVal = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                
                uVal = uVal.coerceIn(0, 255)
                vVal = vVal.coerceIn(0, 255)
                
                uPlane.position(uPos + x * uPixelStride)
                uPlane.put(uVal.toByte())
                
                vPlane.position(vPos + x * vPixelStride)
                vPlane.put(vVal.toByte())
            }
        }
    }
}

// Inline Wave Binary File metadata reader & Native Decoder
class WavFileInfo(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val pcmData: ByteArray
) {
    companion object {
        fun readWavFile(file: File): WavFileInfo? {
            if (!file.exists() || file.length() < 12) return null
            
            // For .wav files, try direct RIFF chunk parsing first for instant and accurate PCM extraction
            if (file.name.endsWith(".wav", ignoreCase = true)) {
                try {
                    val bytes = file.readBytes()
                    val direct = readWavFileFromBytes(bytes)
                    if (direct != null && direct.sampleRate > 0 && direct.channels in 1..8 && direct.pcmData.isNotEmpty()) {
                        return direct
                    }
                } catch (e: Exception) {
                    Log.d("WavReader", "Direct WAV parsing failed for ${file.name}, trying native decoder fallback", e)
                }
            }

            // Fallback: try native decoding (for mp3, m4a, ogg, etc.)
            try {
                val decoded = decodeAudioFileToPcm(file)
                if (decoded != null && decoded.sampleRate > 0 && decoded.channels in 1..8 && decoded.pcmData.isNotEmpty()) {
                    return decoded
                }
            } catch (e: Exception) {
                Log.d("WavReader", "Native decoding failed for ${file.name}", e)
            }

            return null
        }

        fun readWavFileFromBytes(bytes: ByteArray): WavFileInfo? {
            if (bytes.size < 12) return null
            try {
                val riff = String(bytes, 0, 4, Charsets.US_ASCII)
                val wave = String(bytes, 8, 4, Charsets.US_ASCII)
                if (riff != "RIFF" || wave != "WAVE") {
                    return null
                }

                var channels = 1
                var sampleRate = 44100
                var bitsPerSample = 16
                var pcmData: ByteArray? = null

                var offset = 12
                while (offset + 8 <= bytes.size) {
                    val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
                    val chunkSize = (bytes[offset + 4].toInt() and 0xff) or
                            ((bytes[offset + 5].toInt() and 0xff) shl 8) or
                            ((bytes[offset + 6].toInt() and 0xff) shl 16) or
                            ((bytes[offset + 7].toInt() and 0xff) shl 24)

                    val chunkDataOffset = offset + 8
                    if (chunkSize < 0 || chunkDataOffset + chunkSize > bytes.size) {
                        if (chunkId == "data" && chunkDataOffset < bytes.size) {
                            pcmData = bytes.copyOfRange(chunkDataOffset, bytes.size)
                        }
                        break
                    }

                    if (chunkId == "fmt " && chunkSize >= 14) {
                        channels = (bytes[chunkDataOffset + 2].toInt() and 0xff) or
                                ((bytes[chunkDataOffset + 3].toInt() and 0xff) shl 8)
                        sampleRate = (bytes[chunkDataOffset + 4].toInt() and 0xff) or
                                ((bytes[chunkDataOffset + 5].toInt() and 0xff) shl 8) or
                                ((bytes[chunkDataOffset + 6].toInt() and 0xff) shl 16) or
                                ((bytes[chunkDataOffset + 7].toInt() and 0xff) shl 24)
                        if (chunkSize >= 16) {
                            bitsPerSample = (bytes[chunkDataOffset + 14].toInt() and 0xff) or
                                    ((bytes[chunkDataOffset + 15].toInt() and 0xff) shl 8)
                        }
                    } else if (chunkId == "data") {
                        pcmData = bytes.copyOfRange(chunkDataOffset, chunkDataOffset + chunkSize)
                        break
                    }

                    val padding = if (chunkSize % 2 != 0) 1 else 0
                    offset += 8 + chunkSize + padding
                }

                if (pcmData == null || pcmData.isEmpty()) {
                    if (bytes.size > 44) {
                        pcmData = bytes.copyOfRange(44, bytes.size)
                    } else {
                        return null
                    }
                }

                return WavFileInfo(sampleRate, channels, bitsPerSample, pcmData)
            } catch (e: Exception) {
                Log.e("WavReader", "Failed parsing wave stream details from bytes", e)
                return null
            }
        }

        private fun decodeAudioFileToPcm(file: File): WavFileInfo? {
            val extractor = android.media.MediaExtractor()
            var codec: android.media.MediaCodec? = null
            try {
                extractor.setDataSource(file.absolutePath)
                var trackIndex = -1
                var format: android.media.MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(android.media.MediaFormat.KEY_MIME) ?: ""
                    if (mime.startsWith("audio/")) {
                        trackIndex = i
                        format = fmt
                        break
                    }
                }
                if (trackIndex < 0 || format == null) {
                    extractor.release()
                    return null
                }
                
                extractor.selectTrack(trackIndex)
                val mime = format.getString(android.media.MediaFormat.KEY_MIME) ?: ""
                codec = android.media.MediaCodec.createDecoderByType(mime)
                codec.configure(format, null, null, 0)
                codec.start()
                
                var sampleRate = if (format.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE)) {
                    try { format.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE) } catch (e: Exception) { 44100 }
                } else {
                    44100
                }
                var channels = if (format.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT)) {
                    try { format.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT) } catch (e: Exception) { 1 }
                } else {
                    1
                }
                val bitsPerSample = 16 // MediaCodec default output for audio decoders is 16-bit PCM
                
                val outputStream = java.io.ByteArrayOutputStream()
                val info = android.media.MediaCodec.BufferInfo()
                var sawInputEOS = false
                var sawOutputEOS = false
                
                var noOutputCounter = 0
                while (!sawOutputEOS && noOutputCounter < 200) {
                    if (!sawInputEOS) {
                        val inputBufferIndex = codec.dequeueInputBuffer(10000)
                        if (inputBufferIndex >= 0) {
                            val inputBuffer = codec.getInputBuffer(inputBufferIndex)!!
                            inputBuffer.clear()
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inputBufferIndex, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEOS = true
                            } else {
                                codec.queueInputBuffer(inputBufferIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    
                    val outputBufferIndex = codec.dequeueOutputBuffer(info, 10000)
                    if (outputBufferIndex >= 0) {
                        noOutputCounter = 0
                        val outputBuffer = codec.getOutputBuffer(outputBufferIndex)!!
                        outputBuffer.position(info.offset)
                        outputBuffer.limit(info.offset + info.size)
                        val chunk = ByteArray(info.size)
                        outputBuffer.get(chunk)
                        outputBuffer.clear()
                        outputStream.write(chunk)
                        codec.releaseOutputBuffer(outputBufferIndex, false)
                        if ((info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEOS = true
                        }
                    } else if (outputBufferIndex == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        noOutputCounter = 0
                        val newFormat = codec.outputFormat
                        if (newFormat.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = newFormat.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (newFormat.containsKey(android.media.MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = newFormat.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT)
                        }
                    } else {
                        if (sawInputEOS) {
                            noOutputCounter++
                        }
                    }
                }
                
                val pcmData = outputStream.toByteArray()
                Log.d("WavReader", "Natively decoded ${file.name} to raw PCM: size=${pcmData.size}, sampleRate=$sampleRate, channels=$channels")
                return WavFileInfo(sampleRate, channels, bitsPerSample, pcmData)
            } catch (e: Exception) {
                Log.e("WavReader", "Failed decoding audio file ${file.name} to PCM", e)
                return null
            } finally {
                try { codec?.stop(); codec?.release() } catch (e: Exception) {}
                try { extractor.release() } catch (e: Exception) {}
            }
        }
    }
}

// Ultra high-performance progressive video decoder providing 100% smooth, fluent real video frame extraction
class SequentialFrameDecoder(
    private val videoFile: File,
    private val targetWidth: Int,
    private val targetHeight: Int,
    private val isEnhanceVideo: Boolean = false
) {
    private var extractor: android.media.MediaExtractor? = null
    private var decoder: android.media.MediaCodec? = null
    private val bufferInfo = android.media.MediaCodec.BufferInfo()
    private var isEOS = false
    private var videoTrackIndex = -1
    private var outputFormat: android.media.MediaFormat? = null
    private var lastDecodedFrame: Bitmap? = null
    private var pixelArray: IntArray? = null
    private var yByteArray: ByteArray? = null
    private var uByteArray: ByteArray? = null
    private var vByteArray: ByteArray? = null
    private var reusableRawBitmap: Bitmap? = null
    private var reusableScaledBitmap: Bitmap? = null
    private var reusableScaledCanvas: Canvas? = null
    private val scalePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val scaledDstRect = Rect(0, 0, targetWidth, targetHeight)

    init {
        try {
            extractor = android.media.MediaExtractor()
            extractor!!.setDataSource(videoFile.absolutePath)
            val trackCount = extractor!!.trackCount
            for (i in 0 until trackCount) {
                val format = extractor!!.getTrackFormat(i)
                val mime = format.getString(android.media.MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/")) {
                    videoTrackIndex = i
                    extractor!!.selectTrack(i)
                    decoder = android.media.MediaCodec.createDecoderByType(mime)
                    decoder!!.configure(format, null, null, 0)
                    decoder!!.start()
                    break
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("SequentialDecoder", "Failed to initialize decoder: ${e.message}", e)
            release()
        }
    }

    fun getNextFrame(): Bitmap? {
        if (decoder == null || extractor == null || isEOS) {
            return lastDecodedFrame
        }
        var decodedBitmap: Bitmap? = null
        var attempts = 0
        val outputTimeoutUs = 2500L
        while (decodedBitmap == null && attempts < 50) {
            if (Thread.currentThread().isInterrupted) break
            attempts++
            if (!isEOS) {
                val inputIndex = try {
                    decoder!!.dequeueInputBuffer(0L)
                } catch (e: Exception) {
                    -1
                }
                if (inputIndex >= 0) {
                    try {
                        val inputBuffer = decoder!!.getInputBuffer(inputIndex)!!
                        var sampleSize = extractor!!.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            // Seamless loop: rewind extractor back to start position
                            extractor!!.seekTo(0, android.media.MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                            sampleSize = extractor!!.readSampleData(inputBuffer, 0)
                        }
                        if (sampleSize < 0) {
                            decoder!!.queueInputBuffer(inputIndex, 0, 0, 0, android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            isEOS = true
                        } else {
                            decoder!!.queueInputBuffer(inputIndex, 0, sampleSize, extractor!!.sampleTime, 0)
                            extractor!!.advance()
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("SequentialDecoder", "Error feeding input buffer", e)
                    }
                }
            }

            val outputIndex = try {
                decoder!!.dequeueOutputBuffer(bufferInfo, outputTimeoutUs)
            } catch (e: Exception) {
                -1
            }
            if (outputIndex >= 0) {
                if ((bufferInfo.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    isEOS = false
                    try {
                        extractor!!.seekTo(0, android.media.MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                        decoder!!.flush()
                    } catch (e: Exception) {}
                }
                if (bufferInfo.size > 0) {
                    decodedBitmap = getDecodedBitmap(outputIndex)
                }
                try {
                    decoder!!.releaseOutputBuffer(outputIndex, false)
                } catch (e: Exception) {}
            } else if (outputIndex == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                outputFormat = decoder!!.outputFormat
            }
        }

        if (decodedBitmap != null) {
            lastDecodedFrame = decodedBitmap
            return decodedBitmap
        }

        return lastDecodedFrame
    }

    private fun getDecodedBitmap(outputIndex: Int): Bitmap? {
        try {
            val image = decoder!!.getOutputImage(outputIndex) ?: return null
            val format = outputFormat ?: decoder!!.outputFormat
            val width = format.getInteger(android.media.MediaFormat.KEY_WIDTH)
            val height = format.getInteger(android.media.MediaFormat.KEY_HEIGHT)

            val rawBmp = imageToBitmap(image, width, height)
            image.close()
            if (rawBmp != null && (rawBmp.width != targetWidth || rawBmp.height != targetHeight)) {
                var scaled = reusableScaledBitmap
                if (scaled == null || scaled.isRecycled || scaled.width != targetWidth || scaled.height != targetHeight) {
                    try { scaled?.recycle() } catch (_: Throwable) {}
                    scaled = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                    reusableScaledBitmap = scaled
                    reusableScaledCanvas = Canvas(scaled)
                }
                reusableScaledCanvas?.drawBitmap(rawBmp, null, scaledDstRect, scalePaint)
                return scaled
            }
            return rawBmp
        } catch (e: Exception) {
            android.util.Log.e("SequentialDecoder", "Error converting frame to bitmap: ${e.message}", e)
            return null
        }
    }

    private fun imageToBitmap(image: android.media.Image, width: Int, height: Int): Bitmap? {
        try {
            val planes = image.planes
            val yPlane = planes[0]
            val uPlane = planes[1]
            val vPlane = planes[2]

            val yBuffer = yPlane.buffer
            val uBuffer = uPlane.buffer
            val vBuffer = vPlane.buffer

            val yRowStride = yPlane.rowStride
            val yPixelStride = yPlane.pixelStride
            val uRowStride = uPlane.rowStride
            val uPixelStride = uPlane.pixelStride
            val vRowStride = vPlane.rowStride
            val vPixelStride = vPlane.pixelStride

            val yRemaining = yBuffer.remaining()
            if (yByteArray == null || yByteArray!!.size < yRemaining) {
                yByteArray = ByteArray(yRemaining)
            }
            val yBytes = yByteArray!!
            yBuffer.get(yBytes, 0, yRemaining)

            val uRemaining = uBuffer.remaining()
            if (uByteArray == null || uByteArray!!.size < uRemaining) {
                uByteArray = ByteArray(uRemaining)
            }
            val uBytes = uByteArray!!
            uBuffer.get(uBytes, 0, uRemaining)

            val vRemaining = vBuffer.remaining()
            if (vByteArray == null || vByteArray!!.size < vRemaining) {
                vByteArray = ByteArray(vRemaining)
            }
            val vBytes = vByteArray!!
            vBuffer.get(vBytes, 0, vRemaining)

            val totalPixels = width * height
            if (pixelArray == null || pixelArray!!.size < totalPixels) {
                pixelArray = IntArray(totalPixels)
            }
            val pixels = pixelArray!!

            val processRows = { startY: Int, endY: Int ->
                for (y in startY until endY) {
                    val yRowStart = y * yRowStride
                    val uvRowStart = (y shr 1) * uRowStride
                    val vRowStart = (y shr 1) * vRowStride
                    val rowOffset = y * width
                    val isEdgeY = (y == 0 || y == height - 1)
                    val yUpStart = if (y > 0) (y - 1) * yRowStride else yRowStart
                    val yDownStart = if (y < height - 1) (y + 1) * yRowStride else yRowStart

                    for (x in 0 until width) {
                        val yIndex = yRowStart + x * yPixelStride
                        val uIndex = uvRowStart + (x shr 1) * uPixelStride
                        val vIndex = vRowStart + (x shr 1) * vPixelStride

                        val rawY = if (yIndex in 0 until yRemaining) (yBytes[yIndex].toInt() and 0xFF) else 0
                        val rawU = (if (uIndex in 0 until uRemaining) (uBytes[uIndex].toInt() and 0xFF) else 128) - 128
                        val rawV = (if (vIndex in 0 until vRemaining) (vBytes[vIndex].toInt() and 0xFF) else 128) - 128

                        val yVal: Int
                        val uVal: Int
                        val vVal: Int

                        if (isEnhanceVideo) {
                            val yValSharp = if (!isEdgeY && x > 0 && x < width - 1) {
                                val yL = yBytes[yRowStart + (x - 1) * yPixelStride].toInt() and 0xFF
                                val yR = yBytes[yRowStart + (x + 1) * yPixelStride].toInt() and 0xFF
                                val yU = yBytes[yUpStart + x * yPixelStride].toInt() and 0xFF
                                val yD = yBytes[yDownStart + x * yPixelStride].toInt() and 0xFF
                                val deltaY = (4 * rawY - yL - yR - yU - yD).coerceIn(-64, 64)
                                (rawY + ((deltaY * 115) shr 8)).coerceIn(0, 255)
                            } else {
                                rawY
                            }
                            yVal = if (yValSharp < 128) {
                                (yValSharp * yValSharp / 135).coerceIn(0, 255)
                            } else {
                                (255 - ((255 - yValSharp) * (255 - yValSharp) / 135)).coerceIn(0, 255)
                            }
                            uVal = ((rawU * 294) shr 8).coerceIn(-128, 127)
                            vVal = ((rawV * 294) shr 8).coerceIn(-128, 127)
                        } else {
                            yVal = rawY
                            uVal = rawU
                            vVal = rawV
                        }

                        // Fixed-point integer BT.601 YUV -> RGB (avoids 6M+ Float multiplies/sec)
                        val r = (yVal + ((351 * vVal) shr 8)).coerceIn(0, 255)
                        val g = (yVal - ((86 * uVal + 179 * vVal) shr 8)).coerceIn(0, 255)
                        val b = (yVal + ((443 * uVal) shr 8)).coerceIn(0, 255)

                        pixels[rowOffset + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }

            if (height >= 128) {
                val numThreads = 4
                val rowsPerBand = height / numThreads
                val futures = ArrayList<java.util.concurrent.Future<*>>(numThreads - 1)
                for (t in 1 until numThreads) {
                    val startY = t * rowsPerBand
                    val endY = if (t == numThreads - 1) height else (t + 1) * rowsPerBand
                    futures.add(ReelVideoCompiler.yuvThreadPool.submit {
                        processRows(startY, endY)
                    })
                }
                processRows(0, rowsPerBand)
                for (f in futures) {
                    f.get()
                }
            } else {
                processRows(0, height)
            }

            var targetRaw = reusableRawBitmap
            if (targetRaw == null || targetRaw.isRecycled || targetRaw.width != width || targetRaw.height != height) {
                try { targetRaw?.recycle() } catch (_: Throwable) {}
                targetRaw = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                reusableRawBitmap = targetRaw
            }
            targetRaw.setPixels(pixels, 0, width, 0, 0, width, height)
            return targetRaw
        } catch (e: Exception) {
            android.util.Log.e("SequentialDecoder", "Error converting YUV directly to Bitmap: ${e.message}", e)
            return null
        }
    }

    fun release() {
        lastDecodedFrame = null
        try {
            reusableScaledBitmap?.let { if (!it.isRecycled) it.recycle() }
            reusableScaledBitmap = null
        } catch (_: Exception) {}
        reusableScaledCanvas = null
        try {
            reusableRawBitmap?.let { if (!it.isRecycled) it.recycle() }
            reusableRawBitmap = null
        } catch (_: Exception) {}
        try {
            decoder?.stop()
        } catch (_: Exception) {}
        try {
            decoder?.release()
        } catch (_: Exception) {}
        decoder = null

        try {
            extractor?.release()
        } catch (_: Exception) {}
        extractor = null
        pixelArray = null
        yByteArray = null
        uByteArray = null
        vByteArray = null
    }
}
