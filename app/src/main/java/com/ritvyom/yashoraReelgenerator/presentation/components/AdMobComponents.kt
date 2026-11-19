package com.ritvyom.yashoraReelgenerator.presentation.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.ritvyom.yashoraReelgenerator.BuildConfig
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAd
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAdLoadCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import com.ritvyom.yashoraReelgenerator.data.repository.AdMediationService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * AdMob & Meta Audience Network Mediation Configuration
 */
const val ADMOB_APP_ID = "ca-app-pub-1052291179314727~2106895299"
const val PRODUCTION_ADMOB_AD_UNIT_ID = "ca-app-pub-1052291179314727/3961595538"
const val ADMOB_REWARDED_INTERSTITIAL_AD_UNIT_ID = PRODUCTION_ADMOB_AD_UNIT_ID
const val ADMOB_INTERSTITIAL_AD_UNIT_ID = PRODUCTION_ADMOB_AD_UNIT_ID
const val ADMOB_REWARDED_AD_UNIT_ID = PRODUCTION_ADMOB_AD_UNIT_ID
const val META_REWARDED_INTERSTITIAL_PLACEMENT_ID = "1103914349096496_1103914455763152"

/**
 * Detection helper for Cloud / Development Emulator environment.
 * On Cloud Emulators without Google Play accounts, skipping failing WebView ad requests
 * prevents Chromium from logging benign "Seed missing signature" errors in logcat.
 * On real physical devices, real live ads are loaded normally.
 */
fun isRunningOnCloudEmulator(): Boolean {
    val fingerprint = android.os.Build.FINGERPRINT ?: ""
    val model = android.os.Build.MODEL ?: ""
    val hardware = android.os.Build.HARDWARE ?: ""
    val product = android.os.Build.PRODUCT ?: ""
    val device = android.os.Build.DEVICE ?: ""
    val board = android.os.Build.BOARD ?: ""
    return (fingerprint.startsWith("generic")
            || fingerprint.startsWith("unknown")
            || model.contains("google_sdk")
            || model.contains("Emulator")
            || model.contains("Android SDK built for")
            || hardware.contains("goldfish")
            || hardware.contains("ranchu")
            || hardware.contains("cutf")
            || product.contains("sdk_gphone")
            || product.contains("google_sdk")
            || product.contains("vsoc")
            || product.contains("cuttlefish")
            || device.contains("vsoc")
            || device.contains("cutf")
            || board.contains("cutf"))
}

/**
 * Extension to resolve Activity from Compose Context
 */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Google User Messaging Platform (UMP) Consent Manager for GDPR / EEA / UK / US State compliance.
 * Automatically queries UMP on launch, presents required consent forms, tracks privacy options visibility,
 * and initializes Google Mobile Ads + Meta Audience Network once consent allows requesting ads.
 */
object AdConsentManager {
    private const val TAG = "AdConsentManager"

    private val mobileAdsInitTriggered = AtomicBoolean(false)

    private val _isPrivacyOptionsRequired = MutableStateFlow(false)
    val isPrivacyOptionsRequired: StateFlow<Boolean> = _isPrivacyOptionsRequired.asStateFlow()

    fun canRequestAds(context: Context): Boolean {
        if (isRunningOnCloudEmulator()) return false
        return try {
            UserMessagingPlatform.getConsentInformation(context.applicationContext).canRequestAds()
        } catch (_: Throwable) {
            false
        }
    }

    fun requestConsentAndInitializeAds(activity: Activity) {
        if (isRunningOnCloudEmulator()) {
            Log.d(TAG, "Cloud Emulator detected: Skipping UMP consent check.")
            return
        }

        val appContext = activity.applicationContext
        val consentInfo = try {
            UserMessagingPlatform.getConsentInformation(appContext)
        } catch (e: Throwable) {
            Log.w(TAG, "UMP ConsentInformation unavailable: ${e.message}")
            return
        }

        val params = ConsentRequestParameters.Builder().build()

        consentInfo.requestConsentInfoUpdate(
            activity,
            params,
            {
                updatePrivacyOptionsFlag(consentInfo)
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { loadAndShowError ->
                    if (loadAndShowError != null) {
                        Log.w(TAG, "Consent form error (${loadAndShowError.errorCode}): ${loadAndShowError.message}")
                    }
                    updatePrivacyOptionsFlag(consentInfo)
                    if (consentInfo.canRequestAds()) {
                        initializeMobileAdsOnce(appContext)
                    }
                }
            },
            { requestConsentError ->
                Log.w(TAG, "Consent info update failed (${requestConsentError.errorCode}): ${requestConsentError.message}")
                updatePrivacyOptionsFlag(consentInfo)
                if (consentInfo.canRequestAds()) {
                    initializeMobileAdsOnce(appContext)
                }
            }
        )

        // If user already granted consent in a previous session, preload immediately without delay
        updatePrivacyOptionsFlag(consentInfo)
        if (consentInfo.canRequestAds()) {
            initializeMobileAdsOnce(appContext)
        }
    }

    fun showPrivacyOptionsForm(activity: Activity, onDismissed: () -> Unit = {}) {
        val consentInfo = try {
            UserMessagingPlatform.getConsentInformation(activity.applicationContext)
        } catch (_: Throwable) {
            onDismissed()
            return
        }
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError ->
            if (formError != null) {
                Log.w(TAG, "Privacy options form error (${formError.errorCode}): ${formError.message}")
            }
            updatePrivacyOptionsFlag(consentInfo)
            if (consentInfo.canRequestAds()) {
                initializeMobileAdsOnce(activity.applicationContext)
            }
            onDismissed()
        }
    }

    private fun updatePrivacyOptionsFlag(consentInfo: ConsentInformation) {
        _isPrivacyOptionsRequired.value =
            consentInfo.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
    }

    private fun initializeMobileAdsOnce(appContext: Context) {
        if (mobileAdsInitTriggered.compareAndSet(false, true)) {
            RewardedInterstitialAdManager.ensureSdkInitializedAndPreload(appContext)
        } else {
            RewardedInterstitialAdManager.preloadAllIfInitialized(appContext)
        }
    }
}

/**
 * Zero-Delay Preloaded Ad Manager
 * Proactively caches live production ads in the background once UMP consent allows requesting ads,
 * so they play immediately without waiting when the user creates a script or video.
 */
object RewardedInterstitialAdManager {
    private const val TAG = "RewardedInterstitialAd"
    private const val AD_EXPIRY_MS = 50L * 60L * 1000L // AdMob ads expire at ~60m; refresh after 50m
    private const val LOADING_STUCK_TIMEOUT_MS = 25_000L
    private const val AD_SHOWING_STUCK_TIMEOUT_MS = 120_000L
    private const val MAX_IDLE_RETRIES = 4

    private enum class AdFormat {
        REWARDED_INTERSTITIAL,
        INTERSTITIAL,
        REWARDED
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var currentRewardedInterstitialAd: RewardedInterstitialAd? = null

    @Volatile
    private var currentInterstitialAd: InterstitialAd? = null

    @Volatile
    private var currentRewardedAd: RewardedAd? = null

    @Volatile
    private var confirmedFormat: AdFormat? = null

    @Volatile
    private var isLoading: Boolean = false

    @Volatile
    private var isAdShowing: Boolean = false

    private val sdkInitStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile
    private var isSdkInitialized: Boolean = false

    @Volatile
    private var lastAdActivityElapsedMs: Long = 0L

    @Volatile
    private var adLoadedAtElapsedMs: Long = 0L

    @Volatile
    private var loadingStartedElapsedMs: Long = 0L

    @Volatile
    private var adShowingStartedElapsedMs: Long = 0L

    @Volatile
    private var retryAttemptCount: Int = 0

    private var pendingRetryRunnable: Runnable? = null

    @Volatile
    private var lastLoadedAdapterClassName: String? = null

    @Volatile
    var lastLoadStatus: String = "Live Ads Initializing"
        private set

    private val waitingListeners = mutableListOf<() -> Unit>()

    private fun runOnMainThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun clearExpiredOrStuckState() {
        val now = SystemClock.elapsedRealtime()

        // 1. Discard cached ad if it is older than 50 minutes (AdMob expires ads after ~60 minutes)
        val hasCachedAd = currentRewardedInterstitialAd != null ||
            currentInterstitialAd != null ||
            currentRewardedAd != null
        if (hasCachedAd && adLoadedAtElapsedMs > 0L && (now - adLoadedAtElapsedMs) >= AD_EXPIRY_MS) {
            Log.i(TAG, "Cached ad expired (>50 min old). Clearing stale ad so a fresh ad can load.")
            currentRewardedInterstitialAd = null
            currentInterstitialAd = null
            currentRewardedAd = null
            adLoadedAtElapsedMs = 0L
            lastLoadStatus = "Refreshing Expired Ad"
        }

        // 2. Recover if a previous AdMob load callback hung / was dropped by the OS
        if (isLoading && loadingStartedElapsedMs > 0L && (now - loadingStartedElapsedMs) >= LOADING_STUCK_TIMEOUT_MS) {
            Log.w(TAG, "Ad load watchdog triggered (>25s). Resetting stuck isLoading flag.")
            isLoading = false
            loadingStartedElapsedMs = 0L
            notifyWaiters()
        }

        // 3. Recover if an ad-showing flag stayed true after OEM/Activity lifecycle interruption
        if (isAdShowing && adShowingStartedElapsedMs > 0L && (now - adShowingStartedElapsedMs) >= AD_SHOWING_STUCK_TIMEOUT_MS) {
            Log.w(TAG, "Ad showing watchdog triggered (>120s). Resetting stuck isAdShowing flag.")
            isAdShowing = false
            adShowingStartedElapsedMs = 0L
        }
    }

    fun markSdkInitializedAndPreload(context: Context) {
        isSdkInitialized = true
        sdkInitStarted.set(true)
        retryAttemptCount = 0
        preloadAll(context)
    }

    fun preloadAllIfInitialized(context: Context) {
        retryAttemptCount = 0
        if (isSdkInitialized) {
            preloadAll(context)
        } else if (!isRunningOnCloudEmulator()) {
            ensureSdkInitializedAndPreload(context)
        }
    }

    fun ensureSdkInitializedAndPreload(context: Context) {
        if (isRunningOnCloudEmulator()) return
        if (isSdkInitialized) {
            preloadAll(context)
            return
        }
        if (!sdkInitStarted.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        try {
            try {
                com.facebook.ads.AdSettings.clearTestDevices()
                com.facebook.ads.AdSettings.setTestMode(false)
                if (!com.facebook.ads.AudienceNetworkAds.isInitialized(appContext)) {
                    com.facebook.ads.AudienceNetworkAds.initialize(appContext)
                }
                Log.i(TAG, "Meta Audience Network SDK initialized (testMode=${com.facebook.ads.AdSettings.isTestMode(appContext)})")
            } catch (metaEx: Throwable) {
                Log.w(TAG, "Meta Audience Network SDK init skipped: ${metaEx.message}")
            }

            val reqConfig = com.google.android.gms.ads.RequestConfiguration.Builder()
                .setTestDeviceIds(emptyList())
                .build()
            com.google.android.gms.ads.MobileAds.setRequestConfiguration(reqConfig)
            com.google.android.gms.ads.MobileAds.initialize(appContext) { status ->
                status.adapterStatusMap.forEach { (adapterClass, adapterStatus) ->
                    Log.i(
                        TAG,
                        "Ad Adapter [$adapterClass]: state=${adapterStatus.initializationState}, desc=${adapterStatus.description}"
                    )
                    AdMediationService.recordAdapterInitialization(
                        adapterClassName = adapterClass,
                        state = adapterStatus.initializationState.name,
                        description = adapterStatus.description
                    )
                }
                markSdkInitializedAndPreload(appContext)
            }
        } catch (e: Throwable) {
            sdkInitStarted.set(false)
            Log.w(TAG, "MobileAds.initialize failed: ${e.message}")
            notifyWaiters()
        }
    }

    /**
     * Proactively loads the publisher's real production ad unit ID (ca-app-pub-1052291179314727/3961595538)
     * strictly on the Main UI Thread, refreshing expired ads automatically and retrying transient failures.
     */
    fun preloadAll(context: Context) {
        if (isRunningOnCloudEmulator()) {
            Log.d(TAG, "Cloud Emulator detected: Skipping WebView ad preload to avoid Chromium variations warnings.")
            lastLoadStatus = "Emulator Mode (Ads Bypassed)"
            return
        }
        val appContext = context.applicationContext
        if (!isSdkInitialized) {
            ensureSdkInitializedAndPreload(appContext)
            return
        }
        runOnMainThread {
            clearExpiredOrStuckState()
            if (isAdReady() || isLoading) return@runOnMainThread
            pendingRetryRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingRetryRunnable = null
            isLoading = true
            loadingStartedElapsedMs = SystemClock.elapsedRealtime()
            val initialFormat = confirmedFormat ?: AdFormat.REWARDED_INTERSTITIAL
            loadForFormat(appContext, initialFormat, attemptIndex = 0)
        }
    }

    fun loadAd(context: Context) {
        retryAttemptCount = 0
        preloadAll(context)
    }

    private fun loadForFormat(context: Context, format: AdFormat, attemptIndex: Int) {
        val targetUnit = PRODUCTION_ADMOB_AD_UNIT_ID
        val request = AdRequest.Builder().build()

        when (format) {
            AdFormat.REWARDED_INTERSTITIAL -> {
                try {
                    Log.i(TAG, "Loading Rewarded Interstitial: $targetUnit")
                    RewardedInterstitialAd.load(
                        context,
                        targetUnit,
                        request,
                        object : RewardedInterstitialAdLoadCallback() {
                            override fun onAdLoaded(ad: RewardedInterstitialAd) {
                                val adapterName = ad.responseInfo.mediationAdapterClassName
                                Log.i(TAG, "Rewarded Interstitial preloaded! adapter=$adapterName")
                                currentRewardedInterstitialAd = ad
                                lastLoadedAdapterClassName = adapterName
                                confirmedFormat = AdFormat.REWARDED_INTERSTITIAL
                                adLoadedAtElapsedMs = SystemClock.elapsedRealtime()
                                loadingStartedElapsedMs = 0L
                                retryAttemptCount = 0
                                isLoading = false
                                lastLoadStatus = "Live Rewarded Interstitial Ready"
                                AdMediationService.recordAdLoaded("REWARDED_INTERSTITIAL", adapterName)
                                notifyWaiters()
                            }

                            override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                                handleLoadFailure(context, format, attemptIndex, loadAdError)
                            }
                        }
                    )
                } catch (e: Throwable) {
                    Log.w(TAG, "loadRewardedInterstitial exception: ${e.message}")
                    finishLoadingWithFailure(context, "Exception: ${e.message}")
                }
            }

            AdFormat.INTERSTITIAL -> {
                try {
                    Log.i(TAG, "Loading Standard Interstitial: $targetUnit")
                    InterstitialAd.load(
                        context,
                        targetUnit,
                        request,
                        object : InterstitialAdLoadCallback() {
                            override fun onAdLoaded(ad: InterstitialAd) {
                                val adapterName = ad.responseInfo.mediationAdapterClassName
                                Log.i(TAG, "Standard Interstitial preloaded! adapter=$adapterName")
                                currentInterstitialAd = ad
                                lastLoadedAdapterClassName = adapterName
                                confirmedFormat = AdFormat.INTERSTITIAL
                                adLoadedAtElapsedMs = SystemClock.elapsedRealtime()
                                loadingStartedElapsedMs = 0L
                                retryAttemptCount = 0
                                isLoading = false
                                lastLoadStatus = "Live Interstitial Ready"
                                AdMediationService.recordAdLoaded("INTERSTITIAL", adapterName)
                                notifyWaiters()
                            }

                            override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                                handleLoadFailure(context, format, attemptIndex, loadAdError)
                            }
                        }
                    )
                } catch (e: Throwable) {
                    Log.w(TAG, "loadStandardInterstitial exception: ${e.message}")
                    finishLoadingWithFailure(context, "Exception: ${e.message}")
                }
            }

            AdFormat.REWARDED -> {
                try {
                    Log.i(TAG, "Loading Standard Rewarded Ad: $targetUnit")
                    RewardedAd.load(
                        context,
                        targetUnit,
                        request,
                        object : RewardedAdLoadCallback() {
                            override fun onAdLoaded(ad: RewardedAd) {
                                val adapterName = ad.responseInfo.mediationAdapterClassName
                                Log.i(TAG, "Standard Rewarded Ad preloaded! adapter=$adapterName")
                                currentRewardedAd = ad
                                lastLoadedAdapterClassName = adapterName
                                confirmedFormat = AdFormat.REWARDED
                                adLoadedAtElapsedMs = SystemClock.elapsedRealtime()
                                loadingStartedElapsedMs = 0L
                                retryAttemptCount = 0
                                isLoading = false
                                lastLoadStatus = "Live Rewarded Ad Ready"
                                AdMediationService.recordAdLoaded("REWARDED", adapterName)
                                notifyWaiters()
                            }

                            override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                                handleLoadFailure(context, format, attemptIndex, loadAdError)
                            }
                        }
                    )
                } catch (e: Throwable) {
                    Log.w(TAG, "loadRewarded exception: ${e.message}")
                    finishLoadingWithFailure(context, "Exception: ${e.message}")
                }
            }
        }
    }

    private fun handleLoadFailure(
        context: Context,
        failedFormat: AdFormat,
        attemptIndex: Int,
        loadAdError: LoadAdError
    ) {
        Log.w(TAG, "$failedFormat failed (code=${loadAdError.code}: ${loadAdError.message})")
        AdMediationService.recordAdLoadFailed(failedFormat.name, loadAdError.code, loadAdError.message)

        val isFormatMismatch = loadAdError.code == AdRequest.ERROR_CODE_INVALID_REQUEST ||
            loadAdError.message.contains("format", ignoreCase = true) ||
            loadAdError.message.contains("mismatch", ignoreCase = true) ||
            loadAdError.message.contains("match", ignoreCase = true)
        val nextFormat = if (isFormatMismatch && confirmedFormat == null && attemptIndex < 2) {
            when (failedFormat) {
                AdFormat.REWARDED_INTERSTITIAL -> AdFormat.INTERSTITIAL
                AdFormat.INTERSTITIAL -> AdFormat.REWARDED
                AdFormat.REWARDED -> null
            }
        } else {
            null
        }

        if (nextFormat != null) {
            Log.i(TAG, "Format mismatch detected: falling back to $nextFormat")
            loadForFormat(context, nextFormat, attemptIndex + 1)
        } else {
            finishLoadingWithFailure(context, "AdMob code ${loadAdError.code}: ${loadAdError.message}")
        }
    }

    private fun finishLoadingWithFailure(context: Context, statusMessage: String) {
        isLoading = false
        loadingStartedElapsedMs = 0L
        lastLoadStatus = statusMessage
        notifyWaiters()
        scheduleRetryPreload(context)
    }

    private fun scheduleRetryPreload(context: Context) {
        if (isRunningOnCloudEmulator() || isAdReady()) return
        if (retryAttemptCount >= MAX_IDLE_RETRIES) return
        val delayMs = when (retryAttemptCount) {
            0 -> 5_000L
            1 -> 15_000L
            2 -> 30_000L
            else -> 60_000L
        }
        retryAttemptCount++
        val appContext = context.applicationContext
        runOnMainThread {
            pendingRetryRunnable?.let { mainHandler.removeCallbacks(it) }
            val runnable = Runnable {
                pendingRetryRunnable = null
                if (!isAdReady() && !isLoading) {
                    Log.i(TAG, "Retrying AdMob preload (attempt $retryAttemptCount/$MAX_IDLE_RETRIES)...")
                    preloadAll(appContext)
                }
            }
            pendingRetryRunnable = runnable
            mainHandler.postDelayed(runnable, delayMs)
        }
    }

    @Synchronized
    private fun registerWaiter(listener: () -> Unit) {
        waitingListeners.add(listener)
    }

    @Synchronized
    private fun unregisterWaiter(listener: () -> Unit) {
        waitingListeners.remove(listener)
    }

    @Synchronized
    private fun notifyWaiters() {
        val listeners = ArrayList(waitingListeners)
        waitingListeners.clear()
        for (listener in listeners) {
            listener()
        }
    }

    fun isAdReady(): Boolean {
        val hasAd = currentRewardedInterstitialAd != null || currentInterstitialAd != null || currentRewardedAd != null
        if (!hasAd) return false
        if (adLoadedAtElapsedMs > 0L && (SystemClock.elapsedRealtime() - adLoadedAtElapsedMs) >= AD_EXPIRY_MS) {
            return false
        }
        return true
    }

    fun wasAdShownRecently(withinMs: Long): Boolean {
        if (withinMs <= 0L || lastAdActivityElapsedMs == 0L) return false
        return (SystemClock.elapsedRealtime() - lastAdEventTimestamp()) < withinMs
    }

    private fun lastAdEventTimestamp(): Long = lastAdActivityElapsedMs

    /**
     * Shows the preloaded ad with ZERO delay.
     * If not ready, initiates warm-up in background and proceeds immediately without stalling.
     */
    fun showAd(activity: Activity?, onAdClosedOrEarned: () -> Unit) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            Log.d(TAG, "Activity is null, finishing, or destroyed. Proceeding immediately.")
            onAdClosedOrEarned()
            return
        }
        clearExpiredOrStuckState()
        if (isAdShowing) {
            Log.d(TAG, "An ad is already being displayed. Avoiding duplicate overlap.")
            onAdClosedOrEarned()
            return
        }

        if (isAdReady()) {
            displayLoadedAd(activity) { _ -> onAdClosedOrEarned() }
        } else {
            Log.d(TAG, "Ad not ready in memory. Triggering background warm-up and proceeding immediately.")
            retryAttemptCount = 0
            preloadAll(activity.applicationContext)
            onAdClosedOrEarned()
        }
    }

    /**
     * Cancellable suspend version for Jetpack Compose dialogs.
     * Wakes up immediately as soon as the ad finishes loading (or fails) instead of polling blindly,
     * discards stale >50m cached ads, and waits up to 6s for AdMob/Meta mediation fill when needed.
     */
    suspend fun showAdWithPreloadWaitSuspend(
        activity: Activity?,
        maxWaitMs: Long = 6000L,
        skipIfRecentlyShownMs: Long = 0L,
        onAdClosed: (rewardEarned: Boolean) -> Unit
    ) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            onAdClosed(false)
            return
        }
        if (isRunningOnCloudEmulator()) {
            onAdClosed(false)
            return
        }
        clearExpiredOrStuckState()
        if (isAdShowing || wasAdShownRecently(skipIfRecentlyShownMs)) {
            Log.d(TAG, "Skipping ad show (isAdShowing=$isAdShowing, recentlyShown=${wasAdShownRecently(skipIfRecentlyShownMs)})")
            onAdClosed(false)
            return
        }

        if (isAdReady()) {
            displayLoadedAd(activity, onAdClosed)
            return
        }

        retryAttemptCount = 0
        preloadAll(activity.applicationContext)

        if (!isAdReady()) {
            withTimeoutOrNull(maxWaitMs) {
                suspendCancellableCoroutine<Unit> { cont ->
                    fun isStillWorking(): Boolean =
                        isLoading || (!isSdkInitialized && sdkInitStarted.get())

                    lateinit var listener: () -> Unit
                    listener = {
                        if (isAdReady() || !isStillWorking()) {
                            unregisterWaiter(listener)
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                    registerWaiter(listener)
                    if (isAdReady() || !isStillWorking()) {
                        unregisterWaiter(listener)
                        if (cont.isActive) cont.resume(Unit)
                    }
                    cont.invokeOnCancellation {
                        unregisterWaiter(listener)
                    }
                }
            }
        }

        if (activity.isFinishing || activity.isDestroyed) {
            onAdClosed(false)
            return
        }

        clearExpiredOrStuckState()
        if (isAdReady() && !isAdShowing) {
            displayLoadedAd(activity, onAdClosed)
        } else {
            // Do NOT update lastAdActivityElapsedMs when no ad was actually shown,
            // so the next screen (e.g. GenerationPipelineScreen) can still show an ad if ready.
            Log.d(TAG, "Ad not ready after wait window (${maxWaitMs}ms, status=$lastLoadStatus). Proceeding smoothly.")
            onAdClosed(false)
        }
    }

    fun showAdWithPreloadWait(
        activity: Activity?,
        maxWaitMs: Long = 6000L,
        onAdClosedOrEarned: () -> Unit
    ) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            onAdClosedOrEarned()
            return
        }
        clearExpiredOrStuckState()
        if (isRunningOnCloudEmulator() || isAdShowing) {
            onAdClosedOrEarned()
            return
        }

        if (isAdReady()) {
            displayLoadedAd(activity) { _ -> onAdClosedOrEarned() }
            return
        }

        retryAttemptCount = 0
        preloadAll(activity.applicationContext)
        val startTime = SystemClock.elapsedRealtime()
        val checkRunnable = object : Runnable {
            override fun run() {
                if (activity.isFinishing || activity.isDestroyed) {
                    onAdClosedOrEarned()
                    return
                }
                clearExpiredOrStuckState()
                if (isAdReady()) {
                    displayLoadedAd(activity) { _ -> onAdClosedOrEarned() }
                } else if (!isLoading || (SystemClock.elapsedRealtime() - startTime >= maxWaitMs)) {
                    Log.d(TAG, "Ad wait window passed. Proceeding smoothly.")
                    onAdClosedOrEarned()
                } else {
                    mainHandler.postDelayed(this, 150L)
                }
            }
        }
        mainHandler.postDelayed(checkRunnable, 150L)
    }

    private fun displayLoadedAd(activity: Activity, onAdClosed: (rewardEarned: Boolean) -> Unit) {
        val rewardedInterstitialAd = currentRewardedInterstitialAd
        val interstitialAd = currentInterstitialAd
        val rewardedAd = currentRewardedAd

        isAdShowing = true
        adShowingStartedElapsedMs = SystemClock.elapsedRealtime()
        var completionHandled = false
        var rewardEarned = false

        val triggerFinish = { adActuallyShown: Boolean ->
            if (!completionHandled) {
                completionHandled = true
                isAdShowing = false
                adShowingStartedElapsedMs = 0L
                if (adActuallyShown) {
                    lastAdActivityElapsedMs = SystemClock.elapsedRealtime()
                }
                currentRewardedInterstitialAd = null
                currentInterstitialAd = null
                currentRewardedAd = null
                adLoadedAtElapsedMs = 0L
                retryAttemptCount = 0
                onAdClosed(rewardEarned)
                preloadAll(activity.applicationContext)
            }
        }

        runOnMainThread {
            if (activity.isFinishing || activity.isDestroyed) {
                triggerFinish(false)
                return@runOnMainThread
            }

            when {
                rewardedInterstitialAd != null -> {
                    rewardedInterstitialAd.fullScreenContentCallback = object : FullScreenContentCallback() {
                        override fun onAdDismissedFullScreenContent() {
                            Log.i(TAG, "Rewarded Interstitial dismissed by user (rewardEarned=$rewardEarned)")
                            triggerFinish(true)
                        }

                        override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                            Log.w(TAG, "Rewarded Interstitial show error: ${adError.message}")
                            triggerFinish(false)
                        }

                        override fun onAdShowedFullScreenContent() {
                            lastAdActivityElapsedMs = SystemClock.elapsedRealtime()
                            AdMediationService.recordAdImpression("REWARDED_INTERSTITIAL", lastLoadedAdapterClassName)
                            Log.i(TAG, "Rewarded Interstitial displayed on screen")
                        }
                    }

                    try {
                        rewardedInterstitialAd.show(activity) { rewardItem ->
                            Log.i(TAG, "User earned reward: ${rewardItem.amount} ${rewardItem.type}")
                            rewardEarned = true
                        }
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error displaying Rewarded Interstitial ad", e)
                        triggerFinish(false)
                    }
                }

                interstitialAd != null -> {
                    interstitialAd.fullScreenContentCallback = object : FullScreenContentCallback() {
                        override fun onAdDismissedFullScreenContent() {
                            Log.i(TAG, "Standard Interstitial dismissed by user")
                            rewardEarned = true
                            triggerFinish(true)
                        }

                        override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                            Log.w(TAG, "Standard Interstitial show error: ${adError.message}")
                            triggerFinish(false)
                        }

                        override fun onAdShowedFullScreenContent() {
                            lastAdActivityElapsedMs = SystemClock.elapsedRealtime()
                            AdMediationService.recordAdImpression("INTERSTITIAL", lastLoadedAdapterClassName)
                            Log.i(TAG, "Standard Interstitial displayed on screen")
                        }
                    }

                    try {
                        interstitialAd.show(activity)
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error displaying Standard Interstitial ad", e)
                        triggerFinish(false)
                    }
                }

                rewardedAd != null -> {
                    rewardedAd.fullScreenContentCallback = object : FullScreenContentCallback() {
                        override fun onAdDismissedFullScreenContent() {
                            Log.i(TAG, "Standard Rewarded Ad dismissed by user (rewardEarned=$rewardEarned)")
                            triggerFinish(true)
                        }

                        override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                            Log.w(TAG, "Standard Rewarded Ad show error: ${adError.message}")
                            triggerFinish(false)
                        }

                        override fun onAdShowedFullScreenContent() {
                            lastAdActivityElapsedMs = SystemClock.elapsedRealtime()
                            AdMediationService.recordAdImpression("REWARDED", lastLoadedAdapterClassName)
                            Log.i(TAG, "Standard Rewarded Ad displayed on screen")
                        }
                    }

                    try {
                        rewardedAd.show(activity) { rewardItem ->
                            Log.i(TAG, "User earned reward: ${rewardItem.amount} ${rewardItem.type}")
                            rewardEarned = true
                        }
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error displaying Standard Rewarded ad", e)
                        triggerFinish(false)
                    }
                }

                else -> {
                    triggerFinish(false)
                }
            }
        }
    }

    fun clearAd() {
        pendingRetryRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRetryRunnable = null
        currentRewardedInterstitialAd = null
        currentInterstitialAd = null
        currentRewardedAd = null
        adLoadedAtElapsedMs = 0L
        loadingStartedElapsedMs = 0L
        adShowingStartedElapsedMs = 0L
        retryAttemptCount = 0
        isLoading = false
        isAdShowing = false
        notifyWaiters()
    }
}

/**
 * Composable bridge for Real Rewarded-Interstitial Ad execution with zero-latency preloading
 */
@Composable
fun RewardedInterstitialAdDialog(
    show: Boolean,
    skipIfShownWithinMs: Long = 0L,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(show) {
        if (show) {
            val activity = context.findActivity()
            var handled = false
            RewardedInterstitialAdManager.showAdWithPreloadWaitSuspend(
                activity = activity,
                maxWaitMs = 6000L,
                skipIfRecentlyShownMs = skipIfShownWithinMs
            ) { _ ->
                if (!handled) {
                    handled = true
                    currentOnDismiss()
                }
            }
        }
    }
}

/**
 * Composable bridge for Real Rewarded Ad execution
 */
@Composable
fun RewardedAdDialog(
    show: Boolean,
    skipIfShownWithinMs: Long = 0L,
    onRewardEarned: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val currentOnRewardEarned by rememberUpdatedState(onRewardEarned)
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(show) {
        if (show) {
            val activity = context.findActivity()
            var handled = false
            RewardedInterstitialAdManager.showAdWithPreloadWaitSuspend(
                activity = activity,
                maxWaitMs = 6000L,
                skipIfRecentlyShownMs = skipIfShownWithinMs
            ) { rewardEarned ->
                if (!handled) {
                    handled = true
                    if (rewardEarned) {
                        currentOnRewardEarned()
                    }
                    currentOnDismiss()
                }
            }
        }
    }
}

// Backwards-compatible aliases for previously defined functions
@Composable
fun MockInterstitialAdDialog(
    show: Boolean,
    skipIfShownWithinMs: Long = 0L,
    onDismiss: () -> Unit
) {
    RewardedInterstitialAdDialog(
        show = show,
        skipIfShownWithinMs = skipIfShownWithinMs,
        onDismiss = onDismiss
    )
}

@Composable
fun MockRewardedAdDialog(
    show: Boolean,
    skipIfShownWithinMs: Long = 0L,
    onRewardEarned: () -> Unit,
    onDismiss: () -> Unit
) {
    RewardedAdDialog(
        show = show,
        skipIfShownWithinMs = skipIfShownWithinMs,
        onRewardEarned = onRewardEarned,
        onDismiss = onDismiss
    )
}

/**
 * AdMob Banner - Disabled. Only Interstitial and Rewarded ads are permitted.
 */
@Composable
fun AdMobBanner(
    modifier: Modifier = Modifier,
    adUnitId: String = ""
) {
    // Banner ads are disabled.
}

// Global Legacy compatibility stubs
object AdManager {
    fun loadAd(context: Context) {
        RewardedInterstitialAdManager.preloadAll(context)
    }
    fun isAdReady(): Boolean = RewardedInterstitialAdManager.isAdReady()
    fun clearAd() {
        RewardedInterstitialAdManager.clearAd()
    }
}

object RewardedAdManager {
    fun loadAd(context: Context) {
        RewardedInterstitialAdManager.preloadAll(context)
    }
    fun isAdReady(): Boolean = RewardedInterstitialAdManager.isAdReady()
    fun clearAd() {
        RewardedInterstitialAdManager.clearAd()
    }
}
