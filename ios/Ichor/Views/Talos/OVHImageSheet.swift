import IchorCore
import SwiftUI
import UIKit

/// "Make a Talos image" at OVHcloud: what is created, kept and deleted, the region the snapshot goes
/// to, the IAM policy the run needs, and the cost line, then a plain confirmation: nothing of the
/// cluster is touched and the helper is deleted afterwards. The demo shows the core's sample cost;
/// its run is refused by the core.
struct OVHImageSheet: View {
    let client: TalosClient
    let region: String
    let project: String
    let template: String
    let credential: String
    let demo: Bool
    let onStart: (OVHImageSpec) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var cost: LoadState<OVHImageCost>?

    // Explicit: the private @State makes the memberwise init private.
    init(
        client: TalosClient, region: String, project: String, template: String, credential: String, demo: Bool,
        onStart: @escaping (OVHImageSpec) -> Void
    ) {
        self.client = client
        self.region = region
        self.project = project
        self.template = template
        self.credential = credential
        self.demo = demo
        self.onStart = onStart
    }

    private var ready: Bool {
        guard case .loaded = cost else { return false }
        return true
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text(
                        "Ichor starts a throwaway Debian instance, puts it in OVHcloud's rescue mode and writes this cluster's Talos image to its disk. It then takes a snapshot of the instance and deletes it. The snapshot is kept and listed with the images. Nothing of the cluster is touched. It takes a few minutes."
                    )
                    .font(.footnote).foregroundStyle(.secondary)
                    Text("The snapshot goes in the account's project, in region \(region).")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                Section { OVHPolicyRows(project: project) }
                Section {
                    if demo {
                        Text("Demo cluster: these are samples, and nothing is created.")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                    if let cost { costRow(cost) }
                }
            }
            .navigationTitle("Make a Talos image")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Make the image") {
                        onStart(OVHImageSpec(templateNode: template, region: region))
                        dismiss()
                    }
                    .disabled(!ready)
                }
            }
            .task { await loadCost() }
        }
    }

    @ViewBuilder
    private func costRow(_ state: LoadState<OVHImageCost>) -> some View {
        switch state {
        case .loading:
            ProgressView().frame(maxWidth: .infinity)
        case .failed(let error):
            Text(verbatim: error).foregroundStyle(.statusBad)
            Button("Retry") { Task { await loadCost() } }
        case .loaded(let value, _, _):
            Group {
                if let hourly = value.hourlyPrice {
                    Text(
                        "A few minutes of \(value.flavor) (\(hourly)/h), then the snapshot is billed by OVHcloud per GB per month until you delete it, before tax"
                    )
                } else {
                    Text(
                        "A few minutes of \(value.flavor), then the snapshot is billed by OVHcloud per GB per month until you delete it. Price unavailable: see OVHcloud's price list."
                    )
                }
            }
            .font(.footnote).foregroundStyle(.orange)
        }
    }

    private func loadCost() async {
        let (client, region, credential) = (client, region, credential)
        cost = .loading
        cost = await LoadState.from { try await client.ovhImageEstimate(credential: credential, region: region) }
    }
}

/// The image run's actions came after the first service accounts: the hint and "Copy the IAM
/// policy". Shown in the sheet and under a failed run, whose own message is shown as it is.
struct OVHPolicyRows: View {
    let project: String

    var body: some View {
        Text(
            "A service account added before Ichor could make images lacks five of the policy's actions (rescue mode, stop, snapshot): copy the IAM policy again and update it at OVHcloud."
        )
        .font(.footnote).foregroundStyle(.secondary)
        Button("Copy the IAM policy") {
            UIPasteboard.general.string = TalosClient.ovhPolicy(project: project)
        }
    }
}
