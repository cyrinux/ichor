import SwiftUI
import IchorCore

/// The phone's own network state, in the words of Android's OfflineNotice: when the phone has
/// no network, or a VPN with nothing underneath it, that is what to fix, not the cluster.
extension PhoneNetwork {
    var title: String {
        switch self {
        case .online: ""
        case .offline: String(localized: "You are offline")
        case .vpnDown: String(localized: "VPN has no connection")
        }
    }

    var explanation: String {
        switch self {
        case .online: ""
        case .offline:
            String(
                localized:
                    "This phone has no network. Connect to Wi-Fi or mobile data: this screen reloads by itself.")
        case .vpnDown:
            String(
                localized:
                    "A VPN is connected but nothing underneath it can carry traffic. Turn off airplane mode, or reconnect your VPN: this screen reloads by itself."
            )
        }
    }

    var icon: String { self == .vpnDown ? "icloud.slash" : "wifi.slash" }
}

/// In place of "Can't reach the cluster" while the phone has no network: what to fix, and
/// Retry. No per-node errors and no cluster recovery (endpoints, scan, sign in, import).
struct PhoneNetworkView: View {
    let network: PhoneNetwork
    let retry: () async -> Void

    var body: some View {
        ContentUnavailableView {
            Label(network.title, systemImage: network.icon)
        } description: {
            Text(network.explanation)
        } actions: {
            Button("Retry") { Task { await retry() } }.buttonStyle(.borderedProminent)
        }
    }
}

/// One line under the navigation bar while the phone is not online, read out by VoiceOver
/// when it appears; it goes away by itself when the network is back.
struct PhoneNetworkBanner: View {
    var body: some View {
        let network = VpnMonitor.shared.phone
        if network != .online {
            Label(network.title, systemImage: network.icon)
                .font(.footnote.weight(.medium))
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 16)
                .padding(.vertical, 6)
                .background(Color.orange.opacity(0.18))
                .accessibilityElement(children: .combine)
                .task(id: network) { announce(network.title) }
        }
    }
}

extension View {
    /// The offline / VPN-down banner of the shared monitor, under the navigation bar.
    func phoneNetworkBanner() -> some View {
        safeAreaInset(edge: .top, spacing: 0) { PhoneNetworkBanner() }
    }
}
