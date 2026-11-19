package com.ritvyom.yashoraReelgenerator.presentation.utils

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.ritvyom.yashoraReelgenerator.presentation.components.RewardedInterstitialAdManager
import com.ritvyom.yashoraReelgenerator.presentation.components.AdMobBanner

/**
 * AdManager - Connects seamlessly with RewardedInterstitialAdManager and real AdMob ads.
 */
object AdManager {
    var adsEnabled = true

    fun init(context: Context) {
        RewardedInterstitialAdManager.loadAd(context)
    }

    fun isConsentGiven(context: Context): Boolean = true
    fun isConsentSet(context: Context): Boolean = true
    fun setConsent(context: Context, given: Boolean) {}
    fun shouldShowConsentDialog(context: Context): Boolean = false
    fun updateConsent(context: Context, consented: Boolean) {}

    fun loadInterstitial(context: Context) {
        RewardedInterstitialAdManager.loadAd(context)
    }

    fun loadRewarded(context: Context) {
        RewardedInterstitialAdManager.loadAd(context)
    }

    fun showInterstitial(activity: Activity, onDismiss: () -> Unit) {
        RewardedInterstitialAdManager.showAd(activity, onDismiss)
    }

    fun showRewarded(activity: Activity, onRewardEarned: () -> Unit, onDismiss: () -> Unit) {
        RewardedInterstitialAdManager.showAd(activity) {
            onRewardEarned()
            onDismiss()
        }
    }

    @Composable
    fun BannerAd(modifier: Modifier = Modifier) {
        AdMobBanner(modifier = modifier)
    }
}
