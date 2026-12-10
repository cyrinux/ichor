import SwiftUI
import IchorCore

/// The pods of the scope's namespace (every namespace by default) with the status `kubectl get
/// pods` shows, unhealthy ones first once every page is loaded, their logs through the
/// Kubernetes API (the previous run's too), and a delete action so a controller starts a fresh
/// one (os:admin).
struct PodsList: View {
    let list: PagedList<KubePod>
    let control: KubeScopeControl
    let query: String
    /// A share link's pod: its logs open once listed.
    @Binding var focus: String?
    /// Opens Clean up dead pods for the namespace listed; nil: no such row.
    var onCleanUp: (() -> Void)?

    @Environment(AppModel.self) private var model
    /// Pod usage from metrics-server, by pod id; empty without it (no bars nor sort then).
    @State private var top: [String: KubeTopPod] = [:]
    @State private var topRefreshes = 0
    @State private var sort = TopSort.name

    /// This cluster's dead-pod sweep, running or the last one.
    private var sweep: PodSweepState? {
        guard let state = PodSweepJob.shared.state, state.context == model.activeContext else { return nil }
        return state
    }

    var body: some View {
        KubeListFrame(control: control, list: list, query: query, namespaces: podNamespaces) { load in
            let selected = control.scope.namespace
            // Sorted once complete; image search only when every row carries its images.
            let filtered = filterPods(
                load.items, namespace: selected, query: query, sorted: load.done, searchImages: load.detailed)
            let shown = filtered.sortedByUsage(sort) { top[$0.id] }
            List {
                if let sweep, sweep.running { PodSweepRow(sweep: sweep) }
                KubeDeniedSection(actions: [.deletePod], namespace: selected ?? "")
                // On the tab it acts on; greyed with the reason when the credentials may not
                // delete pods here. The sheet lists the pods first and refuses the demo.
                if let onCleanUp {
                    VStack(alignment: .leading, spacing: 4) {
                        Button(action: onCleanUp) { Label("Clean up dead pods", systemImage: "sparkles") }
                            .kubeGated(.sanitizePods)
                        KubeDeniedNote(.sanitizePods)
                    }
                }
                if !top.isEmpty {
                    TopSortPicker(sort: $sort).listRowSeparator(.hidden)
                }
                Section {
                    ForEach(shown) { pod in
                        PodListRow(pod: pod, showNamespace: selected == nil, usage: top[pod.id])
                    }
                    if load.hasMore && query.isEmpty { LoadMoreRow { list.loadMore(model: model) } }
                }
            }
            .emptyOverlay(shown.isEmpty, query: query) { ContentUnavailableView("No pods", systemImage: "cube") }
            .refreshable {
                await list.refresh(model: model)
                topRefreshes += 1
            }
            .themedBackground()
            .accessibilityIdentifier(SmokeID.screen("pods"))
            .task(id: "\(selected ?? "")#\(topRefreshes)") {
                let usage = try? await model.client?.topPods(namespace: selected)
                top = usage?.available == true ? usage?.byKey ?? [:] : [:]
            }
        }
        // The pods a sweep deleted go from the list once it ended.
        .onChange(of: sweep?.running) { was, now in
            if was == true, now == false { Task { await list.refresh(model: model) } }
        }
        .background { PodFocusOpener(pods: list.loadedItems, focus: $focus) }
        .podActionsHost { await list.refresh(model: model) }
    }
}

/// Opens the pod sheet of a share link's pod once it is listed (through the screen's host).
private struct PodFocusOpener: View {
    let pods: [KubePod]
    @Binding var focus: String?

    @Environment(PodActionsModel.self) private var actions

    var body: some View {
        Color.clear
            .task(id: pods.map(\.id)) {
                guard let focus, let pod = pods.first(where: { $0.id == focus }) else { return }
                actions.open(pod)
                self.focus = nil
            }
    }
}

/// A dead-pod sweep running above the pods: where, how far, a bar.
private struct PodSweepRow: View {
    let sweep: PodSweepState

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(verbatim: PodSweepJob.title(sweep)).font(.subheadline)
            Text(verbatim: PodSweepJob.step(sweep)).font(.caption).foregroundStyle(.secondary).monospacedDigit()
            ProgressView(value: sweep.fraction)
        }
        .accessibilityElement(children: .combine)
        .listRowSeparator(.hidden)
    }
}

/// A pod: name, namespace and node (when asked), status, readiness, restarts, usage; a spinner while
/// it is being deleted. Its gestures come from `podRow`.
struct PodRow: View {
    let pod: KubePod
    let showNamespace: Bool
    var showNode = true
    /// CPU and memory in use, from metrics-server when there is one.
    var usage: KubeTopPod?
    let deleting: Bool

    @State private var explainingPull = false

    var body: some View {
        HStack {
            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: pod.name)
                    .font(.callout.monospaced())
                    .lineLimit(1)
                    .truncationMode(.middle)
                Text(
                    verbatim: [showNamespace ? pod.namespace : nil, showNode && !pod.node.isEmpty ? pod.node : nil]
                        .compactMap { $0 }.joined(separator: " · ")
                )
                .font(.caption)
                .foregroundStyle(.secondary)
                HStack(spacing: 8) {
                    Text(verbatim: pod.status)
                        .font(.caption.monospaced())
                        .foregroundStyle(statusColor)
                    Text("\(pod.ready)/\(pod.containers) ready")
                        .foregroundStyle(.secondary)
                    if pod.restarts > 0 {
                        Text("restarts: \(pod.restarts)")
                            .foregroundStyle(pod.healthy ? Color.secondary : Color.orange)
                    }
                }
                .font(.caption)
                .monospacedDigit()
                if let pull = pod.pull {
                    // Why the image cannot be pulled; tap for the kubelet's message and a hint.
                    Button {
                        explainingPull = true
                    } label: {
                        Label(pull.title.text, systemImage: "exclamationmark.triangle")
                            .font(.caption)
                            .foregroundStyle(Color.statusWarn)
                            .multilineTextAlignment(.leading)
                    }
                    .buttonStyle(.borderless)
                }
                if let usage { PodUsageView(top: usage).padding(.trailing, 8) }
            }
            Spacer()
            if deleting { ProgressView() }
        }
        .sheet(isPresented: $explainingPull) {
            if let pull = pod.pull { PullProblemSheet(pod: pod, pull: pull) }
        }
    }

    private var statusColor: Color {
        if pod.healthy { return .green }
        return pod.transitional ? .orange : .red
    }
}
