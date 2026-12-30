import SwiftUI
import IchorCore

extension TalosVMPower {
    /// The button label.
    var title: String {
        switch (action, force) {
        case (.start, _): String(localized: "Start")
        case (.stop, false): String(localized: "Stop")
        case (.stop, true): String(localized: "Force stop")
        case (.reboot, false): String(localized: "Reboot")
        case (.reboot, true): String(localized: "Force reboot")
        }
    }

    /// What the action does, said before it runs.
    var message: String {
        switch (action, force) {
        case (.start, _):
            String(
                localized:
                    "The VM starts. It keeps running until the node reboots; then its configured power state applies again."
            )
        case (.stop, false):
            String(
                localized:
                    "The guest is asked to power off. The VM stays off until the node reboots; then its configured power state applies again."
            )
        case (.stop, true):
            String(
                localized:
                    "The VM is destroyed at once, without asking the guest: what it has not written to disk is lost. It stays off until the node reboots."
            )
        case (.reboot, false): String(localized: "The guest is asked to restart.")
        case (.reboot, true):
            String(
                localized:
                    "The VM is destroyed and started again, without asking the guest: what it has not written to disk is lost."
            )
        }
    }
}

/// The power buttons: enabled when the VM's state allows and the talosconfig role may
/// (os:operator); the hint that start and stop last until the node reboots, and the role
/// notice when the role is too low.
struct TalosVMActionsSection: View {
    let vm: TalosVM
    let busy: Bool
    /// The action tapped, before its confirmation.
    let onTap: (TalosVMPower) -> Void

    @Environment(AppModel.self) private var model

    var body: some View {
        let canPower = model.allows(.power)
        Section {
            ForEach(TalosVMPower.shown) { power in
                Button(power.title, role: power.action == .start ? nil : .destructive) { onTap(power) }
                    .disabled(!canPower || busy || !vm.allows(power.action))
            }
            if busy { Text("Action running…").font(.caption).foregroundStyle(.secondary) }
        } header: {
            Text("Actions")
        } footer: {
            Text(
                "Start and stop last until the node reboots; then the VM’s configured power state applies again."
            )
        }
        if !canPower {
            Section {
                RoleNotice(feature: .power, roles: model.activeSummary?.roles ?? [])
            }
        }
    }
}
