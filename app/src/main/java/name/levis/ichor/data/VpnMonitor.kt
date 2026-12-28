package name.levis.ichor.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import name.levis.ichor.R
import name.levis.ichor.ui.LocalizedException
import name.levis.ichor.ui.UiText

/** The cluster on screen is set to be reached over a VPN only, and none is up. */
class VpnRequiredException : LocalizedException(UiText.Res(R.string.common_vpn_required))

/** Whether this app's traffic goes through a VPN (its default network is one). */
class VpnMonitor(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private val _up = MutableStateFlow(isUp())

    /** Follows the default network, so screens can reload once the VPN connects. */
    val up: StateFlow<Boolean> = _up.asStateFlow()

    private val _networkChanges = MutableStateFlow(0)

    /**
     * Bumped each time the default network changes (Wi-Fi, mobile data, a VPN coming or going),
     * so a cluster that did not answer is tried again at once.
     */
    val networkChanges: StateFlow<Int> = _networkChanges.asStateFlow()

    init {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                _up.value = isUp()
                _networkChanges.update { it + 1 }
            }

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                _up.value = isUp()
            }

            override fun onLost(network: Network) {
                _up.value = isUp()
                _networkChanges.update { it + 1 }
            }
        }
        connectivity.registerDefaultNetworkCallback(callback)
        // A VPN that is not the default network either (airplane mode keeps Tailscale up).
        connectivity.registerNetworkCallback(
            NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build(),
            callback,
        )
    }

    /** Asked at each call rather than read from [up]: the worker may run before the callback reported. */
    fun isUp(): Boolean = vpnNetwork() != null

    /** The VPN's network, default or not: airplane mode keeps one up with nothing underneath it. */
    private fun vpnNetwork() = connectivity.allNetworks
        .firstOrNull { connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
}
