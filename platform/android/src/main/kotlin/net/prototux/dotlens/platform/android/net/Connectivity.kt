package net.prototux.nothingeven.platform.android.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Whether the phone has a default network, for retries that wait for one (the unsynced notes, D40). Any network
 * counts, validated or not: the user's servers are often on the LAN, which Android's internet check does not
 * see. Needs ACCESS_NETWORK_STATE.
 */
fun Context.onlineFlow(): Flow<Boolean> = callbackFlow {
    val cm = applicationContext.getSystemService(ConnectivityManager::class.java)
    if (cm == null) {
        close()
        return@callbackFlow
    }
    trySend(cm.activeNetwork != null)
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            trySend(true)
        }

        // The default network went; a new default one arrives through onAvailable.
        override fun onLost(network: Network) {
            trySend(false)
        }
    }
    cm.registerDefaultNetworkCallback(callback)
    awaitClose { cm.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()
