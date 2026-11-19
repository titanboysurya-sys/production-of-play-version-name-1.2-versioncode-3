package com.ritvyom.yashoraReelgenerator

import android.app.Application
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import okhttp3.OkHttpClient
import com.ritvyom.yashoraReelgenerator.data.local.AppDatabase
import com.ritvyom.yashoraReelgenerator.data.local.PreferencesManager
import com.ritvyom.yashoraReelgenerator.data.remote.GeminiService
import com.ritvyom.yashoraReelgenerator.data.repository.ProjectRepository
import com.ritvyom.yashoraReelgenerator.data.repository.ScriptRepository
import com.google.firebase.FirebaseApp
import java.util.concurrent.Executors

class YashoraApplication : Application(), ImageLoaderFactory {

    companion object {
        private var instance: YashoraApplication? = null
        fun getInstance(): YashoraApplication? = instance
    }

    override fun newImageLoader(): ImageLoader {
        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val urlStr = original.url.toString()
                val ua = when {
                    urlStr.contains("nekos.best", ignoreCase = true) ->
                        "YashoraReelGenerator (Ritvyom@gmail.com)"
                    urlStr.contains("wikimedia.org", ignoreCase = true) || urlStr.contains("wikipedia.org", ignoreCase = true) ->
                        "YashoraReelGenerator/2.0 (https://ai.studio; yashoratechnologies@gmail.com) Android/14 OkHttp/4.12"
                    else ->
                        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                }
                val request = original.newBuilder()
                    .header("User-Agent", ua)
                    .build()
                chain.proceed(request)
            }
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(okHttpClient)
            .crossfade(true)
            .respectCacheHeaders(false)
            .build()
    }

    // Lazy initialization for AppDatabase and PreferencesManager to reduce memory footprint on startup
    val database: AppDatabase by lazy {
        AppDatabase.getDatabase(this)
    }

    val preferencesManager: PreferencesManager by lazy {
        PreferencesManager(this)
    }

    val geminiService: GeminiService by lazy {
        GeminiService()
    }

    val secureAiCredentialStore: com.ritvyom.yashoraReelgenerator.data.ai.SecureAiCredentialStore by lazy {
        com.ritvyom.yashoraReelgenerator.data.ai.SecureAiCredentialStore(this)
    }

    val unifiedAiRouter: com.ritvyom.yashoraReelgenerator.data.ai.UnifiedAiRouter by lazy {
        com.ritvyom.yashoraReelgenerator.data.ai.UnifiedAiRouter(
            context = this,
            credentialStore = secureAiCredentialStore,
            preferencesManager = preferencesManager
        )
    }

    // Lazy initialization for Repositories - only initialized when first accessed
    val repository: ProjectRepository by lazy {
        ProjectRepository(
            context = this,
            projectDao = database.projectDao(),
            exportHistoryDao = database.exportHistoryDao(),
            cachedImageDao = database.cachedImageDao(),
            communityVideoCacheDao = database.communityVideoCacheDao(),
            preferencesManager = preferencesManager,
            geminiService = geminiService
        )
    }

    val scriptRepository: ScriptRepository by lazy {
        ScriptRepository(
            context = this,
            scriptDao = database.scriptDao(),
            preferencesManager = preferencesManager,
            geminiService = geminiService
        )
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        com.ritvyom.yashoraReelgenerator.presentation.utils.NetworkUtils.startObserving(this)

        // Global crash guard to catch unhandled thread exceptions and preserve Crashlytics reporting
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            Log.e("YashoraApplication", "Global exception caught on ${thread.name}: ${throwable.message}", throwable)
            com.ritvyom.yashoraReelgenerator.core.diagnostics.CrashDiagnostics.logBreadcrumb(
                "UncaughtException",
                "Thread=${thread.name}, Exception=${throwable.javaClass.simpleName}"
            )
            // Delegate to default handler (including Firebase Crashlytics) for fatal crash reporting
            defaultHandler?.uncaughtException(thread, throwable)
        }
        
        // Synchronously initialize FirebaseApp so Firebase AI Logic, Crashlytics and Cloud Firestore components won't crash
        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                val app = FirebaseApp.initializeApp(this)
                if (app != null) {
                    Log.i("YashoraApplication", "FirebaseApp initialized from google-services.json successfully: ${app.options.projectId}")
                } else {
                    // Never pass BuildConfig.GEMINI_API_KEY (.env) here — a wrong/placeholder .env key
                    // would poison FirebaseApp, Firebase AI Logic, and App Check!
                    val options = com.google.firebase.FirebaseOptions.Builder()
                        .setApplicationId("1:259389653327:android:6bfcf3399c6822a2be053a")
                        .setApiKey("AIzaSyADoK6MmEXWotbB2yNb33wNm8w-iQ_22hY")
                        .setProjectId("ritvyomai")
                        .setStorageBucket("ritvyomai.firebasestorage.app")
                        .build()
                    FirebaseApp.initializeApp(this, options)
                    Log.i("YashoraApplication", "FirebaseApp initialized with provisioned project options successfully")
                }
            }
            com.ritvyom.yashoraReelgenerator.core.diagnostics.CrashDiagnostics.initialize(this)
        } catch (e: Throwable) {
            Log.w("YashoraApplication", "FirebaseApp initialization fallback: ${e.message}")
        }

        // Initialize Google Mobile Ads SDK on a background thread to speed up app launch
        Executors.newSingleThreadExecutor().execute {
            try {
                // Clean up any corrupt 0-byte variations seed file that causes Chromium variations_seed_loader warning
                try {
                    val webviewDir = java.io.File(dataDir, "app_webview")
                    if (webviewDir.exists()) {
                        val seed = java.io.File(webviewDir, "variations_seed")
                        val seedNew = java.io.File(webviewDir, "variations_seed_new")
                        if (seed.exists() && seed.length() == 0L) seed.delete()
                        if (seedNew.exists() && seedNew.length() == 0L) seedNew.delete()
                    }
                } catch (ignored: Throwable) {}

                if (!com.ritvyom.yashoraReelgenerator.presentation.components.isRunningOnCloudEmulator()) {
                    val consentInfo = com.google.android.ump.UserMessagingPlatform.getConsentInformation(this)
                    if (consentInfo.canRequestAds()) {
                        com.ritvyom.yashoraReelgenerator.presentation.components.RewardedInterstitialAdManager
                            .ensureSdkInitializedAndPreload(this)
                    } else {
                        Log.i("YashoraApplication", "Deferring MobileAds initialization until MainActivity completes UMP consent check.")
                    }
                } else {
                    Log.i("YashoraApplication", "Cloud Emulator environment active: AdMob background WebView calls bypassed to prevent Chromium warnings.")
                }
            } catch (e: Throwable) {
                Log.w("YashoraApplication", "MobileAds initialization skipped: ${e.message}")
            }
        }

        // App Check is configured strictly in MainActivity.onCreate() via configureAppCheck(this, intent)
        // before setContent so launch-intent debug tokens are captured synchronously.
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Trim memory levels for background and UI hidden scenarios
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN || level >= 40) {
            com.ritvyom.yashoraReelgenerator.data.remote.MediaSelectionService.clearCache()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        com.ritvyom.yashoraReelgenerator.data.remote.MediaSelectionService.clearCache()
    }
}
