package com.ritvyom.yashoraReelgenerator.engine

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.util.Log

/**
 * Probes the device's hardware media codecs, OpenGL ES capabilities, and memory limits.
 * Enables automatic fallback selection (e.g. HEVC -> AVC, 4K -> 1080p -> 720p).
 */
object DeviceCapabilityDetector {

    private const val TAG = "DeviceCapabilities"

    data class DeviceCapabilities(
        val supportsHardwareAvcEncoder: Boolean,
        val supportsHardwareHevcEncoder: Boolean,
        val maxAvcWidth: Int,
        val maxAvcHeight: Int,
        val supports4KExport: Boolean,
        val supports1080pExport: Boolean,
        val maxMemoryMb: Int,
        val isLowRamDevice: Boolean,
        val openGlVersionMajor: Int,
        val openGlRenderer: String,
        val openGlVendor: String
    )

    private var cachedCapabilities: DeviceCapabilities? = null

    fun getCapabilities(context: Context): DeviceCapabilities {
        cachedCapabilities?.let { return it }

        var hasAvcEnc = false
        var hasHevcEnc = false
        var maxAvcW = 1920
        var maxAvcH = 1080

        try {
            val codecList = MediaCodecList(MediaCodecList.ALL_CODECS)
            for (info in codecList.codecInfos) {
                if (!info.isEncoder) continue
                for (type in info.supportedTypes) {
                    if (type.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true)) {
                        hasAvcEnc = true
                        try {
                            val caps = info.getCapabilitiesForType(type)?.videoCapabilities
                            val maxWidth = caps?.supportedWidths?.upper ?: 1920
                            val maxHeight = caps?.supportedHeights?.upper ?: 1080
                            if (maxWidth > maxAvcW) maxAvcW = maxWidth
                            if (maxHeight > maxAvcH) maxAvcH = maxHeight
                        } catch (_: Exception) {}
                    }
                    if (type.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true)) {
                        hasHevcEnc = true
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error probing MediaCodecList", e)
            hasAvcEnc = true
        }

        // Memory probe
        val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val maxMemMb = actManager?.memoryClass ?: 256
        val isLowRam = actManager?.isLowRamDevice ?: false

        // OpenGL probe
        val (glMajor, glRenderer, glVendor) = probeOpenGlContext()

        val supports4K = (maxAvcW >= 3840 && maxAvcH >= 2160) || (maxAvcW >= 2160 && maxAvcH >= 3840)
        val supports1080p = (maxAvcW >= 1920 && maxAvcH >= 1080) || (maxAvcW >= 1080 && maxAvcH >= 1920)

        val result = DeviceCapabilities(
            supportsHardwareAvcEncoder = hasAvcEnc,
            supportsHardwareHevcEncoder = hasHevcEnc,
            maxAvcWidth = maxAvcW,
            maxAvcHeight = maxAvcH,
            supports4KExport = supports4K && !isLowRam,
            supports1080pExport = supports1080p,
            maxMemoryMb = maxMemMb,
            isLowRamDevice = isLowRam,
            openGlVersionMajor = glMajor,
            openGlRenderer = glRenderer,
            openGlVendor = glVendor
        )
        cachedCapabilities = result
        Log.i(TAG, "Probed capabilities: AVC Enc=$hasAvcEnc, HEVC Enc=$hasHevcEnc, Max Dim=${maxAvcW}x$maxAvcH, 4K=$supports4K, Mem=${maxMemMb}MB, GL=$glMajor")
        return result
    }

    fun computeExportDimensions(resolution: String, aspectRatio: String = "9:16"): Pair<Int, Int> {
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

    /**
     * Returns only export resolutions genuinely supported by this device's H.264/AVC encoder
     * and memory headroom for the active aspect ratio (capped at 4K UHD max; 8K is excluded).
     */
    fun getSupportedExportResolutions(context: Context, aspectRatio: String = "9:16"): List<String> {
        val baseline = listOf("360p", "480p", "540p", "720p")
        val caps = getCapabilities(context)
        val actManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        try {
            actManager?.getMemoryInfo(memInfo)
        } catch (_: Throwable) {}
        val totalRamMb = if (memInfo.totalMem > 0L) (memInfo.totalMem / (1024L * 1024L)).toInt() else 4096

        val avcCapabilitiesList = try {
            val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val hwCaps = codecList.codecInfos
                .filter { info ->
                    info.isEncoder &&
                        !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                        !info.name.startsWith("c2.android.", ignoreCase = true) &&
                        info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }
                }
                .mapNotNull { info ->
                    try {
                        info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
                    } catch (_: Throwable) {
                        null
                    }
                }
            hwCaps.ifEmpty {
                codecList.codecInfos
                    .filter { info ->
                        info.isEncoder &&
                            info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }
                    }
                    .mapNotNull { info ->
                        try {
                            info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
                        } catch (_: Throwable) {
                            null
                        }
                    }
            }
        } catch (_: Throwable) {
            emptyList()
        }

        fun encoderSupports(res: String): Boolean {
            val (w, h) = computeExportDimensions(res, aspectRatio)
            // Enforce realistic RAM bounds for full-frame ARGB_8888 rendering + MediaCodec buffers
            when (res) {
                "2K" -> if (caps.isLowRamDevice || totalRamMb < 2500 || caps.maxMemoryMb < 192) return false
                "4K" -> if (caps.isLowRamDevice || totalRamMb < 4500 || caps.maxMemoryMb < 256) return false
            }
            if (avcCapabilitiesList.isNotEmpty()) {
                return avcCapabilitiesList.any { vc ->
                    try {
                        vc.isSizeSupported(w, h)
                    } catch (_: Throwable) {
                        false
                    }
                }
            }
            return when (res) {
                "1080p" -> caps.supports1080pExport
                "2K" -> (caps.maxAvcWidth >= w && caps.maxAvcHeight >= h)
                "4K" -> caps.supports4KExport && (caps.maxAvcWidth >= w && caps.maxAvcHeight >= h)
                else -> true
            }
        }

        val supported = baseline.toMutableList()
        if (encoderSupports("1080p")) supported.add("1080p")
        if (encoderSupports("2K")) supported.add("2K")
        if (encoderSupports("4K")) supported.add("4K")
        return supported
    }

    fun clampToSupportedResolution(
        context: Context,
        requested: String,
        aspectRatio: String = "9:16"
    ): String {
        val supported = getSupportedExportResolutions(context, aspectRatio)
        if (requested in supported) return requested
        return when {
            requested.equals("8K", ignoreCase = true) || requested.equals("4K", ignoreCase = true) ->
                supported.lastOrNull { it in listOf("4K", "2K", "1080p", "720p") } ?: "720p"
            requested.equals("2K", ignoreCase = true) ->
                supported.lastOrNull { it in listOf("2K", "1080p", "720p") } ?: "720p"
            else -> if ("1080p" in supported) "1080p" else "720p"
        }
    }

    private fun probeOpenGlContext(): Triple<Int, String, String> {
        try {
            val dpy: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val vers = IntArray(2)
            EGL14.eglInitialize(dpy, vers, 0, vers, 1)

            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            EGL14.eglChooseConfig(dpy, configAttribs, 0, configs, 0, 1, numConfigs, 0)

            val pbufferAttribs = intArrayOf(
                EGL14.EGL_WIDTH, 1,
                EGL14.EGL_HEIGHT, 1,
                EGL14.EGL_NONE
            )
            val surf: EGLSurface = EGL14.eglCreatePbufferSurface(dpy, configs[0], pbufferAttribs, 0)
            val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            val ctx: EGLContext = EGL14.eglCreateContext(dpy, configs[0], EGL14.EGL_NO_CONTEXT, contextAttribs, 0)

            EGL14.eglMakeCurrent(dpy, surf, surf, ctx)
            val renderer = GLES20.glGetString(GLES20.GL_RENDERER) ?: "Generic GPU"
            val vendor = GLES20.glGetString(GLES20.GL_VENDOR) ?: "Android OpenGLES"

            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(dpy, surf)
            EGL14.eglDestroyContext(dpy, ctx)
            EGL14.eglTerminate(dpy)

            return Triple(vers[0], renderer, vendor)
        } catch (e: Exception) {
            Log.w(TAG, "Could not probe EGL context directly", e)
            return Triple(2, "Default GPU", "Android")
        }
    }
}
