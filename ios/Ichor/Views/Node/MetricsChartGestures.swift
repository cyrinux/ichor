import Charts
import SwiftUI

/// How a Metrics chart answers the finger. Without `onPan` (the panel editor preview) a drag
/// scrubs, as before. With it, a sideways drag moves the time window: the chart follows the
/// finger and, on release, `onPan` gets the drag as a fraction of the plot width (positive =
/// right = earlier); a tap or a long press then drag reads a sample instead, and VoiceOver gets
/// Earlier and Later actions.
struct MetricsChartInteraction: ViewModifier {
    @Binding var selection: Date?
    let onPan: ((Double) -> Void)?

    @State private var panOffset: CGFloat = 0

    func body(content: Content) -> some View {
        if let onPan {
            content
                .chartGesture { proxy in gestures(proxy, onPan) }
                .offset(x: panOffset)
                .clipped()
                .accessibilityAction(named: Text("Earlier")) { onPan(0.5) }
                .accessibilityAction(named: Text("Later")) { onPan(-0.5) }
        } else {
            content.chartXSelection(value: $selection)
        }
    }

    private func gestures(_ proxy: ChartProxy, _ onPan: @escaping (Double) -> Void) -> some Gesture {
        let tap = SpatialTapGesture()
            .onEnded { selection = proxy.value(atX: $0.location.x, as: Date.self) }
        let scrub = LongPressGesture(minimumDuration: 0.3)
            .sequenced(before: DragGesture(minimumDistance: 0))
            .onChanged { value in
                if case .second(true, let drag?) = value {
                    selection = proxy.value(atX: drag.location.x, as: Date.self)
                }
            }
            .onEnded { _ in selection = nil }
        let pan = DragGesture(minimumDistance: 20)
            .onChanged { value in
                panOffset = Self.isSideways(value.translation) ? value.translation.width : 0
            }
            .onEnded { value in
                panOffset = 0
                let width = proxy.plotSize.width
                guard Self.isSideways(value.translation), width > 0 else { return }
                onPan(value.translation.width / width)
            }
        // The long press fails as soon as the finger travels, which lets the pan take over.
        return scrub.exclusively(before: pan).simultaneously(with: tap)
    }

    private static func isSideways(_ translation: CGSize) -> Bool {
        abs(translation.width) > abs(translation.height)
    }
}
