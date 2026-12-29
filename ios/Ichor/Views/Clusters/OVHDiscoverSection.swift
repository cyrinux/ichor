import IchorCore
import SwiftUI
import UIKit

/// The OVHcloud part of the discovery form: one tap fills it from a service account stored for
/// "Create at OVHcloud" (the secret is never shown), the read-only IAM policy to give the
/// account, and what the imported kubeconfig is (the cluster's admin certificate).
struct OVHDiscoverSection: View {
    @Binding var values: [String: String]
    @State private var stored: [String] = []
    @State private var policy: OVHPolicyText?

    var body: some View {
        Section {
            ForEach(stored, id: \.self) { label in
                Button(String(localized: "Use the stored service account \(label)")) { fill(from: label) }
            }
            // The row always shown carries the loading and the sheet: a Section hands its
            // modifiers to every row.
            Button("Show the IAM policy") { showPolicy() }
                .task { stored = CloudProviderStore.projects(provider: CloudProviderStore.ovh) }
                .sheet(item: $policy) { policy in
                    OVHPolicySheet(policy: policy.text)
                }
        } footer: {
            Text("The kubeconfig OVHcloud gives is the cluster's admin certificate. Keep the app lock on.")
        }
    }

    private func fill(from label: String) {
        let json = CloudProviderStore.token(provider: CloudProviderStore.ovh, project: label)
        guard let credential = try? JSONDecoder().decode(OVHCredential.self, from: Data(json.utf8)) else { return }
        values["ovhEndpoint"] = credential.endpoint
        values["ovhClientId"] = credential.clientId
        values["ovhClientSecret"] = credential.clientSecret
    }

    private func showPolicy() {
        let projects = values["ovhProjects"] ?? ""
        let project = projects.split(whereSeparator: { $0 == "," || $0 == " " }).first.map(String.init) ?? ""
        let endpoint = (values["ovhEndpoint"] ?? "").trimmingCharacters(in: .whitespaces)
        policy = OVHPolicyText(text: TalosClient.ovhKubePolicy(endpoint: endpoint, project: project))
    }
}

/// The policy shown in a sheet.
private struct OVHPolicyText: Identifiable {
    let text: String
    var id: String { text }
}

/// The read-only policy, to read and copy.
private struct OVHPolicySheet: View {
    let policy: String
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text(verbatim: policy).font(.caption.monospaced()).textSelection(.enabled)
                } footer: {
                    Text(
                        "Give the service account this read-only IAM policy at OVHcloud: it lists the project's clusters and reads their kubeconfig."
                    )
                }
                Section {
                    Button("Copy the IAM policy") { UIPasteboard.general.string = policy }
                }
            }
            .navigationTitle("Show the IAM policy")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Close") { dismiss() }
                }
            }
        }
    }
}
