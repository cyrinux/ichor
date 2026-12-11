import Foundation

/// One entry of the cluster title menu (both homes).
public enum ClusterMenuItem: Hashable, Sendable {
    case switchCluster, fleet, manage
    case upgradeCluster, upgradeKubernetes, addNode, rotateCA, updates, runbooks
    case renewCertificate, issueConfig, exportKubeconfig
    case incidentSummary, shareLink
}

/// The cluster title menu by intent, in order: which cluster, operate it, its access, share it. A
/// group with no item is left out, so the menu never shows two dividers in a row. Same groups as
/// Android (`clusterMenuGroups` in ClusterMenuItems.kt), except that iOS has two access entries
/// (renew, another device) where Android has one, and no Add to home screen. `context` is the
/// active cluster (nil: none yet); `canSwitch` is false with a single cluster (no switch, no
/// "All clusters"). A kubeconfig cluster has no Talos API: no upgrades, no Add a node; on Omni,
/// Add a node opens the boot media. Updates (the images and charts with a newer version) needs
/// an active cluster. Rotating the CA and the certificate entries need os:admin on a Talos
/// cluster (never on Omni, which issues the configs itself); exporting the kubeconfig needs
/// os:admin, or a kubeconfig cluster (its stored kubeconfig).
public func clusterMenuGroups(context: ContextSummary?, canSwitch: Bool) -> [[ClusterMenuItem]] {
    let talos = context.map { !$0.isKube } ?? false
    let upgrade = context?.allows(.upgrade) ?? false
    let issue = context?.allows(.issueConfig) ?? false
    let clusters: [ClusterMenuItem] = (canSwitch ? [.switchCluster, .fleet] : []) + [.manage]
    let operate: [ClusterMenuItem] =
        (upgrade ? [.upgradeCluster, .upgradeKubernetes] : [])
        + (talos ? [.addNode] : []) + (issue ? [.rotateCA] : [])
        + (context != nil ? [.updates] : []) + [.runbooks]
    let access: [ClusterMenuItem] =
        (issue ? [.renewCertificate, .issueConfig] : [])
        + (context?.allows(.kubeconfig) == true ? [.exportKubeconfig] : [])
    let share: [ClusterMenuItem] = (context != nil ? [.incidentSummary] : []) + [.shareLink]
    return [clusters, operate, access, share].filter { !$0.isEmpty }
}
