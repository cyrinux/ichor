import SwiftUI
import IchorCore

/// The pod actions menu (a long press on a pod): the pod's name, then the whole catalogue of
/// the core in its order, one section per group (observe, act, navigate, share, danger). A
/// refused action is listed dimmed, with the reason. Read when it opens, with the row's pod so
/// the core does not read it again.
struct PodActionsMenu: View {
    let pod: KubePod

    @Environment(AppModel.self) private var model
    @Environment(AISettings.self) private var ai
    @Environment(\.dismiss) private var dismiss
    @State private var state: LoadState<PodActionList> = .loading
    @State private var logsBackend: PromSource?
    @State private var attempt = 0

    var body: some View {
        NavigationStack {
            LoadStateView(state: state, retry: { attempt += 1 }) { list in
                PodActionSections(list: list, pod: list.pod ?? pod, logsBackend: logsBackend)
            }
            .navigationTitle(Text(verbatim: pod.name))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } }
                ToolbarItem(placement: .principal) { title }
            }
            .themedBackground()
        }
        .presentationDetents([.medium, .large])
        .task(id: "\(attempt)#\(model.activeContext)#\(model.dataGeneration)") { await load() }
    }

    private var title: some View {
        VStack(spacing: 0) {
            Text(verbatim: pod.name).font(.headline.monospaced()).lineLimit(1).truncationMode(.middle)
            Text("Pod actions").font(.caption).foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .combine)
    }

    private func load() async {
        guard let client = model.client else { return }
        state = .loading
        let (asked, backend) = await podActionsClient(model: model, ai: ai)
        logsBackend = backend
        do {
            let list = try await client.podActions(
                namespace: pod.namespace, name: pod.name, pod: pod.catalogueInput, client: asked)
            guard !Task.isCancelled else { return }
            state = .loaded(list, at: Date())
        } catch {
            guard !Task.isCancelled else { return }
            state = .failed(error.localizedDescription)
        }
    }
}

/// The catalogue in sections; a tap closes the menu, then opens the pod sheet on the action's
/// page or the delete confirmation (Pin, Share link and Copy name run in place).
private struct PodActionSections: View {
    let list: PodActionList
    let pod: KubePod
    let logsBackend: PromSource?

    @Environment(PodActionsModel.self) private var actions

    var body: some View {
        List {
            ForEach(Array(podActionGroups(list.actions).enumerated()), id: \.offset) { _, group in
                Section {
                    ForEach(group, id: \.id) { item in
                        PodActionRow(item: item, pod: pod, logsBackend: logsBackend) { run(item) }
                    }
                }
            }
        }
    }

    private func run(_ item: PodActionItem) {
        guard let effect = item.effect else { return }
        switch effect {
        case .sheet(let page):
            actions.closeMenu { actions.open(pod, page: page) }
        case .confirmDelete:
            actions.closeMenu { actions.askDelete(pod) }
        case .copyName:
            copyToDevicePasteboard(pod.name)
            actions.closeMenu { actions.resultMessage = String(localized: "Copied.") }
        // Drawn by PinButton and ShareLinkButton, which run themselves.
        case .pin, .share:
            break
        }
    }
}

/// One action of the catalogue, as a menu row or a list row: its icon and label, dimmed with
/// the reason when it may not run. Pin and Share link are the app's own buttons.
struct PodActionRow: View {
    let item: PodActionItem
    let pod: KubePod
    let logsBackend: PromSource?
    /// In a Menu: a dimmed item's reason is its second line (a menu draws no stacks).
    var inMenu = false
    let run: () -> Void

    var body: some View {
        let target = ShareTarget.pod(namespace: pod.namespace, name: pod.name)
        if item.enabled, item.id == .pin {
            PinButton(target: target, label: pod.name)
        } else if item.enabled, item.id == .share {
            ShareLinkButton(target: target)
        } else if let title = podActionTitle(item.id, logsBackend: logsBackend) {
            Button(role: item.destructive ? .destructive : nil, action: run) {
                label(title)
            }
            .disabled(!item.enabled)
        }
    }

    @ViewBuilder
    private func label(_ title: String) -> some View {
        if let reason = item.reason, inMenu {
            Text(verbatim: title)
            Text(verbatim: reason)
        } else if let reason = item.reason {
            Label {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: title)
                    KubeDeniedLine(text: reason)
                }
            } icon: {
                Image(systemName: item.id.symbol)
            }
        } else {
            Label(title, systemImage: item.id.symbol)
        }
    }
}
