import Foundation

/// Whether the phone itself can reach anything, apart from whether a cluster answers: when it
/// cannot, screens say so instead of a dial failure per node (Android's NetStatus).
public enum PhoneNetwork: Equatable, Sendable {
    /// A path through Wi-Fi, cellular or wired Ethernet: a cluster that does not answer is
    /// the cluster's (or the route's) problem.
    case online
    /// No network at all: airplane mode with no VPN, or nothing in range.
    case offline
    /// A VPN is up with nothing underneath it (airplane mode keeps Tailscale up): only its own
    /// hosts may answer, and DNS usually fails.
    case vpnDown
}

/// The phone's network from the system path, in this order: a carrier (a Wi-Fi, cellular or
/// wired interface) on a `satisfied` path is online; no carrier with a VPN up is vpnDown, the
/// path satisfied or not (on-demand tunnels may stay listed on an unsatisfied path); anything
/// else, an unsatisfied path with a carrier included, is offline.
public func phoneNetwork(satisfied: Bool, hasCarrier: Bool, vpnUp: Bool) -> PhoneNetwork {
    if hasCarrier { return satisfied ? .online : .offline }
    return vpnUp ? .vpnDown : .offline
}
