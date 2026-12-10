import SwiftUI
import IchorCore

/// The pod sheet: the last lines of a pod's log through the Kubernetes API, like `kubectl logs
/// --tail` (os:admin), with the previous run's (`--previous`) when its containers restarted:
/// Talos only keeps the running container's. A pod with several containers asks which one. A
/// row read from a Table (a large cluster's) has no containers nor last termination: the pod is
/// read in full first. Follow streams new lines (`kubectl logs -f`) while the sheet is open.
/// Its menu lists the pod's actions from the core's catalogue, in its order, a refused one
/// dimmed with the reason; each opens inside the sheet (`PodSheetDestination`). `start` is the
/// page it opens on; `onDelete` deletes the pod once confirmed (the host's, which closes the
/// sheet), nil to delete from here. A pod that no longer exists says so and opens on its events.
struct PodLogsSheet: View {
    let pod: KubePod
    let onDelete: ((KubePod) -> Void)?

    init(pod: KubePod, start: PodSheetPage = .logs, onDelete: ((KubePod) -> Void)? = nil) {
        self.pod = pod
        self.onDelete = onDelete
        _containers = State(initialValue: pod.containerNames)
        _container = State(initialValue: pod.containerNames.count > 1 ? pod.containerNames[0] : "")
        _previous = State(initialValue: start == .previousLogs)
        _path = State(initialValue: start.isRoot ? [] : [start])
    }

    @Environment(AppModel.self) private var model
    @Environment(AISettings.self) private var ai
    @Environment(\.dismiss) private var dismiss
    @State private var state: LoadState<PodLogSnapshot> = .loading
    /// The pages pushed over the log.
    @State private var path: [PodSheetPage]
    @State private var previous: Bool
    @State private var filter = LogFilter()
    /// "" lets Kubernetes pick the only container.
    @State private var container: String
    /// The pod's containers (from the API's error with an older core).
    @State private var containers: [String]
    @State private var message: String?
    /// Bumped by Refresh: part of the load task's id, so a refresh replaces the running load.
    @State private var refreshes = 0
    /// The latest load: an older one (the Go call ignores cancellation) never lands after it.
    @State private var generation = 0
    /// The pod read in full when the row lacked its containers; nil until then, or if that failed.
    @State private var detail: KubePod?
    /// Whether the full pod was asked for already.
    @State private var detailAsked = false
    /// Streams new lines instead of showing the last ones.
    @State private var following = false
    @State private var follower = LogFollower()
    /// The loaded log's lines while its Top messages sheet is open.
    @State private var topLines: [String]?
    @State private var display = LogDisplay()
    /// The cluster's log backend, for "Open in …"; nil without one.
    @State private var logsBackend: PromSource?
    /// CPU and memory in use (metrics-server); nil without it.
    @State private var usage: KubeTopPod?
    /// The pod's actions from the core's catalogue, which the menu lists.
    @State private var catalogue: LoadState<PodActionList> = .loading
    @State private var catalogueAttempt = 0
    /// The pod awaiting the delete confirmation.
    @State private var confirmDelete: KubePod?
    /// Deletes when the sheet has no host (`onDelete` nil).
    @State private var ownActions = PodActionsModel()

    /// The pod with its containers and last termination when known.
    private var shown: KubePod {
        if let detail { return detail }
        if case .loaded(let list, _, _) = catalogue, let full = list.pod { return full }
        return pod
    }

    var body: some View {
        NavigationStack(path: $path) {
            logPage
                .navigationDestination(for: PodSheetPage.self) { page in
                    PodSheetDestination(page: page, pod: shown, container: container, logsBackend: logsBackend)
                }
        }
        .podDeleteConfirmation($confirmDelete) { pod in deleteConfirmed(pod) }
        .messageAlert($message)
        .messageAlert($ownActions.resultMessage)
    }

    private var logPage: some View {
        VStack(spacing: 0) {
            if case .loaded(let list, _, _) = catalogue, list.isGone {
                Label("This pod no longer exists: its events say why.", systemImage: "questionmark.circle")
                    .font(.footnote)
                    .foregroundStyle(.statusWarn)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal)
                    .padding(.top, 8)
            }
            if let usage { PodUsageView(top: usage).padding(.horizontal).padding(.top, 8) }
            if containers.count > 1 || shown.restarts > 0 {
                options.padding(.horizontal).padding(.vertical, 8)
            }
            if following {
                FollowList(follower: follower, display: $display)
            } else {
                LogFilterFields(filter: $filter).padding(.horizontal).padding(.vertical, 8)
                LoadStateView(state: state, retry: { refreshes += 1 }) { log in
                    LogText(entries: log.entries, previous: previous)
                }
            }
        }
        .themedBackground()
        .task(id: "\(pod.id)#\(catalogueAttempt)#\(ai.enabled)#\(model.dataGeneration)") {
            let top = try? await model.client?.topPod(namespace: pod.namespace, name: pod.name)
            usage = top?.available == true ? top?.pods.first : nil
            await loadCatalogue()
        }
        .navigationTitle(Text(verbatim: pod.name))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { toolbar }
        // The screenshot mode's generation too: the log is read again under the new names.
        .task(id: "\(container)/\(previous)/\(filter)/\(refreshes)/\(following)/\(model.dataGeneration)") {
            if following { await follow() } else { await load() }
        }
        // A previous run's log has no new lines.
        .onChange(of: following) { _, on in if on { previous = false } }
        // The loaded log grouped into its repeated messages; a tap filters the log on one.
        .sheet(isPresented: Binding(get: { topLines != nil }, set: { if !$0 { topLines = nil } })) {
            let lines = topLines ?? []
            LogTemplatesSheet(lineCount: lines.count, load: { try await TalosClient.logTemplates(lines: lines) }) {
                filter.text = $0
                filter.regex = false
            }
        }
    }

    @ToolbarContentBuilder
    private var toolbar: some ToolbarContent {
        ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
        ToolbarItemGroup(placement: .primaryAction) {
            Toggle(isOn: $following) {
                Label("Follow", systemImage: "dot.radiowaves.left.and.right")
            }
            .toggleStyle(.button)
            Menu {
                PodSheetMenu(
                    pod: shown, catalogue: catalogue, logsBackend: logsBackend, log: shownLog,
                    onTopMessages: { topLines = $0 }, onCopy: { copy($0) }, onRetry: { catalogueAttempt += 1 },
                    onRun: { run($0) })
            } label: {
                Image(systemName: "ellipsis.circle").accessibilityLabel(Text("Pod actions"))
            }
            if !following {
                Button {
                    refreshes += 1
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .accessibilityLabel(Text("Refresh"))
            }
        }
    }

    /// The log on screen, for Copy, Share and Top messages; nil while following or loading.
    private var shownLog: String? {
        guard !following, case .loaded(let log, _, _) = state, !log.plain.isEmpty else { return nil }
        return log.plain
    }

    /// Runs one action of the catalogue: the log pages at the root, the others pushed.
    private func run(_ item: PodActionItem) {
        guard let effect = item.effect else { return }
        switch effect {
        case .sheet(.logs):
            path = []
            previous = false
        case .sheet(.previousLogs):
            path = []
            following = false
            previous = true
        case .sheet(let page):
            path = [page]
        case .copyName:
            copy(pod.name)
        case .confirmDelete:
            confirmDelete = shown
        // Drawn by PinButton and ShareLinkButton, which run themselves.
        case .pin, .share:
            break
        }
    }

    /// The host deletes and the sheet closes; without a host the sheet deletes and stays.
    private func deleteConfirmed(_ pod: KubePod) {
        if let onDelete {
            onDelete(pod)
            dismiss()
        } else {
            Task { await ownActions.delete(pod, model: model, reload: {}) }
        }
    }

    private func loadCatalogue() async {
        guard let client = model.client else { return }
        let (asked, backend) = await podActionsClient(model: model, ai: ai)
        logsBackend = backend
        do {
            let list = try await client.podActions(
                namespace: pod.namespace, name: pod.name, pod: pod.catalogueInput, client: asked)
            guard !Task.isCancelled else { return }
            catalogue = .loaded(list, at: Date())
            // A pod that no longer exists (a link outlived it): its events say why.
            if list.isGone, path.isEmpty { path = [.events] }
        } catch {
            guard !Task.isCancelled else { return }
            catalogue = .failed(error.localizedDescription)
        }
    }

    private var options: some View {
        VStack(alignment: .leading, spacing: 8) {
            if containers.count > 1 {
                Picker("Container", selection: $container) {
                    ForEach(containers, id: \.self) { Text(verbatim: $0).tag($0) }
                }
            }
            if shown.restarts > 0 {
                Toggle(isOn: $previous) {
                    VStack(alignment: .leading) {
                        Text("Previous run")
                        Text("The log of the container's last run before it restarted.").font(.caption).foregroundStyle(
                            .secondary)
                        if !shown.lastTermination.isEmpty {
                            Text("Last stop: \(shown.lastTermination)").font(.caption).foregroundStyle(.statusWarn)
                        }
                    }
                }
                .disabled(following)
            }
        }
    }

    /// Only through the task: a switch of container or run, or a refresh, cancels the load
    /// before, and its late answer is dropped.
    private func load() async {
        guard let client = model.client else { return }
        if await readDetail(client) { return }
        generation += 1
        let (asked, askedPrevious, askedFilter, mine) = (container, previous, filter, generation)
        // Still the selection on screen, and no newer load started.
        let current = {
            !Task.isCancelled && mine == generation && asked == container && askedPrevious == previous
                && askedFilter == filter
        }
        state = .loading
        do {
            let text = try await client.podLogs(pod, container: asked, previous: askedPrevious, filter: askedFilter)
            guard current() else { return }
            // One Go call for the whole snapshot, off the main actor: lines without escapes,
            // their colours as spans.
            let tail = try await client.parseLogText(text)
            let plain = await offMainActor { TalosClient.stripLogEscapes(text) }
            guard current() else { return }
            state = .loaded(PodLogSnapshot(entries: tail.logEntries, plain: plain), at: Date())
        } catch {
            guard current() else { return }
            let choices = podLogContainerChoices(fromError: error.localizedDescription)
            // Several containers: pick the first, the task loads again for it.
            if asked.isEmpty, let first = choices.first {
                containers = choices
                container = first
            } else {
                state = .failed(error.localizedDescription)
            }
        }
    }

    /// Streams the selected container's log while following; a pod with several containers
    /// gets its first one picked first (the task then follows that one).
    private func follow() async {
        guard let client = model.client else { return }
        if await readDetail(client) { return }
        if container.isEmpty, containers.count > 1 {
            container = containers[0]
            return
        }
        await follower.follow(client.followPodLogs(namespace: pod.namespace, pod: pod.name, container: container))
    }

    /// Reads the pod in full once when its row had no containers; true when that picked a
    /// container, whose own load the task then runs.
    private func readDetail(_ client: TalosClient) async -> Bool {
        guard !detailAsked, pod.containerNames.isEmpty else { return false }
        detailAsked = true
        state = .loading
        guard let full = try? await client.pod(namespace: pod.namespace, name: pod.name), !Task.isCancelled else {
            return false
        }
        detail = full
        guard full.containerNames.count > 1, container.isEmpty else { return false }
        containers = full.containerNames
        container = full.containerNames[0]
        return true
    }

    /// Device-only pasteboard: a log can hold secrets.
    private func copy(_ text: String) {
        copyToDevicePasteboard(text)
        message = String(localized: "Copied.")
    }
}

/// A pod log snapshot: its parsed lines (colours as spans) and the text without escapes, which
/// Copy and Share hand out.
private struct PodLogSnapshot: Sendable {
    let entries: [LogEntry]
    let plain: String
}

/// The log lines in their ANSI colours, monospaced and selectable, scrolled to the newest.
private struct LogText: View {
    let entries: [LogEntry]
    let previous: Bool
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        if entries.isEmpty && previous {
            ContentUnavailableView("No log from the previous run", systemImage: "doc.text")
        } else if entries.isEmpty {
            ContentUnavailableView("No log yet", systemImage: "doc.text")
        } else {
            // A List, not a LazyVStack under .defaultScrollAnchor(.bottom): the stack guesses the
            // height of the wrapped lines it has not drawn yet, and corrects the offset as they
            // appear, so scrolling back bounced up and down.
            ScrollViewReader { proxy in
                List(entries.indices, id: \.self) { index in
                    Text(attributedLine(entries[index], scheme: scheme))
                        .monoFont()
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .textSelection(.enabled)
                        .listRowInsets(EdgeInsets(top: 0.5, leading: 16, bottom: 0.5, trailing: 16))
                        .listRowSeparator(.hidden)
                        .listRowBackground(Color.clear)
                }
                .listStyle(.plain)
                .scalableMonoText(.logs)
                .scrollContentBackground(.hidden)
                .onAppear { proxy.scrollTo(entries.count - 1, anchor: .bottom) }
            }
        }
    }
}
