import Foundation
import IchorCore
import Ichorgo

/// The Talos hypervisor's virtual machines (Talos 1.15), through the Talos API (os:reader; the
/// power actions os:operator).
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
}
