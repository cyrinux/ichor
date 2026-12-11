import SwiftUI
import IchorCore

/// Settings › Kubernetes: the phone's own Kubernetes preferences, the same for every cluster and
/// shown whatever cluster is on screen. Exporting the kubeconfig is in the cluster title menu.
struct KubernetesSection: View {
    @Environment(LockStore.self) private var lockStore
    @State private var message: String?
    @AppStorage(NodeDebugKeys.enabled) private var nodeDebug = false
    @AppStorage(ImageScannerKeys.selected) private var imageScanner = ImageScanner.defaultScanner

    var body: some View {
        Section {
            Toggle(isOn: Binding(get: { nodeDebug }, set: { on in Task { await setNodeDebug(on) } })) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Node debug shell")
                    Text(
                        "On clusters without Talos, adds “Debug shell…” to a node’s menu: a privileged pod in the node’s namespaces gives a root shell on the node. The pod is deleted when the shell closes. Off by default."
                    )
                    .font(.caption)
                    .foregroundStyle(.secondary)
                }
            }
            VStack(alignment: .leading, spacing: 6) {
                Text("Vulnerability scanner")
                Text(
                    "What “Scan images” runs in the cluster: Trivy, or Grype, run in the cluster the same way; Grype’s database is Anchore’s. The report and its exports are the same."
                )
                .font(.caption)
                .foregroundStyle(.secondary)
                Picker("Vulnerability scanner", selection: $imageScanner) {
                    ForEach(ImageScanner.allCases) { Text(verbatim: $0.label).tag($0) }
                }
                .pickerStyle(.segmented)
                .labelsHidden()
            }
            if let message { Text(message).font(.footnote).foregroundStyle(.secondary) }
        } header: {
            Text("Kubernetes")
        }
    }

    /// Root on the nodes: with the app lock on, turning it on asks for Face ID first.
    private func setNodeDebug(_ on: Bool) async {
        if on, lockStore.lock.enabled,
            let failure = await Authenticator.authenticate(reason: String(localized: "Node debug shell"))
        {
            message = failure
            return
        }
        nodeDebug = on
    }
}
