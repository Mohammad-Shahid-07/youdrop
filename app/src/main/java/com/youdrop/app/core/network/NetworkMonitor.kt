package com.youdrop.app.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Lightweight connectivity probe used by download recovery logic.
 *
 * We deliberately keep this a polling check instead of registering a long-lived NetworkCallback:
 * the download executor and queue loop already run in a cancellable coroutine and can poll with a
 * short delay while showing a "Waiting for network..." progress state. Polling also works across
 * transient network changes without leaking callbacks when tasks are paused/cancelled.
 */
object NetworkMonitor {

    fun isOnline(context: Context): Boolean {
        return try {
            val connectivity = context.applicationContext
                .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = connectivity.activeNetwork ?: return false
            val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        } catch (e: Exception) {
            // Fail open: if the platform cannot report connectivity, let the request determine
            // success/failure rather than blocking a download forever.
            true
        }
    }

    fun statusLabel(context: Context): String {
        val online = isOnline(context)
        return if (online) "online" else "offline"
    }
}
