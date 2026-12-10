import Foundation

// What each pod action of the catalogue (PodActions.swift) does on iOS, decided here so it is
// tested on Linux: the app's pod component (Views/Pod) only renders it.

/// The reason the core gives for a Delete disabled while the pod terminates.
public let podWhyTerminating = "terminating"

/// A page of the pod sheet. `logs` and `previousLogs` are its root (the log, of the running or
/// the previous container); the others are pushed inside the sheet's navigation stack.
public enum PodSheetPage: Hashable, Sendable {
    case logs, previousLogs
    case events, explain, logSearch, liveFlows, shell, portForward, yaml
    /// The owning workload: kind ("Deployment", "StatefulSet", "DaemonSet"), namespace, name.
    case owner(kind: String, namespace: String, name: String)
    /// The node the pod is scheduled on, by its Kubernetes name.
    case node(name: String)

    /// Shown at the sheet's root rather than pushed.
    public var isRoot: Bool { self == .logs || self == .previousLogs }
}

/// What running a pod action does.
public enum PodActionEffect: Equatable, Sendable {
    /// Opens the pod sheet (or moves it) on this page.
    case sheet(PodSheetPage)
    case pin, share, copyName
    /// Asks to delete the pod, with the confirmation.
    case confirmDelete
}

extension PodActionID {
    /// The SF Symbol of the action, in the menu, the sheet and the row's swipes.
    public var symbol: String {
        switch self {
        case .logs: "doc.text"
        case .previousLogs: "clock.arrow.circlepath"
        case .events: "bell.badge"
        case .explain: "sparkles"
        case .logSearch: "text.magnifyingglass"
        case .liveFlows: "point.3.filled.connected.trianglepath.dotted"
        case .shell: "terminal"
        case .portForward: "arrow.left.arrow.right.circle"
        case .yaml: "curlybraces"
        case .openOwner: "square.stack.3d.up"
        case .openNode: "server.rack"
        case .pin: "pin"
        case .share: "link"
        case .copyName: "doc.on.doc"
        case .addToHome: "plus.square.on.square"
        case .delete: "trash"
        }
    }
}

extension PodActionItem {
    /// What running this action does; nil when it is disabled, when its target is missing, or
    /// for an action iOS does not have (Add to home screen, Android only).
    public var effect: PodActionEffect? {
        guard enabled else { return nil }
        // No default: an action added to the catalogue fails to compile until it is handled.
        switch id {
        case .logs: return .sheet(.logs)
        case .previousLogs: return .sheet(.previousLogs)
        case .events: return .sheet(.events)
        case .explain: return .sheet(.explain)
        case .logSearch: return .sheet(.logSearch)
        case .liveFlows: return .sheet(.liveFlows)
        case .shell: return .sheet(.shell)
        case .portForward: return .sheet(.portForward)
        case .yaml: return .sheet(.yaml)
        case .openOwner:
            guard let target, !target.name.isEmpty else { return nil }
            return .sheet(.owner(kind: target.kind, namespace: target.namespace, name: target.name))
        case .openNode:
            guard let target, !target.name.isEmpty else { return nil }
            return .sheet(.node(name: target.name))
        case .pin: return .pin
        case .share: return .share
        case .copyName: return .copyName
        case .addToHome: return nil
        case .delete: return .confirmDelete
        }
    }

    /// Disabled while the pod terminates (not a refusal of the account).
    public var terminating: Bool { !enabled && why == podWhyTerminating }
}

/// `actions` cut into their groups (observe, act, navigate, share, danger), in the core's order:
/// one menu section each. Add to home screen (Android only) is left out.
public func podActionGroups(_ actions: [PodActionItem]) -> [[PodActionItem]] {
    actions.filter { $0.id != .addToHome }.reduce(into: [[PodActionItem]]()) { groups, item in
        if let last = groups.last?.last, last.group == item.group {
            groups[groups.count - 1].append(item)
        } else {
            groups.append([item])
        }
    }
}

extension KubePod {
    /// Deleting it now does nothing more: it is already going away.
    public var isTerminating: Bool { status == "Terminating" }

    /// Only its namespace and name are known (a pod named on another screen, a link): the core
    /// reads it rather than trusting the rest, and says when it no longer exists.
    public var isNameOnly: Bool {
        status.isEmpty && created == 0 && node.isEmpty && containers == 0 && containerNames.isEmpty
    }

    /// What the core is given with the pod's catalogue: the pod itself when a list read it, nil
    /// when only its name is known (the core reads it then).
    public var catalogueInput: KubePod? { isNameOnly ? nil : self }
}

extension PodActionList {
    /// The pod no longer exists: the sheet says so and shows its events.
    public var isGone: Bool { !found }
}
