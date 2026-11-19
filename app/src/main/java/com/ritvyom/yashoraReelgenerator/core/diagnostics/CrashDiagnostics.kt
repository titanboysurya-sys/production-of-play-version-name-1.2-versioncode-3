package com.ritvyom.yashoraReelgenerator.core.diagnostics

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.ritvyom.yashoraReelgenerator.BuildConfig
import com.ritvyom.yashoraReelgenerator.presentation.components.isRunningOnCloudEmulator

/**
 * Production-safe wrapper around Firebase Crashlytics.
 * Automatically tracks fatal crashes, non-fatal runtime errors, and sanitized diagnostic
 * breadcrumbs while ensuring zero crashes when FirebaseApp is uninitialized or running
 * inside ephemeral cloud emulators.
 */
object CrashDiagnostics {
    private const val TAG = "CrashDiagnostics"

    @Volatile
    private var isInitialized = false

    @Volatile
    private var isCollectionActive = false

    fun initialize(context: Context) {
        try {
            if (isRunningOnCloudEmulator()) {
                isCollectionActive = false
                try {
                    if (FirebaseApp.getApps(context.applicationContext).isNotEmpty()) {
                        FirebaseCrashlytics.getInstance().isCrashlyticsCollectionEnabled = false
                    }
                } catch (_: Throwable) {}
                isInitialized = true
                return
            }

            if (FirebaseApp.getApps(context.applicationContext).isEmpty()) {
                Log.w(TAG, "FirebaseApp not initialized; Crashlytics deferred.")
                return
            }

            val crashlytics = FirebaseCrashlytics.getInstance()
            crashlytics.isCrashlyticsCollectionEnabled = true
            crashlytics.setCustomKey("app_version_name", BuildConfig.VERSION_NAME)
            crashlytics.setCustomKey("app_version_code", BuildConfig.VERSION_CODE)
            crashlytics.setCustomKey("build_type", BuildConfig.BUILD_TYPE)

            isCollectionActive = true
            isInitialized = true
            crashlytics.log("Yashora session initialized (${BuildConfig.VERSION_NAME}/${BuildConfig.VERSION_CODE})")
        } catch (t: Throwable) {
            isCollectionActive = false
            Log.w(TAG, "Crashlytics initialization skipped safely: ${t.message}")
        }
    }

    fun setUserId(uid: String?) {
        if (!isCollectionActive) return
        try {
            FirebaseCrashlytics.getInstance().setUserId(uid?.trim().orEmpty())
        } catch (_: Throwable) {}
    }

    fun setCustomKey(key: String, value: String) {
        if (!isCollectionActive || key.isBlank()) return
        try {
            FirebaseCrashlytics.getInstance().setCustomKey(key, value.take(256))
        } catch (_: Throwable) {}
    }

    fun setCustomKey(key: String, value: Boolean) {
        if (!isCollectionActive || key.isBlank()) return
        try {
            FirebaseCrashlytics.getInstance().setCustomKey(key, value)
        } catch (_: Throwable) {}
    }

    fun setCustomKey(key: String, value: Int) {
        if (!isCollectionActive || key.isBlank()) return
        try {
            FirebaseCrashlytics.getInstance().setCustomKey(key, value)
        } catch (_: Throwable) {}
    }

    fun logBreadcrumb(tag: String, message: String) {
        if (!isCollectionActive) return
        try {
            FirebaseCrashlytics.getInstance().log("[$tag] ${message.take(512)}")
        } catch (_: Throwable) {}
    }

    fun recordNonFatal(
        tag: String,
        throwable: Throwable,
        contextKeys: Map<String, String> = emptyMap()
    ) {
        if (!isCollectionActive) return
        try {
            val crashlytics = FirebaseCrashlytics.getInstance()
            crashlytics.setCustomKey("last_error_area", tag.take(100))
            contextKeys.forEach { (k, v) ->
                if (k.isNotBlank()) {
                    crashlytics.setCustomKey(k.take(64), v.take(256))
                }
            }
            crashlytics.log("[$tag] Non-fatal: ${throwable.javaClass.simpleName}: ${throwable.message?.take(256)}")
            crashlytics.recordException(throwable)
        } catch (_: Throwable) {}
    }
}
