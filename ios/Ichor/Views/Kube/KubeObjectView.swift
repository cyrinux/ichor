import SwiftUI
import UniformTypeIdentifiers
import IchorCore

/// One object of any kind: first its summary (health, conditions, owners up the chain, events,
/// metadata), for a Secret or ConfigMap its data key by key (KubeConfigDataView), then its YAML
/// (numbered, searchable, copy and share) without managedFields, and Edit when the kind may be
/// updated. A Secret's
/// values stay hidden until asked for, behind Face ID / the passcode when the app lock is on,
/// and it cannot be edited while they are hidden. A pod also has "Pod actions": the pod actions
/// menu of the pod component, its whole catalogue (logs, shell, port forward, live flows…).
/// A pod or a Deployment, StatefulSet or DaemonSet scans its images (KubeObjectScanSection).
/// Delete confirms with what the deletion would touch, then goes back (`onDeleted` first).
struct KubeObjectView: View {
    let resource: KubeAPIResource
    /// "" for a cluster-scoped object.
    let namespace: String
    let name: String
    /// Called once the object is deleted, before the view goes back (a list reads itself again).
    let onDeleted: (() -> Void)?

    // Explicit: the private @State makes the memberwise init private.
    init(resource: KubeAPIResource, namespace: String, name: String, onDeleted: (() -> Void)? = nil) {
        self.resource = resource
        self.namespace = namespace
        self.name = name
        self.onDeleted = onDeleted
    }

    private enum Tab: Hashable { case summary, data, yaml }

    @Environment(AppModel.self) private var model
    @Environment(LockStore.self) private var lockStore
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @State private var tab = Tab.summary
    @State private var state: LoadState<String> = .loading
    @State private var summary: LoadState<KubeObjectSummary> = .loading
    @State private var reveal = false
    @State private var query = ""
    @State private var message: String?
    @State private var editing: KubeEditTarget?
    @State private var confirmingDelete = false
    @State private var scaling = false
    /// What refuses the scale, once asked; nil while asking, when allowed, unknown or not scalable.
    @State private var scaleDenial: KubeAccess?
    @State private var deleted = false
    /// What refuses the delete, once asked; nil while asking, when allowed or unknown.
    @State private var deleteDenial: KubeAccess?

    var body: some View {
        VStack(spacing: 0) {
            header
            switch tab {
            case .summary:
                LoadStateView(state: summary, retry: loadSummary) { summary in
                    List {
                        KubeObjectSummarySections(summary: summary)
                        // The images' vulnerabilities, for a role that reaches the Kubernetes API (as on an app's sheet).
                        if model.allows(.workloads), let mode = resource.objectScanMode, !namespace.isEmpty {
                            KubeObjectScanSection(mode: mode, kind: resource.kind, namespace: namespace, name: name)
                        }
                    }
                    .themedBackground()
                    .refreshable { await loadSummary() }
                }
            case .data:
                KubeConfigDataView(resource: resource, namespace: namespace, name: name)
            case .yaml:
                LoadStateView(state: state, retry: load) { yaml in
                    ConfigYamlLines(yaml: yaml, query: query, refresh: load)
                }
            }
        }
        .searchable(text: $query, prompt: Text("Filter lines"))
        .autocorrectionDisabled()
        .textInputAutocapitalization(.never)
        .navigationTitle(Text(verbatim: name))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar { toolbar }
        .sheet(item: $editing) { target in
            KubeObjectEditView(target: target) {
                Task {
                    await load()
                    await loadSummary()
                }
            }
        }
        .sheet(isPresented: $confirmingDelete, onDismiss: leaveIfDeleted) {
            KubeObjectDeleteSheet(resource: resource, namespace: namespace, name: name, denial: deleteDenial) {
                deleted = true
            }
        }
        .sheet(isPresented: $scaling) {
            KubeObjectScaleSheet(resource: resource, namespace: namespace, name: name, denial: scaleDenial) {
                Task {
                    await load()
                    await loadSummary()
                }
            }
        }
        .messageAlert($message)
        .task(id: "\(kubeNamespacesKey(model))|\(reveal)") { await load() }
        .task(id: kubeNamespacesKey(model)) { await loadSummary() }
        .task(id: "\(kubeNamespacesKey(model))|\(scenePhase == .active)") { await followSummary() }
        .task(id: kubeNamespacesKey(model)) { await loadDeleteAccess() }
        .task(id: kubeNamespacesKey(model)) { await loadScaleAccess() }
        // A pod's actions menu, and the pod sheet it leads to, are presented from here.
        .podActionsHost()
    }

    @ViewBuilder private var header: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Text(verbatim: resource.kind).font(.subheadline.weight(.semibold))
                if !namespace.isEmpty {
                    Text(verbatim: "· \(namespace)").font(.subheadline).foregroundStyle(.secondary)
                }
            }
            .lineLimit(1)
            Picker(selection: $tab) {
                Text(verbatim: SummaryText.tabSummary).tag(Tab.summary)
                if resource.hasConfigData {
                    Text("Data").tag(Tab.data)
                }
                Text(verbatim: "YAML").tag(Tab.yaml)
            } label: {
                EmptyView()
            }
            .pickerStyle(.segmented)
            if resource.isSecret && reveal {
                Label(
                    "Secret values are shown in clear. Don't share screenshots.",
                    systemImage: "exclamationmark.triangle.fill"
                )
                .font(.footnote)
                .foregroundStyle(.statusWarn)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal)
        .padding(.vertical, 8)
    }

    @ToolbarContentBuilder private var toolbar: some ToolbarContent {
        ToolbarItemGroup(placement: .primaryAction) {
            if resource.canUpdate, case .loaded = state {
                Button {
                    startEditing()
                } label: {
                    Label("Edit", systemImage: "pencil")
                }
            }
            Menu {
                if case .loaded(let yaml, _, _) = state {
                    Button {
                        copy(yaml)
                    } label: {
                        Label("Copy", systemImage: "doc.on.doc")
                    }
                    ShareLink(item: yaml) { Label("Share", systemImage: "square.and.arrow.up") }
                }
                if resource.isSecret {
                    Button {
                        Task { await setReveal(!reveal) }
                    } label: {
                        if reveal {
                            Label("Hide secret values", systemImage: "eye.slash")
                        } else {
                            Label("Show secret values", systemImage: "eye")
                        }
                    }
                }
                if resource.isPod {
                    PodActionsMenuButton(pod: KubePod(namespace: namespace, name: name))
                }
                if resource.scalable {
                    if let scaleDenial {
                        Button {
                        } label: {
                            Text("Scale")
                            Text(verbatim: scaleDenial.deniedText)
                        }
                        .disabled(true)
                    } else {
                        Button {
                            scaling = true
                        } label: {
                            Label("Scale", systemImage: "arrow.up.and.down")
                        }
                    }
                }
                Divider()
                if let deleteDenial {
                    Button(role: .destructive) {
                    } label: {
                        Text("Delete")
                        Text(verbatim: deleteDenial.deniedText)
                    }
                    .disabled(true)
                } else {
                    Button(role: .destructive) {
                        confirmingDelete = true
                    } label: {
                        Label("Delete", systemImage: "trash")
                    }
                }
            } label: {
                Image(systemName: "ellipsis.circle").accessibilityLabel(Text("More actions"))
            }
        }
    }

    /// The YAML, Secret values only when revealed; a newer toggle wins over an older load.
    private func load() async {
        guard let client = model.client else { return }
        let wanted = reveal
        let result: LoadState<String> = await .from {
            try await client.objectYAML(resource, namespace: namespace, name: name, reveal: wanted)
        }
        guard wanted == reveal else { return }
        state = state.refreshed(with: result)
    }

    private func loadSummary() async {
        guard let client = model.client else { return }
        let result: LoadState<KubeObjectSummary> = await .from {
            try await client.objectSummary(resource, namespace: namespace, name: name)
        }
        summary = summary.refreshed(with: result)
    }

    /// Keeps the summary live while the app is active: the Go core reads it again whenever the
    /// object or its events change. A watch that ends is followed again after a while; one
    /// refused leaves the one-shot read on screen.
    private func followSummary() async {
        guard scenePhase == .active else { return }
        while !Task.isCancelled {
            guard let client = model.client else { return }
            for await event in client.objectSummaryWatch(resource, namespace: namespace, name: name) {
                if case .update(let latest) = event { summary = .loaded(latest, at: Date()) }
            }
            try? await Task.sleep(for: .seconds(kubeWatchRetrySeconds))
        }
    }

    /// Asks whether the credentials may delete this object; an answer that cannot be had
    /// leaves Delete offered (the API server still decides).
    private func loadDeleteAccess() async {
        guard let client = model.client else { return }
        guard
            let access = try? await client.kubeCan(
                verb: "delete", group: resource.group, resource: resource.resource,
                namespace: namespace, name: name),
            !Task.isCancelled
        else { return }
        deleteDenial = access.isDenied ? access : nil
    }

    /// Asks whether the credentials may scale this object (a scalable kind only); an answer
    /// that cannot be had leaves Scale offered.
    private func loadScaleAccess() async {
        guard resource.scalable, let client = model.client else { return }
        guard
            let access = try? await client.kubeCan(
                verb: "patch", group: resource.group, resource: resource.scaleResource,
                namespace: namespace, name: name),
            !Task.isCancelled
        else { return }
        scaleDenial = access.isDenied ? access : nil
    }

    /// Once the delete sheet closed after a deletion: tells the list, then goes back to it.
    private func leaveIfDeleted() {
        guard deleted else { return }
        onDeleted?()
        dismiss()
    }

    /// Showing a Secret's values needs a fresh Face ID / passcode when the app lock is on;
    /// hiding them reads the object again so they leave the screen and memory.
    private func setReveal(_ on: Bool) async {
        if on, lockStore.lock.enabled,
            let failure = await Authenticator.authenticate(
                reason: String(localized: "Show the values of Secret \(name)"))
        {
            message = failure
            return
        }
        state = .loading
        reveal = on
    }

    /// Editing works on the YAML on screen; a Secret's hidden values would be saved as their
    /// placeholders, so they must be shown first.
    private func startEditing() {
        guard case .loaded(let yaml, _, _) = state else { return }
        if resource.isSecret && (!reveal || hasHiddenSecretValues(yaml)) {
            message = String(localized: "Show the Secret's values before editing it.")
            return
        }
        editing = KubeEditTarget(resource: resource, namespace: namespace, name: name, yaml: yaml)
    }

    /// Device-only pasteboard; revealed values expire from it after two minutes.
    private func copy(_ yaml: String) {
        let options: [UIPasteboard.OptionsKey: Any] =
            reveal
            ? [.localOnly: true, .expirationDate: Date().addingTimeInterval(120)]
            : [.localOnly: true]
        UIPasteboard.general.setItems([[UTType.utf8PlainText.identifier: yaml]], options: options)
        message =
            reveal ? String(localized: "Copied. The clipboard is cleared in 2 minutes.") : String(localized: "Copied.")
    }
}

/// The object an edit starts from: its YAML as read.
struct KubeEditTarget: Identifiable {
    let resource: KubeAPIResource
    let namespace: String
    let name: String
    let yaml: String

    var id: String { "\(resource.id)/\(namespace)/\(name)" }
}

/// "Pod actions" of a pod's object screen: the pod actions menu, the same as a long press on the
/// pod anywhere else.
private struct PodActionsMenuButton: View {
    let pod: KubePod

    @Environment(PodActionsModel.self) private var actions: PodActionsModel?

    var body: some View {
        Button {
            actions?.showMenu(pod)
        } label: {
            Label("Pod actions", systemImage: "ellipsis.circle")
        }
    }
}
