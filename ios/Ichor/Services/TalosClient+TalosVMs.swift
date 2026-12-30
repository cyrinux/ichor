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

    /// `talosctl hypervisor console VM`: the serial console of `vm` on `node`, raw bytes with no
    /// size to set; one session per VM. Events go to the listener (from Go threads).
    func startNodeVMConsole(node: String, vm: String, listener: IchorgoDebugListenerProtocol) -> IchorgoDebugSession? {
        IchorgoStartNodeVMConsole(config, context, node, vm, listener)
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
