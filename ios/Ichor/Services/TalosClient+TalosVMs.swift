import Foundation
import IchorCore
import Ichorgo

/// The Talos hypervisor's virtual machines (Talos 1.15), through the Talos API (os:reader; the
/// power actions os:operator; the serial console and log os:admin).
extension TalosClient {
    /// The VMs on `node`, their disks and its content libraries; `supported` is false with a
    /// reason on an older Talos.
    func nodeVirtualMachines(node: String) async throws -> TalosNodeVMs {
        try await Self.json { [config, context] in IchorgoNodeVirtualMachines(config, context, node, $0) }
    }

    /// `nodeVirtualMachines` for every node, in parallel; a node that does not answer carries an error.
    func clusterVirtualMachines() async throws -> TalosClusterVMs {
        try await Self.json { [config, context] in IchorgoClusterVirtualMachines(config, context, $0) }
    }

    /// `talosctl hypervisor start|stop|reboot` of `vm` on `node`; `force` (stop and reboot) destroys
    /// the domain instead of asking the guest. The Go core refuses what the state forbids; never
    /// retried.
    func nodeVMAction(node: String, vm: String, power: TalosVMPower) async throws -> TalosVMActionResult {
        try await Self.json { [config, context] in
            IchorgoNodeVMAction(config, context, node, vm, power.action.rawValue, power.force, $0)
        }
    }

    /// What `node` offers a new or edited VM (os:admin): pools, libraries, links, profiles, its
    /// totals, and the existing VMs' forms.
    func nodeVMOptions(node: String) async throws -> TalosVMOptions {
        try await Self.json { [config, context] in IchorgoNodeVMOptions(config, context, node, $0) }
    }

    /// `node`'s config with the VM of `form` added or replaced (os:admin; checked by the machinery
    /// and with a dry run), redacted: the draft the review shows. With problems there is no draft.
    func nodeVMConfigDraft(node: String, form: TalosVMForm) async throws -> TalosVMConfigDraft {
        let json = try TalosJSON.encode(form)
        return try await Self.json { [config, context] in IchorgoNodeVMConfigDraft(config, context, node, json, $0) }
    }

    /// `node`'s config without the VM `vm` (os:admin), redacted: the draft the review shows; its
    /// disk volumes stay on their pool.
    func nodeVMConfigRemove(node: String, vm: String) async throws -> TalosVMConfigRemoval {
        try await Self.json { [config, context] in IchorgoNodeVMConfigRemove(config, context, node, vm, $0) }
    }

    /// `talosctl hypervisor console VM`: the serial console of `vm` on `node`, raw bytes with no
    /// size to set; one session per VM. Events go to the listener (from Go threads).
    func startNodeVMConsole(node: String, vm: String, listener: IchorgoDebugListenerProtocol) -> IchorgoDebugSession? {
        IchorgoStartNodeVMConsole(config, context, node, vm, listener)
    }

    /// One PNG of the display of the running VM `vm` on `node` (os:admin), scaled down to fit
    /// 1280 × 1280; the demo cluster and screenshot mode answer a sample image. Kept in memory only.
    func nodeVMScreen(node: String, vm: String) async throws -> Data {
        try await Self.run { [config, context] in IchorgoNodeVMScreen(config, context, node, vm, 0, 0, $0) ?? Data() }
    }

    /// `talosctl logs --kind=vm VM --tail N`: the serial log of `vm` kept on `node`.
    func vmLogs(node: String, vm: String, lines: Int = 500) async throws -> LogTail {
        try await Self.json { [config, context] in IchorgoNodeVMLogs(config, context, node, vm, lines, $0) }
    }

    /// `talosctl logs --kind=vm -f VM`, starting with the last `tailLines`.
    func followVMLogs(node: String, vm: String, tailLines: Int = 200) -> AsyncStream<LogFollowItem> {
        TalosClient.bridged { continuation in
            let bridge = LogBridge(
                line: { continuation.yield(.line($0)) },
                done: {
                    continuation.yield(.done(error: $0))
                    continuation.finish()
                }
            )
            let run = IchorgoStartNodeVMLogFollow(config, context, node, vm, tailLines, bridge)
            return BridgedRun(bridge) { run?.cancel() }
        }
    }
}
