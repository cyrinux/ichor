import SwiftUI
import IchorCore

/// The bar above the panels, pinned outside their list so it stays on screen: earlier, the range
/// menu, the window shown, later, and "Now" while the window is in the past.
struct MetricsTimeBar: View {
    @Binding var window: MetricsWindow

    private static var now: Int64 { Int64(Date().timeIntervalSince1970) }

    private var range: Binding<MetricsRange> {
        Binding(get: { window.range }, set: { window = window.withRange($0) })
    }

    var body: some View {
        HStack(spacing: 4) {
            Button {
                window = window.stepped(-1, now: Self.now)
            } label: {
                Image(systemName: "chevron.left").frame(minWidth: 44, minHeight: 44)
            }
            .accessibilityLabel(Text("Earlier"))
            Menu {
                Picker("Time range", selection: range) {
                    ForEach(MetricsRange.allCases, id: \.self) { Text($0.label).tag($0) }
                }
            } label: {
                HStack(spacing: 2) {
                    Text(window.range.label).lineLimit(1)
                    Image(systemName: "chevron.down").imageScale(.small)
                }
                .frame(minHeight: 44)
            }
            .fixedSize()
            .accessibilityLabel(Text("Time range"))
            .accessibilityValue(Text(window.range.label))
            Text(verbatim: Self.text(window))
                .font(.footnote)
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .truncationMode(.middle)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button {
                window = window.stepped(1, now: Self.now)
            } label: {
                Image(systemName: "chevron.right").frame(minWidth: 44, minHeight: 44)
            }
            .disabled(window.isLive)
            .accessibilityLabel(Text("Later"))
            if !window.isLive {
                Button("Now") {
                    window = MetricsWindow(range: window.range)
                }
                .lineLimit(1)
                .fixedSize()
                .frame(minHeight: 44)
            }
        }
        .buttonStyle(.borderless)
        .padding(.horizontal, 8)
        .background(.bar)
    }

    /// "Last 1h" while live, else "start – end", with the date when the window is not today.
    private static func text(_ window: MetricsWindow) -> String {
        if window.isLive { return String(localized: "Last \(window.range.label)") }
        let bounds = window.bounds(now: now)
        let start = Date(timeIntervalSince1970: TimeInterval(bounds.start))
        let end = Date(timeIntervalSince1970: TimeInterval(bounds.end))
        let today = Calendar.current.isDateInToday(start) && Calendar.current.isDateInToday(end)
        let format = { (date: Date) in
            date.formatted(date: today ? .omitted : .numeric, time: .shortened)
        }
        return String(localized: "\(format(start)) – \(format(end))")
    }
}
