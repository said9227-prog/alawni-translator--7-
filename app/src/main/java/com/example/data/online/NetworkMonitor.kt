package com.example.data.online

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

interface NetworkMonitor {
  fun isOnline(): Boolean

  fun observeIsOnline(): Flow<Boolean>
}

class AndroidNetworkMonitor(context: Context) : NetworkMonitor {
  private val connectivityManager =
    context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

  override fun isOnline(): Boolean {
    val activeNetwork = connectivityManager.activeNetwork ?: return false
    val caps = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
      (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
  }

  override fun observeIsOnline(): Flow<Boolean> =
    callbackFlow {
      trySend(isOnline())
      val callback =
        object : ConnectivityManager.NetworkCallback() {
          override fun onAvailable(network: Network) {
            trySend(isOnline())
          }

          override fun onLost(network: Network) {
            trySend(isOnline())
          }

          override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities,
          ) {
            trySend(isOnline())
          }
        }
      runCatching { connectivityManager.registerDefaultNetworkCallback(callback) }
      awaitClose { runCatching { connectivityManager.unregisterNetworkCallback(callback) } }
    }.distinctUntilChanged()
}
