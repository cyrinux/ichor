import SwiftUI
import IchorCore

/// One group of Settings on its own page, titled like its row in the list.
struct SettingsPageView: View {
    let page: SettingsPage
    @Environment(AppModel.self) private var model

    var body: some View {
        Form {
            switch page {
            case .appearance:
                AppearanceSection()
                LiveStatsSection()
            case .security: SecuritySection()
            case .privacy: PrivacySection()
            case .alerts:
                MonitoringSection()
                AlertRulesSection()
            case .ai: AISection()
            case .gitHosts: GitHostsView()
            case .plugins: PluginsSettingsView()
            // The row is hidden without the feature; a stale path shows an empty page.
            case .kubernetes: if model.allows(.kubeconfig) { KubeconfigSection() }
            case .clusters: ClustersSection()
            case .support: SupportSection()
            case .about:
                AboutSection()
                UpdatesSection()
            }
        }
        .themedBackground()
        .smokeID(page == .plugins ? SmokeID.screen("plugins") : nil)
        .navigationTitle(Text(page.title))
    }
}

// The words of each row, as literals so the string catalog sees them; the same pages as
// Android's SettingsPage.kt.
extension SettingsPage {
    var title: LocalizedStringKey {
        switch self {
        case .appearance: "Appearance"
        case .security: "Security"
        case .privacy: "Privacy"
        case .alerts: "Alerts"
        case .ai: "AI diagnosis"
        case .gitHosts: "Git hosts"
        case .plugins: "Plugins"
        case .kubernetes: "Kubernetes"
        case .clusters: "Clusters & backup"
        case .support: "Support"
        case .about: "About"
        }
    }

    var summary: LocalizedStringKey {
        switch self {
        case .appearance: "Theme, language, live usage"
        case .security: "App lock, security keys"
        case .privacy: "Screenshot mode, cluster events, app icons, last known state"
        case .alerts: "Background checks, watches, thresholds"
        case .ai: "Provider, API key, model"
        case .gitHosts: "A token per Git host, to read and change the repositories Argo CD and Flux deploy from."
        case .plugins: "Built-in and imported CRD plugins"
        case .kubernetes: "Node debug shell, kubeconfig export"
        case .clusters: "Add, back up, restore, delete"
        case .support: "Support bundle, activity log, report a bug"
        case .about: "Version, what's new, licenses, updates"
        }
    }
}
