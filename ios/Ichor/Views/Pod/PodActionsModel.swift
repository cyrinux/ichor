import SwiftUI
import IchorCore

/// The pod sheet asked for: the pod, and the page it opens on.
struct PodSheetRequest: Identifiable {
    let pod: KubePod
    let page: PodSheetPage

    var id: String { "\(pod.id)#\(page)" }
}

/// What the pod component of a screen shows (os:admin): the pod sheet, the pod actions menu,
/// the pod awaiting the delete confirmation, the deletions in flight and their outcome. Every
/// pod row of the screen reads it from the environment (`podActionsHost`).
@Observable
@MainActor
final class PodActionsModel {
    /// The pod whose sheet is open.
    var sheet: PodSheetRequest?
    /// The pod whose actions menu is open.
    var menu: KubePod?
    /// The pod awaiting the delete confirmation.
    var confirm: KubePod?
    /// Ids of the pods whose deletion is in flight.
    var deleting: Set<String> = []
    var resultMessage: String?
    /// What the menu asked for, run once it is closed: a presentation asked while another one
    /// closes is dropped.
    @ObservationIgnored private var afterMenu: (() -> Void)?

    /// Opens the pod sheet on `page` (its log by default).
    func open(_ pod: KubePod, page: PodSheetPage = .logs) {
        sheet = PodSheetRequest(pod: pod, page: page)
    }

    /// Opens the pod actions menu.
    func showMenu(_ pod: KubePod) {
        menu = pod
    }

    /// Asks to delete the pod: the confirmation first.
    func askDelete(_ pod: KubePod) {
        guard !deleting.contains(pod.id) else { return }
        confirm = pod
    }

    /// Closes the menu, then runs `next` once it is gone.
    func closeMenu(then next: @escaping () -> Void) {
        afterMenu = next
        menu = nil
    }

    /// The menu's onDismiss.
    func menuClosed() {
        let next = afterMenu
        afterMenu = nil
        next?()
    }

    /// Deletes `pod` so a controller starts a fresh one; `reload` loads the list again.
    func delete(_ pod: KubePod, model: AppModel, reload: () async -> Void) async {
        guard let client = model.client, !deleting.contains(pod.id) else { return }
        deleting.insert(pod.id)
        defer { deleting.remove(pod.id) }
        do {
            try await client.deletePod(pod)
            resultMessage = String(localized: "\(pod.name) is being deleted")
            // Shows it terminating, and soon its replacement.
            await reload()
        } catch {
            resultMessage = String(localized: "Could not delete \(pod.name): \(error.localizedDescription)")
        }
    }
}

extension View {
    /// The pod component of a screen or a sheet that lists pods: puts a `PodActionsModel` in the
    /// environment and owns its presentations (pod sheet, actions menu, delete confirmation and
    /// outcome). Apply it at the root of each screen and of each sheet that shows pods: a
    /// presentation asked from under another sheet is dropped. `reload` loads the list again
    /// after a deletion.
    func podActionsHost(reload: @escaping () async -> Void) -> some View {
        modifier(PodActionsHost(reload: reload))
    }

    /// The delete confirmation of the pod in `pod`; `onDelete` runs once confirmed.
    func podDeleteConfirmation(_ pod: Binding<KubePod?>, onDelete: @escaping (KubePod) -> Void) -> some View {
        confirmationDialog(
            pod.wrappedValue.map { String(localized: "Delete pod \($0.name)?") } ?? "",
            isPresented: pod.isPresent(),
            titleVisibility: .visible,
            presenting: pod.wrappedValue
        ) { pod in
            Button("Delete", role: .destructive) { onDelete(pod) }
            Button("Cancel", role: .cancel) {}
        } message: { pod in
            if pod.owner.isEmpty, pod.isNameOnly {
                // Known only by its name (a network map box): whether a controller owns it is not known here.
                Text(
                    "It is removed from \(pod.namespace) after its grace period; its controller, if any, starts a new one."
                )
            } else if pod.owner.isEmpty {
                Text(
                    "It is removed from \(pod.namespace) after its grace period. No controller owns it: it will not come back."
                )
            } else {
                Text("It is removed from \(pod.namespace) after its grace period; \(pod.owner) starts a new one.")
            }
        }
    }
}

private struct PodActionsHost: ViewModifier {
    let reload: () async -> Void

    @Environment(AppModel.self) private var model
    @State private var actions = PodActionsModel()

    func body(content: Content) -> some View {
        content
            .podDeleteConfirmation($actions.confirm) { pod in
                Task { await actions.delete(pod, model: model, reload: reload) }
            }
            .messageAlert($actions.resultMessage)
            .sheet(item: $actions.menu, onDismiss: { actions.menuClosed() }) { pod in
                PodActionsMenu(pod: pod)
            }
            .sheet(item: $actions.sheet) { request in
                PodLogsSheet(pod: request.pod, start: request.page) { pod in
                    Task { await actions.delete(pod, model: model, reload: reload) }
                }
            }
            // Outermost: the sheets read it too.
            .environment(actions)
    }
}
