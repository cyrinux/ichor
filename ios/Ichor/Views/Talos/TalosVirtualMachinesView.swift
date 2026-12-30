import SwiftUI
import IchorCore

/// A Talos VM with the node that runs it: the sheet's item (two nodes may run VMs of one name).
struct TalosVMRef: Identifiable, Hashable {
    let node: String
    let hostname: String
    let vm: TalosVM

    var id: String { "\(node)/\(vm.name)" }
}

/// The virtual machines the Talos hypervisor (Talos 1.15) runs (os:reader): counts by state,
/// then one section per node (just `node`'s VMs when set), each VM with its state, resources and
/// first address; one opens its sheet. A node whose Talos lacks the hypervisor says what it
/// needs. The sheet starts, stops and reboots a VM (os:operator); one node's list creates a VM, and
/// the sheet edits or removes one (os:admin), each through the machine config editor's review.
struct TalosVirtualMachinesView: View {
    /// One node's VMs; nil: every node of the cluster.
    var node: String?
    var hostname = ""

    @Environment(AppModel.self) private var model
    @State private var state: LoadState<TalosClusterVMs> = .loading
    /// The VM whose sheet is open ("node/name"): the sheet follows the polled list.
    @State private var selected: String?
    /// VMs with a power action in flight ("node/name").
    @State private var running: Set<String> = []
    @State private var resultMessage: String?
    /// Polls until then even before the VM shows a change: the hypervisor takes a moment.
    @State private var boostUntil = Date.distantPast
    /// The New or Edit sheet.
    @State private var formTarget: TalosVMFormTarget?
    /// A VM change in the machine config editor (pushed); nil again once back.
    @State private var configTarget: TalosVMConfigTarget?

    private var report: TalosClusterVMs? {
        if case .loaded(let report, _, _) = state { return report }
        return nil
    }

    private var refs: [TalosVMRef] {
        (report?.nodes ?? []).flatMap { entry in
            entry.report.vms.map { TalosVMRef(node: entry.node, hostname: entry.title, vm: $0) }
        }
    }

    var body: some View {
        LoadStateView(state: state, retry: load) { report in
            list(report)
        }
        .task { await load() }
        .task { await poll() }
        .navigationTitle(Text("Talos virtual machines"))
        .navigationBarTitleDisplayMode(.inline)
        .sheet(
            item: Binding(
                get: { selected.flatMap { id in refs.first { $0.id == id } } },
                set: { selected = $0?.id })
        ) { ref in
            TalosVirtualMachineSheet(
                ref: ref, busy: running.contains(ref.id),
                onPower: { power in
                    // Back to the list: the result's alert shows there, over the state it changes.
                    selected = nil
                    Task { await run(power, on: ref) }
                },
                onEdit: {
                    selected = nil
                    formTarget = TalosVMFormTarget(node: ref.node, hostname: ref.hostname, editing: ref.vm.name)
                },
                onRemove: {
                    selected = nil
                    configTarget = TalosVMConfigTarget(
                        node: ref.node, hostname: ref.hostname, change: .remove(ref.vm.name))
                }
            )
        }
        .sheet(item: $formTarget) { target in
            TalosVirtualMachineFormSheet(
                node: target.node, hostname: target.hostname, editing: target.editing
            ) { form in
                configTarget = TalosVMConfigTarget(node: target.node, hostname: target.hostname, change: .draft(form))
            }
        }
        .navigationDestination(item: $configTarget) { target in
            MachineConfigView(node: target.node, hostname: target.hostname, vmChange: target.change)
        }
        .onChange(of: configTarget) { _, target in
            // Back from the editor: the change may have been tried; read again, and for a while.
            guard target == nil else { return }
            boostUntil = Date().addingTimeInterval(60)
            Task { await load() }
        }
        .messageAlert($resultMessage)
    }

    private func list(_ report: TalosClusterVMs) -> some View {
        // One node's list shows its node even without VMs: that is where a first one is created.
        let shown = node == nil ? report.shown : report.nodes
        return List {
            Section {
                TalosVMCountChips(vms: report.all)
                if node != nil, !hostname.isEmpty {
                    Text(verbatim: hostname).font(.caption.monospaced()).foregroundStyle(.secondary)
                }
            }
            TalosVMProblemsSection(report: report) { ref in
                selected = ref.id
            }
            ForEach(shown) { entry in
                Section {
                    nodeNotice(entry)
                    // One node's list only: the cluster list does not say on which node.
                    if node != nil, entry.report.supported, entry.error.isEmpty {
                        TalosVMNewButton {
                            formTarget = TalosVMFormTarget(node: entry.node, hostname: entry.title, editing: nil)
                        }
                    }
                    ForEach(entry.report.vms, id: \.name) { vm in
                        Button {
                            selected = TalosVMRef(node: entry.node, hostname: entry.title, vm: vm).id
                        } label: {
                            TalosVMRow(vm: vm)
                        }
                    }
                } header: {
                    // One node's screen: its name is in the first section already.
                    if node == nil { Text(verbatim: entry.title) }
                }
            }
        }
        .accessibilityIdentifier(SmokeID.screen("talos-vms"))
        .overlay {
            if shown.allSatisfy({ $0.report.vms.isEmpty && $0.report.supported && $0.error.isEmpty }) {
                ContentUnavailableView("No virtual machines.", systemImage: "desktopcomputer")
            }
        }
        .refreshable { await load() }
        .themedBackground()
    }

    /// Why a node shows no VM, or what part of it could not be read.
    @ViewBuilder private func nodeNotice(_ entry: TalosNodeVMsEntry) -> some View {
        if !entry.error.isEmpty {
            ErrorOrNoticeText(message: String(localized: "Could not read everything: \(entry.error)"))
        } else if !entry.report.supported {
            VersionNoticeRow(
                text: FeatureSupport(supported: false, reason: entry.report.reason).localizedNotice
                    ?? String(localized: "Not available on this node's Talos version"))
        } else if !entry.report.errors.isEmpty {
            let errors = entry.report.errors.keys.sorted().compactMap { entry.report.errors[$0] }
            ErrorOrNoticeText(
                message: String(localized: "Could not read everything: \(errors.joined(separator: "; "))"))
        }
    }

    private func load() async {
        guard let client = model.client else { return }
        state = state.refreshed(with: await .from { try await fetch(client) })
    }

    private func fetch(_ client: TalosClient) async throws -> TalosClusterVMs {
        guard let node else { return try await client.clusterVirtualMachines() }
        let report = try await client.nodeVirtualMachines(node: node)
        return TalosClusterVMs.ofNode(node, hostname: hostname, report: report)
    }

    /// Reads again every few seconds while a VM is on its way or an action was just asked.
    private func poll() async {
        while !Task.isCancelled {
            try? await Task.sleep(for: .seconds(5))
            if Date() < boostUntil || report?.busy == true { await load() }
        }
    }

    /// Runs `power` once (never retried: a retried reboot reboots twice), then reads again.
    private func run(_ power: TalosVMPower, on ref: TalosVMRef) async {
        guard let client = model.client, !running.contains(ref.id) else { return }
        running.insert(ref.id)
        defer { running.remove(ref.id) }
        do {
            _ = try await client.nodeVMAction(node: ref.node, vm: ref.vm.name, power: power)
            resultMessage = String(localized: "\(power.title) requested for \(ref.vm.name)")
            boostUntil = Date().addingTimeInterval(20)
            await load()
        } catch {
            resultMessage = String(localized: "\(power.title) failed on \(ref.vm.name): \(error.localizedDescription)")
        }
    }
}

/// Running, stopped, failing and pending counts, the KubeVirt list's chips.
struct TalosVMCountChips: View {
    let vms: [TalosVM]

    var body: some View {
        let c = TalosVMCounts(vms)
        VmCountChips(chips: [
            VmCountChip(count: c.running, label: String(localized: "\(c.running) running"), color: .statusOK),
            VmCountChip(count: c.stopped, label: String(localized: "\(c.stopped) stopped"), color: .secondary),
            VmCountChip(count: c.failing, label: String(localized: "\(c.failing) failing"), color: .statusBad),
            VmCountChip(count: c.changing, label: String(localized: "\(c.changing) pending"), color: .statusWarn),
        ])
    }
}

/// "1 running · 1 stopped · 1 failing": the node hub's row under its title.
func talosVMSummary(_ vms: [TalosVM]) -> String {
    let c = TalosVMCounts(vms)
    return [
        c.running > 0 ? String(localized: "\(c.running) running") : nil,
        c.stopped > 0 ? String(localized: "\(c.stopped) stopped") : nil,
        c.failing > 0 ? String(localized: "\(c.failing) failing") : nil,
        c.changing > 0 ? String(localized: "\(c.changing) pending") : nil,
    ]
    .compactMap { $0 }.joined(separator: " · ")
}

/// The node hub's row under its title: the counts, or "No virtual machines." on a node without.
func talosVMRowSummary(_ vms: [TalosVM]) -> String {
    vms.isEmpty ? String(localized: "No virtual machines.") : talosVMSummary(vms)
}

/// "4 vCPU · 8 GB", nil when the spec sets neither.
func talosVMResources(_ vm: TalosVM) -> String? {
    let parts = [
        vm.cpus > 0 ? String(localized: "\(vm.cpus) vCPU") : nil,
        vm.memoryBytes > 0 ? formatBytes(vm.memoryBytes) : nil,
    ]
    .compactMap { $0 }
    return parts.isEmpty ? nil : parts.joined(separator: "  ·  ")
}

/// Name and state, then CPUs, memory and the first address; the error under it, in red.
private struct TalosVMRow: View {
    let vm: TalosVM

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 8) {
                Text(verbatim: vm.name).font(.subheadline.monospaced()).lineLimit(1)
                Spacer()
                VmStateBadge(label: vm.stateLabel, state: vm.vmState)
            }
            let detail = [talosVMResources(vm), vm.firstAddress].compactMap { $0 }
            if !detail.isEmpty {
                Text(verbatim: detail.joined(separator: "  ·  ")).font(.caption).foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            if !vm.error.isEmpty {
                Text(verbatim: vm.error).font(.caption).foregroundStyle(.statusBad).lineLimit(2)
            }
        }
        .foregroundStyle(.primary)
    }
}
