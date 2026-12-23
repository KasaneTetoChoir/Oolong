package oolong.client.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

fun isNetworkConnected(context: Context): Boolean {
    val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = connectivityManager.activeNetwork ?: return false
    val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

object NetworkUtil {
    @Volatile
    private var cachedWifi: Boolean? = null

    @Volatile
    private var callbackRegistered = false

    private fun ensureWifiCallback(context: Context) {
        if (callbackRegistered) return
        synchronized(this) {
            if (callbackRegistered) return
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cachedWifi = queryWifi(cm)
            runCatching {
                cm.registerDefaultNetworkCallback(
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                            cachedWifi = networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        }

                        override fun onLost(network: Network) {
                            cachedWifi = queryWifi(cm)
                        }

                        override fun onUnavailable() {
                            cachedWifi = false
                        }
                    },
                )
                callbackRegistered = true
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun queryWifi(cm: ConnectivityManager): Boolean {
        val active = cm.activeNetwork
        if (active != null) {
            val caps = cm.getNetworkCapabilities(active)
            if (caps != null) return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }
        return cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI)?.isConnected == true
    }

    @Suppress("DEPRECATION")
    fun isNetworkConnected(context: Context?): Boolean {
        if (context == null) {
            return false
        }
        val mConnectivityManager = context
            .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val mNetworkInfo = mConnectivityManager.activeNetworkInfo ?: return false
        return mNetworkInfo.isConnected
    }

    fun isWifiConnected(context: Context?): Boolean {
        if (context == null) {
            return false
        }
        ensureWifiCallback(context)
        cachedWifi?.let { return it }
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return queryWifi(cm)
    }

    @Suppress("DEPRECATION")
    fun isMobileConnected(context: Context?): Boolean {
        if (context == null) {
            return false
        }
        val mConnectivityManager = context
            .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val mMobileNetworkInfo = mConnectivityManager
            .getNetworkInfo(ConnectivityManager.TYPE_MOBILE) ?: return false
        return mMobileNetworkInfo.isConnected
    }
}
