import SwiftUI
import IchorCore

/// Skeleton / error with retry / content for a LoadState. `progress`, while it runs and nothing
/// is on screen, shows the steps of a slow read (named by `stepLabel`) instead of the skeleton.
struct LoadStateView<T, Content: View>: View {
    let state: LoadState<T>
    let retry: () async -> Void
    var progress: ReadProgress?
    var stepLabel: ((String) -> String)?
    /// The data is only what the last background check saw (a seed): the footer says so.
    var fromMonitor = false
    /// False when the content shows its own freshness footer (a Data services plugin tab, its
    /// own LoadStateView inside): one footer, never two stacked.
    var showsFooter = true
    @ViewBuilder let content: (T) -> Content
    @Environment(AppModel.self) private var model: AppModel?

    var body: some View {
        switch state {
        // No network on the phone (or a VPN with nothing under it): that, not a dial error or a
        // sign-in prompt; the screens reload on their own when the network is back.
        case .failed where VpnMonitor.shared.phone != .online:
            PhoneNetworkView(network: VpnMonitor.shared.phone, retry: retry)
        // A VPN-only cluster without its VPN: nothing was asked (AppModel.client is nil).
        case .loading where model?.vpnHeldBack == true, .failed where model?.vpnHeldBack == true:
            VpnRequiredView(retry: retry)
        case .loading:
            if let progress, progress.running {
                ReadProgressView(progress: progress, stepLabel: stepLabel ?? { $0 })
            } else {
                SkeletonView()
            }
        case .failed(let message):
            // A cluster that needs its user to sign in: the way to, rather than an error.
            if let reason = kubeSignInRequiredReason(message), let target = model?.activeSignInTarget {
                KubeSignInRequiredView(target: target, reason: reason, retry: retry)
            } else if let problem = bastionProblem(message),
                let target = model?.bastionTarget(for: model?.activeSummary, problem: problem)
            {
                // The way through the cluster's SSH bastion failed: its settings, not a raw code.
                KubeBastionProblemView(target: target, problem: problem, retry: retry)
            } else if let notice = versionNotice(message) {
                // "This node's Talos version cannot do that" is information, not a failure.
                VersionNoticeView(notice: notice, detail: message, retry: retry)
            } else {
                ContentUnavailableView {
                    Label("Request failed", systemImage: "exclamationmark.triangle")
                } description: {
                    Text(message)
                } actions: {
                    Button("Retry") { Task { await retry() } }
                }
            }
        case .loaded(let value, let at, let refreshError):
            content(value)
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    if showsFooter { FreshnessFooter(at: at, refreshError: refreshError, fromMonitor: fromMonitor) }
                }
        }
    }
}

/// The label stays in the primary colour: system green or orange text on a tint of itself
/// is about 2:1, unreadable for many; the dot and the tint carry the colour.
struct StatusPill: View {
    let label: String
    let color: Color

    var body: some View {
        HStack(spacing: 6) {
            Circle().fill(color).frame(width: 8, height: 8).accessibilityHidden(true)
            Text(label).font(.caption.weight(.medium)).foregroundStyle(.primary)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .background(color.opacity(0.15), in: Capsule())
    }
}

/// Status colours readable as text (at least 4.5:1 on light and dark list backgrounds), the
/// same tones as on Android; the system green, orange and red are 2.1 to 3.4:1 on white.
extension ShapeStyle where Self == Color {
    static var statusOK: Color { Color(light: 0x17703C, dark: 0x5BD18B) }
    static var statusWarn: Color { Color(light: 0x8A6100, dark: 0xF2C14E) }
    static var statusBad: Color { Color(light: 0xC0282D, dark: 0xFF7B7B) }
}

extension Color {
    init(light: UInt32, dark: UInt32) {
        self.init(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(rgb: dark) : UIColor(rgb: light) })
    }
}

private extension UIColor {
    convenience init(rgb: UInt32) {
        self.init(
            red: CGFloat((rgb >> 16) & 0xFF) / 255,
            green: CGFloat((rgb >> 8) & 0xFF) / 255,
            blue: CGFloat(rgb & 0xFF) / 255,
            alpha: 1
        )
    }
}

/// Reads `message` out with VoiceOver: what changed when nothing on screen moves focus to it.
@MainActor
func announce(_ message: String) {
    AccessibilityNotification.Announcement(message).post()
}

extension NodeHealth {
    var label: String {
        switch self {
        case .ready: String(localized: "Ready")
        case .notReady: String(localized: "Not ready")
        case .unreachable: String(localized: "Unreachable")
        }
    }

    var color: Color {
        switch self {
        case .ready: .green
        case .notReady: .orange
        case .unreachable: .red
        }
    }
}

/// The one usage bar: status green, amber from `warnAt` (the caller's threshold), red from 90 %.
struct UsageBar: View {
    let fraction: Double
    var warnAt = 0.75

    var body: some View {
        ProgressView(value: min(max(fraction, 0), 1))
            .tint(usageLevel(fraction: fraction, warnAt: warnAt).statusColor)
    }
}

/// Usage bar with the storage thresholds: orange from 80 %, red from 90 %.
struct UsageLevelBar: View {
    let fraction: Double
    let level: UsageLevel

    init(percent: Double) {
        fraction = usageFraction(percent: percent)
        level = usageLevel(percent: percent)
    }

    init(fraction: Double, level: UsageLevel) {
        self.fraction = fraction
        self.level = level
    }

    var body: some View {
        ProgressView(value: min(max(fraction, 0), 1)).tint(level.color)
    }
}

extension UsageLevel {
    var color: Color {
        switch self {
        case .normal: .green
        case .warning: .orange
        case .critical: .red
        }
    }

    /// The same level in the status palette, readable as text on both themes.
    var statusColor: Color {
        switch self {
        case .normal: .statusOK
        case .warning: .statusWarn
        case .critical: .statusBad
        }
    }
}

struct RoleNotice: View {
    let feature: Feature
    let roles: [String]

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("\(feature.localizedLabel) needs \(feature.minimumRole)").font(.headline)
            Text(
                "This talosconfig has \(roleList). Import a talosconfig created with --roles \(feature.minimumRole) to use it."
            )
            .font(.footnote)
            .foregroundStyle(.secondary)
        }
        .padding()
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))
    }

    private var roleList: String {
        roles.isEmpty ? String(localized: "no roles") : roles.joined(separator: ", ")
    }
}

/// "True black" theme: pure black list backgrounds for OLED screens.
struct ThemedBackground: ViewModifier {
    @Environment(SettingsStore.self) private var settings

    func body(content: Content) -> some View {
        if settings.theme == .black {
            content.scrollContentBackground(.hidden).background(Color.black)
        } else {
            content
        }
    }
}

extension View {
    func themedBackground() -> some View { modifier(ThemedBackground()) }

    /// An alert titled with `message` (how an action ended, or why it could not), until dismissed.
    func messageAlert(_ message: Binding<String?>) -> some View {
        alert(message.wrappedValue ?? "", isPresented: message.isPresent()) {
            Button("OK") {}
        }
    }
}

extension View {
    /// The empty state of a searchable list: `empty` when there is nothing at all, the "no results"
    /// view when `query` hides everything.
    func emptyOverlay<Empty: View>(_ isEmpty: Bool, query: String, @ViewBuilder empty: @escaping () -> Empty)
        -> some View
    {
        overlay {
            if isEmpty {
                if query.isEmpty {
                    empty()
                } else {
                    ContentUnavailableView.search(text: query)
                }
            }
        }
    }
}

/// "2 minutes ago", "in 3 hours"; "never" for a Unix-ms time of 0.
func relativeTime(_ millis: Int64) -> String {
    guard millis > 0 else { return String(localized: "never") }
    return Date(epochMillis: millis).formatted(.relative(presentation: .named))
}

extension Text {
    /// A secondary line in a section: loading, empty or failed.
    func note() -> some View {
        font(.callout).foregroundStyle(.secondary)
    }
}

extension Binding {
    /// True while the optional holds a value; set to false (a dismissed alert or dialog), it clears it.
    func isPresent<Wrapped>() -> Binding<Bool> where Value == Wrapped? {
        self[dynamicMember: \Wrapped?.holdsValue]
    }
}

extension Optional {
    /// True while it holds a value; set to false, it clears it (Binding.isPresent).
    fileprivate var holdsValue: Bool {
        get { self != nil }
        set { if !newValue { self = nil } }
    }
}

/// "Updated 15:42:10 · 2 min ago", re-rendered every 15 s so the age stays true. After a
/// failed refresh: why, and that the data shown is older, in a warning tint.
struct FreshnessFooter: View {
    let at: Date
    var refreshError: String?
    /// The data is the last background check's, not a fetch's.
    var fromMonitor = false

    var body: some View {
        TimelineView(.periodic(from: .now, by: 15)) { context in
            let time = at.formatted(date: .omitted, time: .standard)
            let ago = Self.ago(context.date.timeIntervalSince(at))
            Group {
                if fromMonitor {
                    VStack(alignment: .leading, spacing: 2) {
                        if let refreshError { Text("Couldn't refresh: \(refreshError)").lineLimit(2) }
                        Text("From the background check at \(time) (\(ago))")
                    }
                    .foregroundStyle(refreshError == nil ? Color.secondary : Color.statusWarn)
                } else if let refreshError {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Couldn't refresh: \(refreshError)").lineLimit(2)
                        Text("Showing data from \(time) (\(ago))")
                    }
                    .foregroundStyle(.statusWarn)
                } else {
                    Text("Updated \(time) · \(ago)").foregroundStyle(.secondary)
                }
            }
            .font(.caption)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal)
            .padding(.vertical, 6)
            .background(.bar)
        }
        .onChange(of: refreshError) { _, error in
            if let error { announce(String(localized: "Couldn't refresh: \(error)")) }
        }
    }

    static func ago(_ seconds: TimeInterval) -> String {
        let s = Int(max(seconds, 0))
        switch s {
        case ..<60: return String(localized: "just now")
        case ..<3_600: return String(localized: "\(s / 60) min ago")
        case ..<86_400: return String(localized: "\(s / 3_600) h ago")
        default: return String(localized: "\(s / 86_400) d ago")
        }
    }
}
