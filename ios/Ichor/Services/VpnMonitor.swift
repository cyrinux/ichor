import Foundation
import IchorCore
import Network
import Observation

/// Whether a VPN is up, followed with NWPathMonitor (see IchorCore.vpnIsUp: a tunnel interface
/// in the current path, or the default route through one). iOS has no public "VPN connected"
/// API; tunnels (utun, ipsec, ppp) only show up in the path while the VPN is connected.
/// The same path says whether the phone has a network at all (`phone`, IchorCore.phoneNetwork).
@Observable
@MainActor
final class VpnMonitor {
    static let shared = VpnMonitor()

    private(set) var up = false
    /// Online, offline, or a VPN with nothing underneath it: screens say so instead of a dial error.
    private(set) var phone: PhoneNetwork = .online
    /// Called each time a VPN comes up, so a VPN-only cluster on screen reloads.
    @ObservationIgnored var onConnect: (() -> Void)?
    @ObservationIgnored private let monitor = NWPathMonitor()

    private init() {
        // @Sendable: called on the monitor's queue, so it must not inherit the main actor.
        monitor.pathUpdateHandler = { @Sendable path in
            let isUp = Self.isUp(path)
            let phone = Self.phone(path, vpnUp: isUp)
            Task { @MainActor in VpnMonitor.shared.update(isUp, phone: phone) }
        }
        monitor.start(queue: DispatchQueue(label: "name.levis.ichor.vpn-monitor"))
    }

    private func update(_ isUp: Bool, phone: PhoneNetwork) {
        if phone != self.phone { self.phone = phone }
        guard isUp != up else { return }
        up = isUp
        if isUp { onConnect?() }
    }

    nonisolated static func isUp(_ path: NWPath) -> Bool {
        vpnIsUp(
            interfaces: path.availableInterfaces.map { PathInterface(name: $0.name, isOther: $0.type == .other) },
            usesOther: path.usesInterfaceType(.other))
    }

    /// A carrier is a Wi-Fi, cellular or wired interface in the path: a tunnel alone carries nothing.
    nonisolated static func phone(_ path: NWPath, vpnUp: Bool) -> PhoneNetwork {
        let carriers: [NWInterface.InterfaceType] = [.wifi, .cellular, .wiredEthernet]
        return phoneNetwork(
            satisfied: path.status == .satisfied,
            hasCarrier: path.availableInterfaces.contains { carriers.contains($0.type) },
            vpnUp: vpnUp)
    }

    /// The current answer, read once from a fresh monitor: for background checks, which may
    /// run before the shared monitor reported.
    nonisolated static func currentlyUp() async -> Bool {
        await withCheckedContinuation { continuation in
            let monitor = NWPathMonitor()
            let once = OnceFlag()
            monitor.pathUpdateHandler = { path in
                guard once.claim() else { return }
                monitor.cancel()
                continuation.resume(returning: isUp(path))
            }
            monitor.start(queue: DispatchQueue(label: "name.levis.ichor.vpn-check"))
        }
    }
}

/// True for the first caller only (path updates come on one queue, but may repeat).
private final class OnceFlag: Sendable {
    private let claimed = Locked(false)

    func claim() -> Bool {
        claimed.withLock { claimed in
            if claimed { return false }
            claimed = true
            return true
        }
    }
}
