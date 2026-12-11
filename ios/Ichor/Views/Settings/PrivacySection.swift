import SwiftUI
import IchorCore

/// Screenshot mode: Go masks IPs, node and context names, plus the extra words. The words
/// apply when the field is submitted or the screen closes, not on every keystroke. And the
/// icons of the Apps inventory: off, only the bundled ones are shown (a third-party request).
/// Then the files kept on the phone that can hold secrets (packet captures, support bundles): a
/// link to each list once there is one, whatever cluster is on screen or was removed since.
struct PrivacySection: View {
    @Environment(SettingsStore.self) private var settings
    @AppStorage(AppIconSettings.remoteKey) private var remoteIcons = false
    @State private var words = ""
    @State private var hasCaptures = false
    @State private var hasBundles = false
    @FocusState private var editingWords: Bool

    var body: some View {
        Section {
            Toggle(
                isOn: Binding(
                    get: { settings.privacyMask },
                    set: { on in
                        Task { await settings.setPrivacyMask(on) }
                    })
            ) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Screenshot mode")
                    Text("Hide IP addresses, node names and app logos, e.g. for screenshots or screen sharing")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            // No second flip while the names switch (SettingsStore.maskTransition).
            .disabled(settings.maskTransition)
            // On this row, always shown: a List gives a Section's modifiers to each of its rows.
            .onAppear {
                words = settings.privacyWords
                hasCaptures = (try? CaptureStore.list())?.isEmpty == false
                hasBundles = (try? SupportBundleStore.list())?.isEmpty == false
            }
            .onChange(of: editingWords) { _, editing in if !editing { commit() } }
            .onDisappear(perform: commit)
            if settings.privacyMask {
                VStack(alignment: .leading, spacing: 4) {
                    TextField("Also hide these words", text: $words)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .focused($editingWords)
                        .onSubmit(commit)
                    Text("Comma-separated, e.g. a domain or a customer name").font(.caption).foregroundStyle(.secondary)
                }
            }
            Toggle(isOn: $remoteIcons) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Download missing app icons")
                    Text(
                        "About 250 common apps have bundled icons. When on, icons for other recognised apps are downloaded from jsDelivr (Dashboard Icons). Only the public icon name is sent, never your image names or cluster details. Icons an Argo CD app links in its ichor.levis.name/icon annotation are downloaded too."
                    )
                    .font(.caption)
                    .foregroundStyle(.secondary)
                }
            }
            // Off: what was kept is deleted (SettingsStore.setKeepLastKnown).
            Toggle(isOn: Binding(get: { settings.keepLastKnown }, set: { settings.setKeepLastKnown($0) })) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Keep last known state")
                    Text(
                        "Save the last data fetched from each cluster on this phone, encrypted, so it still shows when the cluster can't be reached. Kept for 24 hours and never backed up."
                    )
                    .font(.caption)
                    .foregroundStyle(.secondary)
                }
            }
            if hasCaptures {
                NavigationLink {
                    CapturesListView()
                } label: {
                    Text("Saved captures")
                }
            }
            if hasBundles {
                NavigationLink(value: Route.supportBundle) {
                    Text("Saved bundles")
                }
            }
        } header: {
            Text("Privacy")
        }
    }

    private func commit() {
        words = normalizedMaskWords(words)
        guard settings.privacyMask, words != settings.privacyWords else { return }
        Task { await settings.setPrivacyMask(true, words: words) }
    }
}
