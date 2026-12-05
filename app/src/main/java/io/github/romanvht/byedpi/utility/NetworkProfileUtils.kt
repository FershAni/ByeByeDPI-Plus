package io.github.romanvht.byedpi.utility

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import io.github.romanvht.byedpi.R

enum class NetworkType {
    WIFI,
    MOBILE,
    OTHER,
}

object NetworkProfileUtils {
    private const val TAG = "NetworkProfileUtils"
    const val PREF_ENABLED = "network_profiles_enabled"
    const val PREF_CMD_WIFI = "byedpi_cmd_args_wifi"
    const val PREF_CMD_MOBILE = "byedpi_cmd_args_mobile"

    fun isEnabled(context: Context): Boolean =
        context.getPreferences().getBoolean(PREF_ENABLED, false)

    fun getCurrentNetworkType(context: Context): NetworkType {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkType.OTHER

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val capabilities = try {
                cm.getNetworkCapabilities(cm.activeNetwork)
            } catch (_: Exception) {
                null
            }
            val direct = when {
                capabilities == null -> NetworkType.OTHER
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkType.WIFI
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.MOBILE
                else -> NetworkType.OTHER
            }
            if (direct != NetworkType.OTHER) return direct

            // Fallback when activeNetwork is a VPN without underlying transport flags
            var hasMobile = false
            @Suppress("DEPRECATION")
            for (network in cm.allNetworks) {
                val caps = try {
                    cm.getNetworkCapabilities(network)
                } catch (_: Exception) {
                    null
                } ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                ) {
                    return NetworkType.WIFI
                }
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    hasMobile = true
                }
            }
            if (hasMobile) NetworkType.MOBILE else NetworkType.OTHER
        } else {
            @Suppress("DEPRECATION")
            val info = try {
                cm.activeNetworkInfo
            } catch (_: Exception) {
                null
            }
            @Suppress("DEPRECATION")
            when (info?.type) {
                ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_ETHERNET -> NetworkType.WIFI
                ConnectivityManager.TYPE_MOBILE -> NetworkType.MOBILE
                else -> NetworkType.OTHER
            }
        }
    }

    fun getActiveCmdArgs(context: Context, networkType: NetworkType = getCurrentNetworkType(context)): String {
        val prefs = context.getPreferences()
        val fallback = prefs.getCmdArgs()
        if (!prefs.getBoolean(PREF_ENABLED, false)) {
            return fallback
        }
        val key = keyForNetwork(networkType) ?: return fallback
        val specific = prefs.getString(key, null)
        return if (!specific.isNullOrBlank()) PresetUtils.upgradeLegacyInstantCmd(specific) else fallback
    }

    fun saveActiveCmdArgs(
        context: Context,
        command: String,
        commit: Boolean = false,
        networkType: NetworkType = getCurrentNetworkType(context),
    ) {
        val prefs = context.getPreferences()
        val enabled = prefs.getBoolean(PREF_ENABLED, false)
        val key = if (enabled) keyForNetwork(networkType) else null
        prefs.edit(commit = commit) {
            if (key != null) {
                putString(key, command)
                if (!prefs.contains("byedpi_cmd_args")) {
                    putString("byedpi_cmd_args", command)
                }
            } else {
                putString("byedpi_cmd_args", command)
            }
        }
    }

    fun saveForNetworkProfile(
        context: Context,
        command: String,
        commit: Boolean = true,
        networkType: NetworkType = getCurrentNetworkType(context),
    ) {
        val prefs = context.getPreferences()
        val key = keyForNetwork(networkType)
        if (key == null) {
            saveActiveCmdArgs(context, command, commit = commit, networkType = networkType)
            return
        }
        val previousCmd = prefs.getCmdArgs()
        val otherKey = if (networkType == NetworkType.WIFI) PREF_CMD_MOBILE else PREF_CMD_WIFI
        prefs.edit(commit = commit) {
            putBoolean(PREF_ENABLED, true)
            putString(key, command)
            if (prefs.getString(otherKey, null).isNullOrBlank() && previousCmd.isNotBlank()) {
                putString(otherKey, previousCmd)
            }
            if (!prefs.contains("byedpi_cmd_args")) {
                putString("byedpi_cmd_args", command)
            }
        }
    }

    fun getNetworkLabel(context: Context, networkType: NetworkType = getCurrentNetworkType(context)): String =
        when (networkType) {
            NetworkType.WIFI -> context.getString(R.string.network_profile_wifi)
            NetworkType.MOBILE -> context.getString(R.string.network_profile_mobile)
            NetworkType.OTHER -> context.getString(R.string.network_profile_other)
        }

    fun registerNetworkCallback(
        context: Context,
        onNetworkChanged: (NetworkType) -> Unit,
    ): ConnectivityManager.NetworkCallback? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val current = getCurrentNetworkType(context)
                if (current != NetworkType.OTHER) {
                    onNetworkChanged(current)
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    return
                }
                val current = getCurrentNetworkType(context)
                if (current != NetworkType.OTHER) {
                    onNetworkChanged(current)
                }
            }
        }

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.registerDefaultNetworkCallback(callback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, callback)
            }
            callback
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register network callback", e)
            null
        }
    }

    fun unregisterNetworkCallback(context: Context, callback: ConnectivityManager.NetworkCallback?) {
        if (callback == null) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            cm.unregisterNetworkCallback(callback)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister network callback", e)
        }
    }

    private fun keyForNetwork(networkType: NetworkType): String? = when (networkType) {
        NetworkType.WIFI -> PREF_CMD_WIFI
        NetworkType.MOBILE -> PREF_CMD_MOBILE
        NetworkType.OTHER -> null
    }
}
