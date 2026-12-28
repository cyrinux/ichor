package name.levis.ichor.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import name.levis.ichor.TalosApp

/**
 * Whether this phone can reach anything at all, apart from whether a cluster answers: a cluster
 * on a VPN-only network without that VPN is [Online] here and held back by [VpnRequiredException].
 */
sealed interface NetStatus {
    /** A validated default network (Wi-Fi, mobile data, or a VPN over one). */
    data object Online : NetStatus

    /** A default network with no validated internet yet: captive portal, weak Wi-Fi. */
    data object Unverified : NetStatus

    /**
     * No default network but a VPN is still registered (Tailscale, a work tunnel): common after
     * airplane mode, where the tunnel is up with nothing underneath and only its own hosts fail.
     */
    data class VpnOnly(val since: Long) : NetStatus

    /** No network at all: airplane mode with no VPN, or nothing in range. */
    data class Offline(val since: Long) : NetStatus
}

/**
 * Watches the phone's networks so every screen can say "you are offline" or "you are off your VPN"
 * instead of showing a raw dial failure, and retry the reads that failed when a network comes back.
 */
class NetMonitor(context: Context, private val now: () -> Long = { System.currentTimeMillis() }) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private val _status = MutableStateFlow(statusOf())

    val status: StateFlow<NetStatus> = _status.asStateFlow()

    private val _changes = MutableStateFlow(0)

    /** Bumped on each change of a network, wherever the app is: screens retry on it. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    init {
        // Every network, not just the default one: an airplane-mode phone can still hold a VPN
        // (Tailscale, a work tunnel) as a non-default network, and a VPN-only cluster is reachable.
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = publish()

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = publish()

            override fun onLost(network: Network) = publish()

            override fun onUnavailable() = publish()
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivity.registerNetworkCallback(request, callback)
        connectivity.registerDefaultNetworkCallback(callback)
    }

    private fun publish() {
        val previous = _status.value
        val next = statusOf()
        _status.value = when {
            next is NetStatus.Offline && previous is NetStatus.Offline -> previous
            next is NetStatus.VpnOnly && previous is NetStatus.VpnOnly -> previous
            else -> next
        }
        _changes.value += 1
    }

    private fun statusOf(): NetStatus {
        val caps = connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities)
        val onVpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        // A VPN is not a network of its own: with nothing underneath it (airplane mode keeps
        // Tailscale up) the VPN still says INTERNET and VALIDATED, while only the tailnet's
        // hosts may answer and DNS usually fails. Online only when a real transport carries it.
        if (onVpn) {
            val hasCarrier = connectivity.allNetworks
                .mapNotNull(connectivity::getNetworkCapabilities)
                .any { !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
            return if (hasCarrier) NetStatus.Online else NetStatus.VpnOnly(now())
        }
        if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) NetStatus.Online else NetStatus.Unverified
        }
        val vpn = connectivity.allNetworks
            .mapNotNull(connectivity::getNetworkCapabilities)
            .firstOrNull { it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
        return if (vpn != null) NetStatus.VpnOnly(now()) else NetStatus.Offline(now())
    }

    /** Whether a call is worth trying at all, asked at each call: a callback may not have run yet. */
    val isOnline: Boolean
        get() = connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}

/** The app's one network monitor: screens say "you are offline" instead of a cluster failure. */
val TalosApp.net: NetMonitor get() = netMonitor

private val netMonitors = java.util.WeakHashMap<TalosApp, NetMonitor>()

private val TalosApp.netMonitor: NetMonitor
    get() = synchronized(netMonitors) { netMonitors.getOrPut(this) { NetMonitor(this) } }
