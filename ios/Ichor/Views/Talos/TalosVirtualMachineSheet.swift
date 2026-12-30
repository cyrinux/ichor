import SwiftUI
import IchorCore

/// One Talos VM: its state and the state it should be in, its stage and error, CPUs and memory,
/// addresses and interfaces, and its disks with their pool, size and phase; then the power
/// actions its state and the role allow. Start, stop and reboot ask once; a forced stop or
/// reboot asks for the VM's name typed. Its serial console and log open from here (os:admin), and
/// so do Edit and Remove, both machine config changes (os:admin; Remove asks for the name typed).
/// A running VM's screen shows as an image on a tap (os:admin).
struct TalosVirtualMachineSheet: View {
    let ref: TalosVMRef
    var busy = false
    /// The confirmed power action.
    var onPower: (TalosVMPower) -> Void = { _ in }
    /// Opens the Edit sheet.
    var onEdit: () -> Void = {}
    /// The removal, once the VM's name is typed: the machine config editor reviews and tries it.
    var onRemove: () -> Void = {}

    @Environment(\.dismiss) private var dismiss
    @State private var typed: TalosVMPower?
    @State private var plain: TalosVMPower?
    @State private var removing = false

    private var vm: TalosVM { ref.vm }

    var body: some View {
        NavigationStack {
            List {
                Section { header }
                details
                network
                if !vm.disks.isEmpty {
                    Section("Disks") {
                        ForEach(vm.disks, id: \.name) { DiskRow(disk: $0) }
                    }
                }
                TalosVMActionsSection(vm: vm, busy: busy) { power in
                    if power.force {
                        typed = power
                    } else {
                        plain = power
                    }
                }
                TalosVMConsoleSection(ref: ref)
                TalosVMScreenSection(ref: ref)
                TalosVMConfigSection(onEdit: onEdit) { removing = true }
            }
            .themedBackground()
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
            .sheet(item: $typed) { power in
                HostnameConfirmationSheet(
                    title: String(localized: "\(power.title) \(vm.name)?"), message: power.message, hostname: vm.name,
                    actionTitle: power.title
                ) {
                    typed = nil
                    onPower(power)
                }
            }
            .sheet(isPresented: $removing) {
                HostnameConfirmationSheet(
                    title: String(localized: "Remove \(vm.name)?"),
                    message: String(
                        localized:
                            "The virtual machine is removed from the node's machine config, a change you review and try with an automatic revert. Its disk volumes stay on their storage pool: Talos never deletes them."
                    ),
                    hostname: vm.name, actionTitle: String(localized: "Remove")
                ) {
                    removing = false
                    onRemove()
                }
            }
            .confirmationDialog(
                plain.map { String(localized: "\($0.title) \(vm.name)?") } ?? "",
                isPresented: Binding(get: { plain != nil }, set: { if !$0 { plain = nil } }),
                titleVisibility: .visible, presenting: plain
            ) { power in
                Button(power.title, role: power.action == .start ? nil : .destructive) { onPower(power) }
                Button("Cancel", role: .cancel) {}
            } message: { power in
                Text(power.message)
            }
        }
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(verbatim: vm.name).font(.headline.monospaced())
                Spacer()
                VmStateBadge(label: vm.stateLabel, state: vm.vmState)
            }
            Text(verbatim: ref.hostname).font(.caption).foregroundStyle(.secondary)
            if !vm.error.isEmpty {
                Text(verbatim: vm.error).font(.callout).foregroundStyle(.statusBad)
            }
        }
    }

    @ViewBuilder private var details: some View {
        Section {
            LabeledContent("State", value: vm.stateLabel)
            if !vm.wantedPowerState.isEmpty { LabeledContent("Wanted state", value: vm.wantedPowerState) }
            if !vm.stage.isEmpty {
                LabeledContent("Stage") {
                    Text(verbatim: vm.stage).foregroundStyle(vm.stage == "error" ? Color.statusBad : .secondary)
                }
            }
            if let resources = talosVMResources(vm) { LabeledContent("Resources", value: resources) }
            if !vm.profile.isEmpty { LabeledContent("Profile", value: vm.profile) }
            if !vm.addresses.isEmpty { LabeledContent("Addresses", value: vm.addresses.joined(separator: ", ")) }
        }
    }

    @ViewBuilder private var network: some View {
        if !vm.interfaces.isEmpty {
            Section("Network interfaces") {
                ForEach(Array(vm.interfaces.enumerated()), id: \.offset) { _, nic in
                    VStack(alignment: .leading, spacing: 2) {
                        LabeledContent {
                            Text(verbatim: nic.mac).font(.callout.monospaced())
                        } label: {
                            Text(verbatim: nic.name.isEmpty ? "-" : nic.name)
                        }
                        if !nic.addresses.isEmpty {
                            Text(verbatim: nic.addresses.joined(separator: ", ")).font(.caption).foregroundStyle(
                                .secondary)
                        }
                    }
                }
            }
        }
    }
}

/// "root  vm-pool · 40 GB · ready", its volume and format under it, its error in red.
private struct DiskRow: View {
    let disk: TalosVMDisk

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            let summary = [
                disk.pool.isEmpty ? nil : disk.pool, disk.sizeBytes > 0 ? formatBytes(disk.sizeBytes) : nil,
                disk.phase.isEmpty ? nil : disk.phase,
            ]
            .compactMap { $0 }
            LabeledContent {
                Text(verbatim: summary.joined(separator: " · ")).foregroundStyle(
                    disk.bad ? Color.statusBad : .secondary)
            } label: {
                Text(verbatim: disk.name)
            }
            .font(.callout.monospaced())
            let detail = [
                disk.volume.isEmpty ? nil : disk.volume, disk.format.isEmpty ? nil : disk.format,
                disk.readOnly ? String(localized: "read-only") : nil,
            ]
            .compactMap { $0 }
            if !detail.isEmpty {
                Text(verbatim: detail.joined(separator: " · ")).font(.caption).foregroundStyle(.secondary)
            }
            if !disk.error.isEmpty {
                Text(verbatim: disk.error).font(.caption).foregroundStyle(.statusBad)
            }
        }
    }
}
