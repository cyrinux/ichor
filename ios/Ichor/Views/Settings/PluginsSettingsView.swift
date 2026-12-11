import SwiftUI
import IchorCore

/// Settings → Plugins: the plugins the user imported, each with a switch (off with its reason
/// when this app no longer reads it) and Remove, Import (PluginImportSheet), then the built-in
/// plugins, read-only. Same page as Android's PluginsScreen.kt. Then where to look when an
/// operator is missing: Integrations, and Request an integration… when the cluster reads Kubernetes.
struct PluginsSettingsView: View {
    @Environment(AppModel.self) private var model
    /// docs/plugins.md, published by the website workflow (scripts/site-reference.py).
    private let pluginDocsURL = URL(string: "https://cyrinux.github.io/ichor/plugins/")!
    /// The plugin index to browse; "": the project's.
    @AppStorage("pluginIndexURL") private var indexURL = ""
    @State private var imported: [PluginUserItem] = []
    @State private var builtins: [PluginCatalogItem] = []
    @State private var failure: String?
    @State private var importing = false
    @State private var confirmRemove: PluginUserItem?

    var body: some View {
        Section {
            if let failure {
                LoadFailureRow(message: failure, retry: { await load() })
            }
            if imported.isEmpty {
                Text("No imported plugin yet.").foregroundStyle(.secondary)
            }
            ForEach(imported) { item in
                ImportedPluginRow(
                    item: item,
                    enabled: Binding(
                        get: { item.enabled },
                        set: { on in
                            Task { await change { try await TalosClient.setPluginEnabled(id: item.id, enabled: on) } }
                        }
                    )
                )
                .swipeActions {
                    Button("Remove", role: .destructive) { confirmRemove = item }
                }
                .contextMenu {
                    Button(role: .destructive) {
                        confirmRemove = item
                    } label: {
                        Label("Remove", systemImage: "trash")
                    }
                }
            }
            Button {
                importing = true
            } label: {
                Label("Import a plugin", systemImage: "square.and.arrow.down")
            }
            NavigationLink {
                PluginIndexView(indexURL: indexURL.trimmingCharacters(in: .whitespacesAndNewlines))
            } label: {
                Label("Browse the catalog", systemImage: "square.grid.2x2")
            }
            VStack(alignment: .leading, spacing: 4) {
                TextField("Index URL", text: $indexURL)
                    .keyboardType(.URL)
                    .textContentType(.URL)
                    .autocorrectionDisabled()
                    .textInputAutocapitalization(.never)
                Text("Leave empty for the Ichor catalog. Only use an index you trust.")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            Link(destination: pluginDocsURL) {
                Label("Plugin documentation", systemImage: "book")
            }
        } header: {
            Text("Imported")
        } footer: {
            Text(
                "An imported plugin reads only the resources it declares, with your own Kubernetes access, and talks to nothing but the Kubernetes API."
            )
        }
        Section {
            ForEach(builtins, id: \.id) { item in
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: item.name)
                    Text("Reads \(item.resources.map(\.resource).joined(separator: ", "))")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        } header: {
            Text("Built-in")
        } footer: {
            Text(
                "A plugin shows a family of custom resources as cards. Built-in plugins come with the app; you can import your own YAML file."
            )
        }
        .task { await load() }
        .sheet(isPresented: $importing, onDismiss: { Task { await load() } }) {
            PluginImportSheet()
        }
        .confirmationDialog(
            confirmRemove.map { String(localized: "Remove \($0.title)?") } ?? "",
            isPresented: Binding(get: { confirmRemove != nil }, set: { if !$0 { confirmRemove = nil } }),
            titleVisibility: .visible, presenting: confirmRemove
        ) { item in
            Button("Remove", role: .destructive) {
                Task { await change { try await TalosClient.removePlugin(id: item.id) } }
            }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text("Its file is deleted from this phone and its tab disappears.")
        }
        Section {
            NavigationLink(value: Route.supportedIntegrations) {
                Label("Integrations", systemImage: "puzzlepiece.extension")
            }
            // Listing the cluster's API groups needs the Kubernetes API.
            if model.allows(.workloads) {
                NavigationLink(value: Route.integrations) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Request an integration…")
                        Text("Ask for an operator this cluster runs that Ichor does not show yet.")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
        }
    }

    private func load() async {
        do {
            imported = try await TalosClient.userPlugins().items
            builtins = try await TalosClient.installedPlugins().builtins
            failure = nil
        } catch {
            failure = error.localizedDescription
        }
    }

    private func change(_ action: () async throws -> Void) async {
        do {
            try await action()
        } catch {
            failure = error.localizedDescription
        }
        await load()
    }
}

/// An imported plugin: its name and id, what it reads or why it is off, and its switch.
private struct ImportedPluginRow: View {
    let item: PluginUserItem
    @Binding var enabled: Bool

    var body: some View {
        Toggle(isOn: $enabled) {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: item.title)
                Text(verbatim: item.id).font(.caption).foregroundStyle(.secondary)
                if item.usable {
                    Text("Reads \(item.readsLine)").font(.caption).foregroundStyle(.secondary)
                } else {
                    Text("Off: \(item.error)").font(.caption).foregroundStyle(.secondary)
                }
            }
        }
        .disabled(!item.usable)
        .accessibilityHint(Text("Enabled"))
    }
}
