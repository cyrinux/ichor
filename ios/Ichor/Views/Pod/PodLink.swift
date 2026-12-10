import SwiftUI
import IchorCore

extension Route {
    /// The Kubernetes screen's Pods tab on one pod, its pod sheet open: where a pin, a share
    /// link, a search result or an alert's pod leads. A pod named on a screen opens its sheet in
    /// place instead (`PodLink`).
    static func pod(namespace: String, name: String) -> Route {
        .kubernetes(KubeFocus.pod(namespace: namespace, name: name))
    }
}

/// A pod named on another screen (a row, a name, a card), on the pod component: a tap opens the
/// pod sheet over the screen, without leaving it and without closing the sheet it sits in; a
/// long press opens the pod actions menu. VoiceOver gets "Open pod" and Actions. Needs a
/// `podActionsHost` above it, at the root of its screen or of its sheet.
struct PodLink<Label: View>: View {
    let pod: KubePod
    let label: Label

    init(namespace: String, name: String, @ViewBuilder label: () -> Label) {
        self.init(pod: KubePod(namespace: namespace, name: name), label: label)
    }

    /// `pod` as the screen has it: its status and restarts show before the core reads it.
    init(pod: KubePod, @ViewBuilder label: () -> Label) {
        self.pod = pod
        self.label = label()
    }

    var body: some View {
        label
            .podTarget(pod)
    }
}

extension View {
    /// Makes the view a pod named on another screen (a network map box, a checkup finding): tap
    /// for the pod sheet, long press for the pod actions menu, as `PodLink`.
    func podTarget(_ pod: KubePod) -> some View {
        modifier(PodTargetModifier(pod: pod))
    }

    /// The pod component of a screen or sheet that only names pods (links): no list to reload.
    func podActionsHost() -> some View {
        podActionsHost(reload: {})
    }
}

private struct PodTargetModifier: ViewModifier {
    let pod: KubePod

    @Environment(PodActionsModel.self) private var actions: PodActionsModel?

    func body(content: Content) -> some View {
        content
            .contentShape(Rectangle())
            // Not a Button: inside a List row a button takes the press before the long press can.
            .onTapGesture { actions?.open(pod) }
            .onLongPressGesture(minimumDuration: 0.4) {
                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                actions?.showMenu(pod)
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isButton)
            .accessibilityHint(Text("Open pod"))
            .accessibilityAction { actions?.open(pod) }
            .accessibilityAction(named: Text("Actions")) { actions?.showMenu(pod) }
            .onAppear {
                // Caught on CI's smoke walk: a pod named where no pod component is composed.
                if actions == nil { assertionFailure("PodLink without a podActionsHost above it: \(pod.id)") }
            }
    }
}
