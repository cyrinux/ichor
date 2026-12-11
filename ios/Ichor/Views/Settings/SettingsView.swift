import SwiftUI
import IchorCore

/// Settings: one row per group (see IchorCore's SettingsPage), each opening its own page.
struct SettingsView: View {

    var body: some View {
        Form {
            ForEach(SettingsPage.allCases, id: \.self) { page in
                NavigationLink(value: Route.settingsPage(page)) {
                    Label {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(page.title)
                            Text(page.summary).font(.caption).foregroundStyle(.secondary)
                        }
                    } icon: {
                        Image(systemName: page.systemImage)
                    }
                }
            }
        }
        .accessibilityIdentifier(SmokeID.settingsScreen)
        .themedBackground()
        .navigationTitle("Settings")
    }
}
