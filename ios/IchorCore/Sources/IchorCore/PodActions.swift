import Foundation

// Mirrors go/ichorgo/kube_pod_actions.go: the pod action catalogue. The core decides which
// actions a pod has, in which order and whether each may run; every pod surface renders this
// list and nothing else. The app owns the labels and icons, keyed by PodActionID.

/// A pod action of the catalogue (its raw value: the id in the core), in the core's order.
public enum PodActionID: String, CaseIterable, Sendable {
    case logs, previousLogs, events, explain, logSearch, liveFlows
    case shell, portForward, yaml, openOwner, openNode
    case pin, share, copyName, addToHome, delete
}

/// Where openOwner (a workload) and openNode (kind "Node", no namespace) lead.
public struct PodActionTarget: Decodable, Equatable, Sendable {
    public let kind: String
    public let namespace: String
    public let name: String

    public init(kind: String, namespace: String = "", name: String) {
        self.kind = kind
        self.namespace = namespace
        self.name = name
    }

    private enum CodingKeys: String, CodingKey { case kind, namespace, name }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = try c.field(.kind, "")
        namespace = try c.field(.namespace, "")
        name = try c.field(.name, "")
    }
}

/// One action of a pod. `denied`: the permission RBAC refused, nil when allowed; `why`: a
/// reason that is not RBAC's ("terminating" on Delete); `unknown`: the review could not be
/// asked, the action stays enabled and the API server decides.
public struct PodActionItem: Equatable, Sendable {
    public let id: PodActionID
    public let group: String
    public let enabled: Bool
    public let destructive: Bool
    public let unknown: Bool
    public let denied: KubeAccess?
    public let why: String
    public let target: PodActionTarget?

    public init(
        id: PodActionID, group: String, enabled: Bool = true, destructive: Bool = false, unknown: Bool = false,
        denied: KubeAccess? = nil, why: String = "", target: PodActionTarget? = nil
    ) {
        self.id = id
        self.group = group
        self.enabled = enabled
        self.destructive = destructive
        self.unknown = unknown
        self.denied = denied
        self.why = why
        self.target = target
    }
}

/// An action as the core writes it, whatever its id.
private struct PodActionWire: Decodable {
    let id: String
    let group: String
    let enabled: Bool
    let destructive: Bool
    let unknown: Bool
    let denied: KubeAccess?
    let why: String
    let target: PodActionTarget?

    private enum CodingKeys: String, CodingKey { case id, group, enabled, destructive, unknown, denied, why, target }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.field(.id, "")
        group = try c.field(.group, "")
        enabled = try c.field(.enabled, true)
        destructive = try c.field(.destructive, false)
        unknown = try c.field(.unknown, false)
        denied = try c.decodeIfPresent(KubeAccess.self, forKey: .denied)
        why = try c.field(.why, "")
        target = try c.decodeIfPresent(PodActionTarget.self, forKey: .target)
    }

    /// The action this app knows by its id, nil for one a newer core added.
    var item: PodActionItem? {
        guard let action = PodActionID(rawValue: id) else { return nil }
        return PodActionItem(
            id: action, group: group, enabled: enabled, destructive: destructive, unknown: unknown, denied: denied,
            why: why, target: target)
    }
}

/// A pod's actions (KubePodActions), in the core's order; an id from a newer core is dropped.
/// `found` false: the pod is gone, `pod` is nil and only the actions that make sense without it
/// are listed.
public struct PodActionList: Decodable, Equatable, Sendable {
    public let namespace: String
    public let name: String
    public let found: Bool
    public let pod: KubePod?
    public let actions: [PodActionItem]

    public init(
        namespace: String, name: String, found: Bool = true, pod: KubePod? = nil, actions: [PodActionItem] = []
    ) {
        self.namespace = namespace
        self.name = name
        self.found = found
        self.pod = pod
        self.actions = actions
    }

    private enum CodingKeys: String, CodingKey { case namespace, name, found, pod, actions }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        namespace = try c.field(.namespace, "")
        name = try c.field(.name, "")
        found = try c.field(.found, true)
        pod = try c.decodeIfPresent(KubePod.self, forKey: .pod)
        actions = try c.field(.actions, [PodActionWire]()).compactMap(\.item)
    }

    /// The action `id`, nil when it is not listed for this pod.
    public func action(_ id: PodActionID) -> PodActionItem? {
        actions.first { $0.id == id }
    }
}

/// What the app tells the core about itself: its platform, whether AI diagnosis is on and
/// whether the cluster has a logs backend.
public struct PodActionsClient: Encodable, Equatable, Sendable {
    public let platform: String
    public let ai: Bool
    public let logsBackend: Bool

    public init(platform: String = "ios", ai: Bool = false, logsBackend: Bool = false) {
        self.platform = platform
        self.ai = ai
        self.logsBackend = logsBackend
    }

    /// The iPhone app with neither AI diagnosis nor a logs backend.
    public static let ios = PodActionsClient()

    /// As the core reads it.
    public var json: String {
        (try? JSONEncoder().encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? ""
    }
}
