package com.ritvyom.yashoraReelgenerator.presentation.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Application-wide real-time network connectivity observer using ConnectivityManager.NetworkCallback.
 * Provides reactive [isOnlineState] for non-intrusive Snackbar alerts and fast [isInternetAvailable]
 * checks to guard against wasted/failed AI and media API calls when offline.
 */
object NetworkUtils {
    private const val TAG = "NetworkUtils"

    private val started = AtomicBoolean(false)
    private val availableNetworks = Collections.synchronizedSet(mutableSetOf<Network>())

    private val _isOnlineState = MutableStateFlow(true)
    val isOnlineState: StateFlow<Boolean> = _isOnlineState.asStateFlow()

    private val _offlineBlockedEvent = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val offlineBlockedEvent: SharedFlow<String> = _offlineBlockedEvent.asSharedFlow()

    fun startObserving(context: Context) {
        if (!started.compareAndSet(false, true)) return

        val appContext = context.applicationContext
        _isOnlineState.value = isInternetAvailable(appContext)

        try {
            val connectivityManager =
                appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    availableNetworks.add(network)
                    recomputeConnectivity(connectivityManager)
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities
                ) {
                    val hasInternet =
                        networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    if (hasInternet) {
                        availableNetworks.add(network)
                    } else {
                        availableNetworks.remove(network)
                    }
                    recomputeConnectivity(connectivityManager)
                }

                override fun onLost(network: Network) {
                    availableNetworks.remove(network)
                    recomputeConnectivity(connectivityManager)
                }

                override fun onUnavailable() {
                    availableNetworks.clear()
                    _isOnlineState.value = false
                }
            }

            connectivityManager.registerDefaultNetworkCallback(callback)
        } catch (t: Throwable) {
            started.set(false)
            Log.w(TAG, "Unable to register NetworkCallback: ${t.message}")
        }
    }

    private fun recomputeConnectivity(connectivityManager: ConnectivityManager) {
        val online = try {
            val active = connectivityManager.activeNetwork
            val caps = active?.let { connectivityManager.getNetworkCapabilities(it) }
            val activeHasInternet =
                caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            activeHasInternet || availableNetworks.isNotEmpty()
        } catch (_: Throwable) {
            availableNetworks.isNotEmpty()
        }
        _isOnlineState.value = online
    }

    fun notifyOfflineBlocked(
        message: String = "No internet connection. Reconnect to generate AI scripts & reels."
    ) {
        _offlineBlockedEvent.tryEmit(message)
    }

    fun isInternetAvailable(context: Context): Boolean {
        return try {
            val connectivityManager =
                context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return _isOnlineState.value
            val network = connectivityManager.activeNetwork ?: return false
            val activeNetwork = connectivityManager.getNetworkCapabilities(network) ?: return false
            activeNetwork.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (e: Exception) {
            _isOnlineState.value
        }
    }
}
