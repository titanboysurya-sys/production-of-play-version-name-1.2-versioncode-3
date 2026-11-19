package com.ritvyom.yashoraReelgenerator.presentation.utils

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import com.google.android.play.core.review.ReviewManagerFactory
import com.ritvyom.yashoraReelgenerator.core.diagnostics.CrashDiagnostics
import com.ritvyom.yashoraReelgenerator.presentation.components.isRunningOnCloudEmulator

/**
 * Coordinates Google Play In-App Review prompts cleanly and non-intrusively.
 * Triggers after the user successfully exports their first video, while enforcing a
 * multi-week client-side cooldown alongside Google Play's internal display quota.
 */
object InAppReviewManager {
    private const val TAG = "InAppReviewManager"
    private const val PREFS_NAME = "yashora_in_app_review_prefs"
    private const val KEY_SUCCESSFUL_EXPORT_COUNT = "successful_export_count"
    private const val KEY_LAST_REVIEW_REQUEST_AT_MS = "last_review_request_at_ms"
    private const val MIN_COOLDOWN_BETWEEN_PROMPTS_MS = 30L * 24L * 60L * 60L * 1000L // 30 days

    @Volatile
    private var requestedInCurrentSession = false

    fun findActivity(context: Context): Activity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    /**
     * Records a successful video export and launches the native Google Play In-App Review
     * flow if eligible (starting from the user's very first successful export).
     */
    fun onVideoExportSucceededAndRequestReviewIfEligible(context: Context) {
        if (isRunningOnCloudEmulator()) return

        val appContext = context.applicationContext
        val prefs = try {
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        } catch (_: Throwable) {
            return
        }

        val newCount = prefs.getInt(KEY_SUCCESSFUL_EXPORT_COUNT, 0) + 1
        prefs.edit().putInt(KEY_SUCCESSFUL_EXPORT_COUNT, newCount).apply()

        if (requestedInCurrentSession || newCount < 1) return

        val nowMs = System.currentTimeMillis()
        val lastRequestedAt = prefs.getLong(KEY_LAST_REVIEW_REQUEST_AT_MS, 0L)
        if (lastRequestedAt > 0L && (nowMs - lastRequestedAt) < MIN_COOLDOWN_BETWEEN_PROMPTS_MS) {
            return
        }

        val activity = findActivity(context)
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            return
        }

        requestedInCurrentSession = true

        try {
            val reviewManager = ReviewManagerFactory.create(appContext)
            reviewManager.requestReviewFlow().addOnCompleteListener { requestTask ->
                if (!requestTask.isSuccessful) {
                    Log.d(TAG, "In-App Review flow unavailable: ${requestTask.exception?.message}")
                    return@addOnCompleteListener
                }

                if (activity.isFinishing || activity.isDestroyed) {
                    return@addOnCompleteListener
                }

                val reviewInfo = requestTask.result ?: return@addOnCompleteListener
                reviewManager.launchReviewFlow(activity, reviewInfo)
                    .addOnCompleteListener { launchTask ->
                        prefs.edit().putLong(KEY_LAST_REVIEW_REQUEST_AT_MS, System.currentTimeMillis()).apply()
                        CrashDiagnostics.logBreadcrumb(
                            "InAppReview",
                            "Flow completed (exportCount=$newCount, success=${launchTask.isSuccessful})"
                        )
                    }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Skipped In-App Review request safely: ${t.message}")
        }
    }
}
