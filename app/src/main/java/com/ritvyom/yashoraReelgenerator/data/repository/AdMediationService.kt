package com.ritvyom.yashoraReelgenerator.data.repository

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AdNetwork(val displayName: String) {
    ADMOB("Google AdMob"),
    META("Meta Audience Network"),
    MEDIATION_PARTNER("AdMob Mediation Partner")
}

/**
 * Tracks real runtime AdMob & Meta Audience Network mediation state from SDK adapter callbacks
 * and AdResponseInfo rather than static placeholder estimates.
 */
object AdMediationService {
    private const val TAG = "AdMediationService"

    private val _currentActiveNetwork = MutableStateFlow(AdNetwork.ADMOB)
    val currentActiveNetwork: StateFlow<AdNetwork> = _currentActiveNetwork.asStateFlow()

    private val _adapterStates = MutableStateFlow<Map<String, String>>(emptyMap())
    val adapterStates: StateFlow<Map<String, String>> = _adapterStates.asStateFlow()

    private val _mediationTrace = MutableStateFlow<List<String>>(emptyList())
    val mediationTrace: StateFlow<List<String>> = _mediationTrace.asStateFlow()

    private fun addTraceLog(message: String) {
        Log.d(TAG, message)
        val current = _mediationTrace.value.toMutableList()
        if (current.size >= 100) {
            current.removeAt(0)
        }
        current.add("[${System.currentTimeMillis()}] $message")
        _mediationTrace.value = current
    }

    fun resolveNetworkFromAdapter(adapterClassName: String?): AdNetwork {
        val normalized = (adapterClassName ?: "").lowercase()
        return when {
            normalized.contains("facebook") || normalized.contains("meta") -> AdNetwork.META
            normalized.isBlank() || normalized.contains("admob") || normalized.contains("google") -> AdNetwork.ADMOB
            else -> AdNetwork.MEDIATION_PARTNER
        }
    }

    fun recordAdapterInitialization(adapterClassName: String, state: String, description: String) {
        val updated = _adapterStates.value.toMutableMap()
        updated[adapterClassName] = "$state${if (description.isNotBlank()) " ($description)" else ""}"
        _adapterStates.value = updated
        addTraceLog("Adapter [$adapterClassName]: $state${if (description.isNotBlank()) " - $description" else ""}")
    }

    fun recordAdLoaded(adFormat: String, adapterClassName: String?) {
        val network = resolveNetworkFromAdapter(adapterClassName)
        _currentActiveNetwork.value = network
        addTraceLog("Loaded $adFormat via ${network.displayName} (adapter=${adapterClassName ?: "unknown"})")
    }

    fun recordAdLoadFailed(adFormat: String, errorCode: Int, message: String) {
        addTraceLog("Load failed [$adFormat]: code=$errorCode, reason=$message")
    }

    fun recordAdImpression(adFormat: String, adapterClassName: String?) {
        val network = resolveNetworkFromAdapter(adapterClassName)
        _currentActiveNetwork.value = network
        addTraceLog("Impression recorded: $adFormat served by ${network.displayName} (adapter=${adapterClassName ?: "unknown"})")
    }
}
