package com.iniquity.leantorrent.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class SystemGuardController(
    private val onGuardInputsChanged: () -> Unit
) {
    private lateinit var appContext: Context
    private lateinit var connectivityManager: ConnectivityManager
    private var guardsRegistered = false

    @Volatile
    var isUnmeteredWifi: Boolean = true
        private set

    @Volatile
    var batteryPercent: Int = 100
        private set

    @Volatile
    var isCharging: Boolean = true
        private set

    private val _isVpnActive = MutableStateFlow(false)
    val isVpnActive: StateFlow<Boolean> = _isVpnActive.asStateFlow()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            isUnmeteredWifi =
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            onGuardInputsChanged()
        }

        override fun onLost(network: Network) {
            isUnmeteredWifi = checkIsUnmeteredWifi()
            onGuardInputsChanged()
        }
    }

    private val vpnNetworkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = handleVpnChanged()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = handleVpnChanged()
        override fun onLost(network: Network) = handleVpnChanged()

        private fun handleVpnChanged() {
            refreshVpnActive()
            onGuardInputsChanged()
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_BATTERY_CHANGED) return
            updateBatteryFromIntent(intent)
            onGuardInputsChanged()
        }
    }

    fun register(context: Context) {
        if (guardsRegistered) return
        appContext = context.applicationContext
        connectivityManager =
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        isUnmeteredWifi = checkIsUnmeteredWifi()
        refreshVpnActive()
        runCatching {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
        }
        runCatching {
            val vpnRequest = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            connectivityManager.registerNetworkCallback(vpnRequest, vpnNetworkCallback)
        }
        val stickyBattery = appContext.registerReceiver(
            batteryReceiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        if (stickyBattery != null) {
            updateBatteryFromIntent(stickyBattery)
        }
        guardsRegistered = true
    }

    fun unregister() {
        if (!guardsRegistered) return
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        runCatching { connectivityManager.unregisterNetworkCallback(vpnNetworkCallback) }
        runCatching { appContext.unregisterReceiver(batteryReceiver) }
        guardsRegistered = false
    }

    fun refreshVpnActive() {
        if (!::connectivityManager.isInitialized) return
        _isVpnActive.value = checkIsVpnActive()
    }

    private fun checkIsVpnActive(): Boolean {
        return runCatching {
            connectivityManager.allNetworks.any { net ->
                val caps = connectivityManager.getNetworkCapabilities(net) ?: return@any false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        }.getOrDefault(false)
    }

    private fun checkIsUnmeteredWifi(): Boolean {
        val active = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun updateBatteryFromIntent(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        if (level >= 0) {
            batteryPercent = (level * 100) / scale
        }
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }
}
