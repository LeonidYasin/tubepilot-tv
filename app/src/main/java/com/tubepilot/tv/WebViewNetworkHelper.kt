package com.tubepilot.tv

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.webkit.WebView

/**
 * Keeps Android [WebView] network state synchronized with real device connectivity
 * (including active VPN tunnels that lack `NET_CAPABILITY_VALIDATED`) so Chromium
 * does not expose `navigator.onLine === false` to sites like Yandex Passport.
 */
object WebViewNetworkHelper {

    internal fun shouldTreatNetworkAsOnline(
        hasValidatedInternet: Boolean,
        hasInternetCapability: Boolean,
        hasVpnTransport: Boolean,
        hasLegacyConnected: Boolean = false
    ): Boolean {
        return hasValidatedInternet || hasInternetCapability || hasVpnTransport || hasLegacyConnected
    }

    fun isDeviceOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            @Suppress("DEPRECATION")
            val networks = runCatching { cm.allNetworks }.getOrNull().orEmpty()
            for (network in networks) {
                val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull() ?: continue
                if (hasUsableCapabilities(caps)) {
                    return true
                }
            }
            val activeCaps = runCatching { cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } }.getOrNull()
            return activeCaps != null && hasUsableCapabilities(activeCaps)
        }
        @Suppress("DEPRECATION")
        val activeInfo = runCatching { cm.activeNetworkInfo }.getOrNull()
        @Suppress("DEPRECATION")
        return shouldTreatNetworkAsOnline(
            hasValidatedInternet = false,
            hasInternetCapability = false,
            hasVpnTransport = false,
            hasLegacyConnected = activeInfo?.isConnectedOrConnecting == true
        )
    }

    private fun hasUsableCapabilities(caps: NetworkCapabilities): Boolean {
        val validated = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } else {
            false
        }
        val internet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        return shouldTreatNetworkAsOnline(validated, internet, vpn)
    }

    fun syncWebViewNetwork(webView: WebView?): Boolean {
        val wv = webView ?: return false
        val online = isDeviceOnline(wv.context)
        wv.setNetworkAvailable(online)
        return online
    }

    fun registerNetworkCallback(
        context: Context,
        onNetworkChanged: () -> Unit
    ): ConnectivityManager.NetworkCallback? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onNetworkChanged()
            override fun onLost(network: Network) = onNetworkChanged()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = onNetworkChanged()
        }
        return runCatching {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            callback
        }.getOrNull()
    }

    fun unregisterNetworkCallback(
        context: Context,
        callback: ConnectivityManager.NetworkCallback?
    ) {
        if (callback == null) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }
}
