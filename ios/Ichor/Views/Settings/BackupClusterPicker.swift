import IchorCore
import SwiftUI

/// The new-backup sheet's clusters, when there are several: a toggle per cluster under one that
/// ticks or clears them all. Every one is on at first: the backup as it always was.
struct BackupClusterPicker: View {
    let choices: [BackupClusterChoice]
    @Binding var selected: Set<String>
    var disabled = false

    var body: some View {
        Section {
            Toggle("All clusters", isOn: allBinding)
            ForEach(choices) { choice in
                Toggle(isOn: binding(for: choice.name)) {
                    Text(verbatim: choice.label)
                }
            }
        } header: {
            Text("Clusters to back up")
        } footer: {
            if selected.isEmpty {
                Text("Choose at least one cluster to back up.")
            } else {
                Text("A cluster left out leaves the backup with its options: name, colour, pins, sign-in…")
            }
        }
        .disabled(disabled)
    }

    private var allBinding: Binding<Bool> {
        Binding(
            get: { choices.allSatisfy { selected.contains($0.name) } },
            set: { _ in selected = backupToggledAll(choices, selected: selected) }
        )
    }

    private func binding(for name: String) -> Binding<Bool> {
        Binding(
            get: { selected.contains(name) },
            set: { on in selected = on ? selected.union([name]) : selected.subtracting([name]) }
        )
    }
}
