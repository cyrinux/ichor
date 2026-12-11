package name.levis.ichor.model

/** One entry of the cluster title menu (both homes). */
enum class ClusterMenuItem {
    SWITCH,
    FLEET,
    MANAGE,
    UPGRADE_CLUSTER,
    UPGRADE_KUBERNETES,
    ADD_NODE,
    ROTATE_CA,
    UPDATES,
    RUNBOOKS,
    ISSUE_CONFIG,
    EXPORT_KUBECONFIG,
    INCIDENT_SUMMARY,
    SHARE_LINK,
    ADD_TO_HOME,
}

/**
 * The cluster title menu by intent, in order: which cluster, operate it, its access, share it. A
 * group with no item is left out, so the menu never shows two dividers in a row. Same groups as
 * iOS (`clusterMenuGroups` in IchorCore), except that Android has one [ClusterMenuItem.ISSUE_CONFIG]
 * entry where iOS has two (renew, another device) and Android alone has Add to home screen. [context] is the active cluster (null: none yet);
 * [canSwitch] is false with a single cluster or when the tablet rail lists them (the rail
 * then has "All clusters" too). A kubeconfig
 * cluster has no Talos API: no upgrades, no Add a node; on Omni, Add a node opens the boot media.
 * Updates (the images and charts with a newer version) needs an active cluster. Rotating the CA
 * and issuing a talosconfig need os:admin on a Talos cluster (never on Omni, which issues them);
 * exporting the kubeconfig needs os:admin, or a kubeconfig cluster (its stored kubeconfig).
 */
fun clusterMenuGroups(context: ContextSummary?, canSwitch: Boolean): List<List<ClusterMenuItem>> {
    val talos = context != null && !context.isKube
    val upgrade = context?.allows(Feature.UPGRADE) == true
    val issue = context?.allows(Feature.ISSUE_CONFIG) == true
    val clusters = listOfNotNull(ClusterMenuItem.SWITCH.takeIf { canSwitch }, ClusterMenuItem.FLEET.takeIf { canSwitch }, ClusterMenuItem.MANAGE)
    val operate = listOfNotNull(
        ClusterMenuItem.UPGRADE_CLUSTER.takeIf { upgrade },
        ClusterMenuItem.UPGRADE_KUBERNETES.takeIf { upgrade },
        ClusterMenuItem.ADD_NODE.takeIf { talos },
        ClusterMenuItem.ROTATE_CA.takeIf { issue },
        ClusterMenuItem.UPDATES.takeIf { context != null },
        ClusterMenuItem.RUNBOOKS,
    )
    val access = listOfNotNull(
        ClusterMenuItem.ISSUE_CONFIG.takeIf { issue },
        ClusterMenuItem.EXPORT_KUBECONFIG.takeIf { context?.allows(Feature.KUBECONFIG) == true },
    )
    val share = listOfNotNull(
        ClusterMenuItem.INCIDENT_SUMMARY.takeIf { context != null },
        ClusterMenuItem.SHARE_LINK,
        ClusterMenuItem.ADD_TO_HOME,
    )
    return listOf(clusters, operate, access, share).filter { it.isNotEmpty() }
}
