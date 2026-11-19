package com.ritvyom.yashoraReelgenerator.data.local

import android.content.Context
import android.media.MediaMetadataRetriever
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Result of video segment integrity verification.
 */
data class VideoIntegrityResult(
    val isValid: Boolean,
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val fileSizeBytes: Long = 0L,
    val mimeType: String? = null,
    val errorMessage: String? = null
)

/**
 * Dedicated File Storage Manager that uses Android's cache directory (context.cacheDir)
 * to save and manage fetched MP4 video segments.
 *
 * Verifies file container integrity and playable stream validity via MediaMetadataRetriever
 * BEFORE playback, preventing black screen rendering glitches, corrupt frames, and player crashes.
 */
class Mp4SegmentStorageManager(private val context: Context) {

    companion object {
        private const val TAG = "Mp4SegmentStorageMgr"
        private const val SEGMENTS_CACHE_DIR_NAME = "mp4_segments"
        private const val MIN_VALID_MP4_BYTES = 15_000L // Real MP4 clips are at least 15KB
        private const val MAX_CACHE_SIZE_BYTES = 350L * 1024L * 1024L // 350 MB default cap

        @Volatile
        private var INSTANCE: Mp4SegmentStorageManager? = null

        fun getInstance(context: Context): Mp4SegmentStorageManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Mp4SegmentStorageManager(context.applicationContext).also { INSTANCE = it }
            }
        }

        /**
         * Quick static MD5 generator for consistent cache file naming.
         */
        fun generateCacheKey(urlOrIdentifier: String): String {
            val safe = urlOrIdentifier.trim()
            return try {
                val digest = MessageDigest.getInstance("MD5")
                val hash = digest.digest(safe.toByteArray(Charsets.UTF_8))
                hash.joinToString("") { "%02x".format(it) }
            } catch (e: Exception) {
                safe.hashCode().toString()
            }
        }
    }

    /**
     * Dedicated cache directory for storing downloaded MP4 video segments.
     * Uses context.cacheDir/mp4_segments so system cache management policies apply cleanly.
     */
    val segmentCacheDir: File
        get() {
            val dir = File(context.filesDir, "YashoraPermanentMedia/$SEGMENTS_CACHE_DIR_NAME")
            if (!dir.exists()) {
                dir.mkdirs()
            }
            return dir
        }

    /**
     * Secondary fallback directories to inspect if media was previously saved there.
     */
    private val secondaryMediaDirs: List<File>
        get() = listOfNotNull(
            context.getExternalFilesDir("YashoraLocalMedia"),
            File(context.filesDir, "YashoraLocalMedia"),
            File(context.filesDir, "YashoraPermanentMedia"),
            File(context.cacheDir, "mp4_segments"),
            File(context.cacheDir, "YashoraLocalMedia")
        )

    private val defaultClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Comprehensive integrity verification for an MP4 file before sending it to VideoView or player.
     *
     * 1. Checks file existence, accessibility, and minimum size.
     * 2. Checks MP4 container box header (ftyp/moov/mdat) to reject HTML error pages or garbage.
     * 3. Uses Android's MediaMetadataRetriever to confirm valid video track, duration > 0, and non-zero dimensions.
     * 4. Optionally deletes the corrupted file automatically to prevent sticky playback loops.
     */
    fun verifyVideoIntegrity(file: File, deleteIfCorrupted: Boolean = false): VideoIntegrityResult {
        if (!file.exists()) {
            return VideoIntegrityResult(isValid = false, errorMessage = "File does not exist: ${file.absolutePath}")
        }

        if (!file.isFile || !file.canRead()) {
            return VideoIntegrityResult(isValid = false, errorMessage = "File is not readable: ${file.absolutePath}")
        }

        val length = file.length()
        if (length < MIN_VALID_MP4_BYTES) {
            val msg = "File size ($length bytes) is below minimum required MP4 threshold ($MIN_VALID_MP4_BYTES bytes)"
            Log.w(TAG, msg)
            if (deleteIfCorrupted) {
                try { file.delete() } catch (e: Exception) { Log.e(TAG, "Failed deleting truncated file", e) }
            }
            return VideoIntegrityResult(isValid = false, fileSizeBytes = length, errorMessage = msg)
        }

        // --- Step 2: Binary ISO Base Media Header Check (MP4 Box Format) ---
        if (!hasValidMp4BoxHeader(file)) {
            val msg = "File header does not contain valid MP4 ISO box structure (likely HTML error or corrupted payload)"
            Log.w(TAG, "$msg: ${file.absolutePath}")
            if (deleteIfCorrupted) {
                try { file.delete() } catch (e: Exception) { Log.e(TAG, "Failed deleting non-MP4 binary file", e) }
            }
            return VideoIntegrityResult(isValid = false, fileSizeBytes = length, errorMessage = msg)
        }

        // --- Step 3: Deep inspection via MediaMetadataRetriever ---
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
            val durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val widthStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val heightStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val mimeType = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)

            val durationMs = durationStr?.toLongOrNull() ?: 0L
            val width = widthStr?.toIntOrNull() ?: 0
            val height = heightStr?.toIntOrNull() ?: 0

            val isValidVideo = (hasVideo.equals("yes", ignoreCase = true) || hasVideo == "1") &&
                    durationMs > 100L &&
                    width > 0 &&
                    height > 0

            if (isValidVideo) {
                Log.d(TAG, "Integrity verified: ${file.name} (${width}x${height}, ${durationMs}ms, $length bytes)")
                VideoIntegrityResult(
                    isValid = true,
                    durationMs = durationMs,
                    width = width,
                    height = height,
                    fileSizeBytes = length,
                    mimeType = mimeType ?: "video/mp4"
                )
            } else {
                val msg = "Metadata inspection failed: hasVideo=$hasVideo duration=${durationMs}ms dims=${width}x${height}"
                Log.w(TAG, "$msg on ${file.absolutePath}")
                if (deleteIfCorrupted) {
                    try { file.delete() } catch (e: Exception) {}
                }
                VideoIntegrityResult(
                    isValid = false,
                    durationMs = durationMs,
                    width = width,
                    height = height,
                    fileSizeBytes = length,
                    errorMessage = msg
                )
            }
        } catch (e: Exception) {
            val msg = "MediaMetadataRetriever threw exception: ${e.message}"
            Log.w(TAG, "$msg on file ${file.absolutePath}")
            if (deleteIfCorrupted) {
                try { file.delete() } catch (delEx: Exception) {}
            }
            VideoIntegrityResult(isValid = false, fileSizeBytes = length, errorMessage = msg)
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // Ignore release errors
            }
        }
    }

    /**
     * Validates that the file begins with standard ISO Base Media (MP4) box signatures.
     * Rejects ASCII/HTML error pages like "<!DOCTYPE html>" or "{\"error\":...".
     */
    private fun hasValidMp4BoxHeader(file: File): Boolean {
        return try {
            FileInputStream(file).use { input ->
                val header = ByteArray(64)
                val bytesRead = input.read(header)
                if (bytesRead < 16) return false

                // If first characters look like text or HTML, it's definitely not an MP4
                val prefixString = String(header, 0, minOf(bytesRead, 16), Charsets.US_ASCII).lowercase()
                if (prefixString.contains("<html") || prefixString.contains("<!doc") || prefixString.contains("{\"error") || prefixString.contains("<error")) {
                    return false
                }

                // MP4 box type at bytes 4..7
                val boxType = String(header, 4, 4, Charsets.US_ASCII)
                val validBoxes = setOf("ftyp", "moov", "mdat", "free", "wide", "skip")
                if (validBoxes.contains(boxType.lowercase())) {
                    return true
                }

                // Check for ftyp within the first 32 bytes (some encoders place a small empty atom first)
                for (i in 0 until (bytesRead - 4)) {
                    if (header[i] == 'f'.code.toByte() &&
                        header[i + 1] == 't'.code.toByte() &&
                        header[i + 2] == 'y'.code.toByte() &&
                        header[i + 3] == 'p'.code.toByte()
                    ) {
                        return true
                    }
                }
                false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error checking MP4 box header", e)
            false
        }
    }

    /**
     * Checks if a segment for the specified URL or identifier is already cached and valid.
     */
    fun isSegmentCachedAndValid(urlOrIdentifier: String): Boolean {
        val cached = getCachedSegment(urlOrIdentifier)
        return cached != null
    }

    /**
     * Resolves an existing, verified cached MP4 segment file for the given URL or identifier.
     * Returns null if not cached or if the existing file failed integrity checks.
     */
    fun getCachedSegment(urlOrIdentifier: String): File? {
        if (urlOrIdentifier.isBlank()) return null

        // 1. If it's already a local path, verify directly
        if (urlOrIdentifier.startsWith("/") || urlOrIdentifier.startsWith("file://")) {
            val localPath = urlOrIdentifier.removePrefix("file://")
            val directFile = File(localPath)
            if (directFile.exists()) {
                val integrity = verifyVideoIntegrity(directFile, deleteIfCorrupted = false)
                return if (integrity.isValid) directFile else null
            }
        }

        val cacheKey = generateCacheKey(urlOrIdentifier)

        // 2. Look in the primary cache directory (cacheDir/mp4_segments)
        val segmentFile = File(segmentCacheDir, "$cacheKey.mp4")
        if (segmentFile.exists()) {
            val integrity = verifyVideoIntegrity(segmentFile, deleteIfCorrupted = false)
            if (integrity.isValid) {
                return segmentFile
            }
        }

        // 3. Look in secondary legacy directories and copy to cache directory if valid
        for (secDir in secondaryMediaDirs) {
            if (!secDir.exists()) continue
            val candidate = File(secDir, "$cacheKey.mp4")
            if (candidate.exists()) {
                val integrity = verifyVideoIntegrity(candidate, deleteIfCorrupted = false)
                if (integrity.isValid) {
                    try {
                        candidate.copyTo(segmentFile, overwrite = true)
                        return segmentFile
                    } catch (e: Exception) {
                        return candidate
                    }
                }
            }
        }

        return null
    }

    /**
     * Saves an MP4 segment from an InputStream into the cache directory.
     * Writes first to a temporary file, validates file integrity, and renames atomically upon success.
     */
    fun saveSegmentStream(urlOrIdentifier: String, inputStream: InputStream): File? {
        val cacheKey = generateCacheKey(urlOrIdentifier)
        val tempFile = File(segmentCacheDir, "tmp_${cacheKey}_${UUID.randomUUID()}.tmp")
        val finalFile = File(segmentCacheDir, "$cacheKey.mp4")

        return try {
            FileOutputStream(tempFile).use { out ->
                inputStream.copyTo(out)
                out.flush()
                out.fd.sync()
            }

            val integrity = verifyVideoIntegrity(tempFile, deleteIfCorrupted = true)
            if (!integrity.isValid) {
                Log.w(TAG, "Streamed segment failed integrity check: ${integrity.errorMessage}")
                null
            } else {
                if (tempFile.renameTo(finalFile)) {
                    Log.i(TAG, "Saved and verified MP4 segment: ${finalFile.absolutePath}")
                    enforceCacheSizeCap()
                    finalFile
                } else {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                    enforceCacheSizeCap()
                    finalFile
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving segment stream for $urlOrIdentifier", e)
            if (tempFile.exists()) tempFile.delete()
            null
        }
    }

    /**
     * Fetches an MP4 segment from a remote URL and caches it in cacheDir/mp4_segments,
     * ensuring it is fully downloaded and verified before returning the File.
     */
    fun fetchAndCacheSegment(url: String, client: OkHttpClient? = null): File? {
        val cached = getCachedSegment(url)
        if (cached != null) {
            return cached
        }

        val safeUrl = if (url.startsWith("http://")) url.replace("http://", "https://") else url
        val httpClient = client ?: defaultClient

        val userAgent = when {
            safeUrl.contains("nekos.best", ignoreCase = true) ->
                "YashoraReelGenerator (Ritvyom@gmail.com)"
            safeUrl.contains("wikimedia.org", ignoreCase = true) || safeUrl.contains("wikipedia.org", ignoreCase = true) ->
                "YashoraReelGenerator/2.0 (https://ai.studio; yashoratechnologies@gmail.com) Android/14 OkHttp/4.12"
            else ->
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        }

        val request = Request.Builder()
            .url(safeUrl)
            .header("User-Agent", userAgent)
            .header("Accept", "video/mp4,video/*,*/*")
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.e(TAG, "HTTP error ${response.code} fetching MP4 segment from $safeUrl")
                    return null
                }
                val body = response.body ?: return null
                saveSegmentStream(safeUrl, body.byteStream())
            }
        } catch (e: Exception) {
            Log.e(TAG, "Network exception fetching segment from $safeUrl", e)
            null
        }
    }

    /**
     * Convenience method to resolve any URL or local path to a validated, playable File.
     * If un-cached remote URL, attempts download and validation.
     */
    fun getOrFetchValidSegment(urlOrPath: String, client: OkHttpClient? = null): File? {
        val existing = getCachedSegment(urlOrPath)
        if (existing != null) return existing

        if (urlOrPath.startsWith("http://") || urlOrPath.startsWith("https://")) {
            return fetchAndCacheSegment(urlOrPath, client)
        }
        return null
    }

    /**
     * Calculates the total size of all cached MP4 segments in bytes.
     */
    fun getCacheSizeBytes(): Long {
        val files = segmentCacheDir.listFiles() ?: return 0L
        return files.filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * Enforces the cache storage cap by removing the oldest accessed/modified segments.
     */
    fun enforceCacheSizeCap(maxBytes: Long = MAX_CACHE_SIZE_BYTES) {
        try {
            val files = segmentCacheDir.listFiles() ?: return
            var currentSize = files.filter { it.isFile }.sumOf { it.length() }
            if (currentSize <= maxBytes) return

            // Sort files by last modified time (oldest first)
            val sortedFiles = files.filter { it.isFile && !it.name.endsWith(".tmp") }
                .sortedBy { it.lastModified() }

            for (file in sortedFiles) {
                if (currentSize <= maxBytes) break
                val len = file.length()
                if (file.delete()) {
                    currentSize -= len
                    Log.d(TAG, "Pruned old cached segment to respect size cap: ${file.name}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error enforcing segment cache size cap", e)
        }
    }

    /**
     * Clears all cached MP4 segments.
     */
    fun clearSegmentCache(): Boolean {
        return try {
            val files = segmentCacheDir.listFiles() ?: return true
            var allDeleted = true
            for (file in files) {
                if (!file.delete()) {
                    allDeleted = false
                }
            }
            Log.i(TAG, "Segment cache cleared. Success: $allDeleted")
            allDeleted
        } catch (e: Exception) {
            Log.e(TAG, "Error clearing segment cache", e)
            false
        }
    }
}
