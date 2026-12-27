import SwiftUI
import IchorCore

/// What a tapped box of the network graph is, as a popover beside it: kind, name, namespace,
/// detail and health, then what can be done from there. A host opens in the browser, a node
/// opens its screen, a pod opens its logs and actions or can be deleted so its controller starts
/// a fresh one (through the pod component: its confirmation, its outcome, the reload).
struct ArgoNetDetails: View {
    let node: NetMapNode
    /// The Talos node a Node box stands for, nil when unknown or unreachable.
    let nodeRef: NodeRef?
    /// The pod a Pod box stands for.
    let pod: KubePod?
    let openNode: (NodeRef) -> Void
    /// Asks the pod component to delete the pod (its confirmation first), the popover closed first.
    var delete: ((KubePod) -> Void)?
    /// Opens the pod sheet, the popover closed first; nil where nothing can.
    var openPod: ((KubePod) -> Void)?
    /// Opens the pod actions menu (the whole catalogue), the popover closed first.
    var podMenu: ((KubePod) -> Void)?

    @Environment(\.openURL) private var openURL

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                Image(systemName: node.kind.symbol)
                    .font(.title3)
                    .foregroundStyle(node.health.color)
                    .frame(width: 38, height: 38)
                    .background(
                        node.health.color.opacity(0.15), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                VStack(alignment: .leading, spacing: 1) {
                    Text(verbatim: node.kind.rawValue).font(.caption).foregroundStyle(.secondary)
                    Text(verbatim: node.name).font(.headline.monospaced()).lineLimit(3).textSelection(.enabled)
                }
            }
            StatusPill(label: node.health.label, color: node.health.color)
            if !node.namespace.isEmpty {
                LabeledContent("Namespace") { Text(verbatim: node.namespace).font(.callout.monospaced()) }
            }
            if !node.detail.isEmpty {
                Text(verbatim: node.detail).font(.callout.monospaced()).foregroundStyle(.secondary).textSelection(
                    .enabled)
            }
            if node.shared {
                Label("Shared: not managed by this app", systemImage: "link").font(.caption).foregroundStyle(.secondary)
            }
            actions
        }
        .padding()
        .frame(minWidth: 260, idealWidth: 300, maxWidth: 340, alignment: .leading)
        .presentationCompactAdaptation(.popover)
        // The pod's own namespace, asked only for a pod box.
        .loadsKubeActionAccess(namespace: pod?.namespace)
    }

    @ViewBuilder private var actions: some View {
        if node.kind == .host, let url = URL(string: node.url), url.scheme == "https" || url.scheme == "http" {
            Button {
                openURL(url)
            } label: {
                Label("Open in browser", systemImage: "safari")
            }
            .buttonStyle(.borderedProminent)
        }
        if let nodeRef {
            Button {
                openNode(nodeRef)
            } label: {
                Label("Open node", systemImage: "cpu")
            }
            .buttonStyle(.borderedProminent)
        }
        if let pod, let openPod {
            Button {
                openPod(pod)
            } label: {
                Label("Open pod", systemImage: "cube")
            }
            .buttonStyle(.borderedProminent)
        }
        if let pod, let podMenu {
            Button {
                podMenu(pod)
            } label: {
                Label("Pod actions", systemImage: "ellipsis.circle")
            }
            .buttonStyle(.bordered)
        }
        if let pod, let delete {
            Button(role: .destructive) {
                delete(pod)
            } label: {
                Label("Delete pod…", systemImage: "trash")
            }
            .buttonStyle(.bordered)
            .disabled(node.detail.hasPrefix("Terminating"))
            .kubeGated(.deletePod)
            KubeDeniedNote(.deletePod)
        }
    }
}
