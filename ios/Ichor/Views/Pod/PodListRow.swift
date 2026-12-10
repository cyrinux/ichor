import SwiftUI
import IchorCore

extension View {
    /// A pod's row in a list of pods, the same on every screen: a tap opens the pod sheet, a long
    /// press the pod actions menu, a swipe right the logs and a swipe left asks to Delete (dimmed
    /// when the account may not delete pods there, or the pod already terminates). VoiceOver gets
    /// Actions, Logs and Delete. Needs a `podActionsHost` above it.
    func podRow(_ pod: KubePod) -> some View {
        modifier(PodRowModifier(pod: pod))
    }
}

/// A pod of a list, through the pod component: its sheet on a tap, its actions menu on a long
/// press, logs and Delete on the swipes (`podRow`).
struct PodListRow: View {
    let pod: KubePod
    let showNamespace: Bool
    var showNode = true
    var usage: KubeTopPod?

    @Environment(PodActionsModel.self) private var actions

    var body: some View {
        PodRow(
            pod: pod, showNamespace: showNamespace, showNode: showNode, usage: usage,
            deleting: actions.deleting.contains(pod.id)
        )
        .podRow(pod)
    }
}

private struct PodRowModifier: ViewModifier {
    let pod: KubePod

    @Environment(PodActionsModel.self) private var actions

    func body(content: Content) -> some View {
        content
            .contentShape(Rectangle())
            // Not a Button: a List row's button takes the press before the long press can.
            .onTapGesture { actions.open(pod) }
            .onLongPressGesture(minimumDuration: 0.4) {
                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                actions.showMenu(pod)
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isButton)
            .accessibilityHint(Text("Open pod"))
            .accessibilityAction { actions.open(pod) }
            .accessibilityAction(named: Text("Actions")) { actions.showMenu(pod) }
            .accessibilityAction(named: Text("Logs")) { actions.open(pod) }
            .accessibilityAction(named: Text("Delete")) { actions.askDelete(pod) }
            .swipeActions(edge: .leading) {
                Button {
                    actions.open(pod)
                } label: {
                    Label("Logs", systemImage: PodActionID.logs.symbol)
                }
                .tint(.blue)
            }
            // No full swipe: a long swipe must not reach the confirmation without a tap.
            .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                Button {
                    actions.askDelete(pod)
                } label: {
                    Label("Delete", systemImage: PodActionID.delete.symbol)
                }
                .tint(.red)
                .disabled(pod.isTerminating || actions.deleting.contains(pod.id))
                .kubeGated(.deletePod, in: pod.namespace)
            }
    }
}
