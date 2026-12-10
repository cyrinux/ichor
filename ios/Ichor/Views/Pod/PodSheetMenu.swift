import SwiftUI
import IchorCore

/// The pod sheet's menu: the tools of the log on screen (copy, share, top messages), then the
/// pod's actions from the core's catalogue, in its order, one section per group, a refused one
/// dimmed with the reason. A catalogue that failed to load offers a retry.
struct PodSheetMenu: View {
    let pod: KubePod
    let catalogue: LoadState<PodActionList>
    let logsBackend: PromSource?
    /// The log on screen; nil while following or loading.
    let log: String?
    let onTopMessages: ([String]) -> Void
    let onCopy: (String) -> Void
    let onRetry: () -> Void
    let onRun: (PodActionItem) -> Void

    var body: some View {
        if let log {
            Section {
                logTools(log)
            }
        }
        switch catalogue {
        case .loaded(let list, _, _):
            ForEach(Array(podActionGroups(list.actions).enumerated()), id: \.offset) { _, group in
                Section {
                    ForEach(group, id: \.id) { item in
                        PodActionRow(item: item, pod: pod, logsBackend: logsBackend, inMenu: true) { onRun(item) }
                    }
                }
            }
        case .failed:
            Button(action: onRetry) {
                Label("Retry", systemImage: "arrow.clockwise")
            }
        case .loading:
            EmptyView()
        }
    }

    @ViewBuilder
    private func logTools(_ log: String) -> some View {
        Button {
            onCopy(log)
        } label: {
            Label("Copy", systemImage: "doc.on.doc")
        }
        ShareLink(item: log) { Label("Share", systemImage: "square.and.arrow.up") }
        Button {
            onTopMessages(
                log.split(separator: "\n").map(String.init).filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty })
        } label: {
            Label("Top messages", systemImage: "list.number")
        }
    }
}
