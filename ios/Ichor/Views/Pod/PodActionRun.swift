import SwiftUI
import UniformTypeIdentifiers
import IchorCore

// What each pod action of the core's catalogue looks like and leads to on iOS. What it does is
// decided in IchorCore (`PodActionItem.effect`); here are its label, the reason it is dimmed,
// and the page each `PodSheetPage` pushes inside the pod sheet.

extension PodActionID {
    /// The action's label; nil for Add to home screen (Android only). Pin and Share are drawn by
    /// PinButton and ShareLinkButton; Open in the logs backend says the backend's name when
    /// known (`podActionTitle`).
    var title: String? {
        switch self {
        case .logs: String(localized: "Logs")
        case .previousLogs: String(localized: "Previous run")
        case .events: CheckupText.kubeEventsTitle
        case .explain: String(localized: "Explain with AI")
        case .logSearch: String(localized: "Log search")
        case .liveFlows: String(localized: "Live flows")
        case .shell: String(localized: "Shell")
        case .portForward: String(localized: "Port forward")
        // Kubernetes' own word, as the object screen's tab.
        case .yaml: "YAML"
        case .openOwner: String(localized: "Open workload")
        case .openNode: String(localized: "Open node")
        case .pin: String(localized: "Pin")
        case .share: String(localized: "Share link")
        case .copyName: String(localized: "Copy name")
        case .addToHome: nil
        case .delete: String(localized: "Delete")
        }
    }
}

/// The label of `id`, with the logs backend's name for Open in the logs backend.
func podActionTitle(_ id: PodActionID, logsBackend: PromSource?) -> String? {
    if id == .logSearch, let logsBackend { return openInLogsBackendTitle(logsBackend) }
    return id.title
}

extension PodActionItem {
    /// Why it is dimmed: what the account may not do, or that the pod is already terminating;
    /// nil when it is enabled.
    var reason: String? {
        guard !enabled else { return nil }
        if let denied { return denied.deniedText }
        return terminating ? String(localized: "The pod is already terminating") : nil
    }
}

/// What the core is told about this app: iOS, whether AI diagnosis is on and whether the
/// cluster has a logs backend (resolved once per cluster, then kept).
@MainActor
func podActionsClient(model: AppModel, ai: AISettings) async -> (PodActionsClient, PromSource?) {
    var backend: PromSource?
    if let client = model.client, let fingerprint = model.activeSummary?.fingerprint {
        backend = await LogsBackendStore.resolve(fingerprint, with: client)
    }
    return (PodActionsClient(platform: "ios", ai: ai.enabled, logsBackend: backend != nil), backend)
}

/// Device-only pasteboard: what is copied from a cluster can be sensitive.
func copyToDevicePasteboard(_ text: String) {
    UIPasteboard.general.setItems([[UTType.utf8PlainText.identifier: text]], options: [.localOnly: true])
}

/// A page pushed inside the pod sheet's navigation stack. `container` is the one picked for
/// the log (the shell opens in it); the logs are the sheet's root and never pushed.
struct PodSheetDestination: View {
    let page: PodSheetPage
    let pod: KubePod
    let container: String
    let logsBackend: PromSource?

    var body: some View {
        switch page {
        case .logs, .previousLogs: EmptyView()
        case .events: KubeEventsPage(namespace: pod.namespace, kind: "Pod", name: pod.name)
        case .explain:
            ExplainPage(
                subject: .pod(namespace: pod.namespace, name: pod.name),
                note: podExplainNote(namespace: pod.namespace, name: pod.name, status: pod.status))
        case .logSearch:
            LogSearchView(
                initialQuery: TalosClient.logsPodQuery(
                    kind: logsBackend?.kind ?? "", namespace: pod.namespace, pod: pod.name))
        case .liveFlows: PodFlowsPage(pod: pod)
        // In the container picked for the log; "" lets Kubernetes pick the only one.
        case .shell: PodShellView(namespace: pod.namespace, pod: pod.name, container: container)
        case .portForward: PortForwardView(namespace: pod.namespace, pod: pod.name)
        case .yaml:
            KubeObjectView(
                resource: KubeAPIResource(resource: "pods", kind: "Pod"), namespace: pod.namespace, name: pod.name)
        case .owner(let kind, let namespace, let name):
            KubernetesView(
                focus: KubeFocus(tab: .workloads, id: "\(kind)/\(namespace)/\(name)", namespace: namespace, name: name))
        case .node(let name):
            KubeObjectView(
                resource: KubeAPIResource(resource: "nodes", kind: "Node", namespaced: false), namespace: "",
                name: name)
        }
    }
}

/// The pod's live flows: the cluster's flow source is read first (Cilium with Hubble, or Calico
/// with Whisker), as the Kubernetes screen does.
private struct PodFlowsPage: View {
    let pod: KubePod

    @Environment(AppModel.self) private var model
    @State private var cilium: CiliumStatus?

    var body: some View {
        Group {
            if let cilium {
                LiveFlowsView(cilium: cilium, filter: HubbleFilter(namespace: pod.namespace, pod: pod.name))
            } else {
                ProgressView()
            }
        }
        .task {
            cilium = (try? await model.client?.cilium()) ?? CiliumStatus()
        }
    }
}
