import SwiftUI
import IchorCore

/// Edit and Remove of a Talos VM: both are machine config changes, so they need the talosconfig
/// role os:admin (the role notice says so otherwise).
struct TalosVMConfigSection: View {
    let onEdit: () -> Void
    let onRemove: () -> Void

    @Environment(AppModel.self) private var model

    var body: some View {
        let allowed = model.allows(.machineConfig)
        Section {
            Button("Edit", action: onEdit)
                .disabled(!allowed)
            Button("Remove", role: .destructive, action: onRemove)
                .disabled(!allowed)
        } header: {
            Text("Machine config")
        }
        if !allowed {
            Section {
                RoleNotice(feature: .machineConfig, roles: model.activeSummary?.roles ?? [])
            }
        }
    }
}

/// "New virtual machine" on one node's list (os:admin), or why the role cannot.
struct TalosVMNewButton: View {
    let onNew: () -> Void

    @Environment(AppModel.self) private var model

    var body: some View {
        if model.allows(.machineConfig) {
            Button(action: onNew) {
                Label("New virtual machine", systemImage: "plus")
            }
        } else {
            RoleNotice(feature: .machineConfig, roles: model.activeSummary?.roles ?? [])
        }
    }
}

/// The New or Edit sheet's target: the node, and the VM edited (nil for a new one).
struct TalosVMFormTarget: Identifiable, Hashable {
    let node: String
    let hostname: String
    let editing: String?

    var id: String { "\(node)/\(editing ?? "")" }
}

/// A VM change sent to the machine config editor of `node`, which reviews and tries it.
struct TalosVMConfigTarget: Identifiable, Hashable {
    let node: String
    let hostname: String
    let change: TalosVMConfigChange

    var id: Self { self }
}
