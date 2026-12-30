package name.levis.ichor.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Balance
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Dataset
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Policy
import androidx.compose.material.icons.outlined.QueryStats
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.Upgrade
import androidx.compose.material.icons.outlined.VpnLock
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import name.levis.ichor.R
import name.levis.ichor.data.ProFeature
import name.levis.ichor.model.DataServices
import name.levis.ichor.model.PluginDetectItem
import name.levis.ichor.model.ServiceFamily
import name.levis.ichor.model.ServiceHealth
import name.levis.ichor.model.detected
import name.levis.ichor.model.family
import name.levis.ichor.model.summary
import name.levis.ichor.model.title
import name.levis.ichor.ui.components.HealthDot
import name.levis.ichor.ui.components.SectionCard
import name.levis.ichor.ui.dataservices.fallbackIcon
import name.levis.ichor.ui.pro.ProLockBadge

/** One screen the tools card opens; [health] is a dot for a system that needs a look. */
/** [pro]: the Pro feature the tool opens, a lock beside it while locked (Play build). */
private data class KubeTool(val label: String, val icon: ImageVector, val onClick: () -> Unit, val health: ServiceHealth? = null, val pro: ProFeature? = null)

/** A heading over the screens of one family. */
private data class KubeToolGroup(val title: String, val tools: List<KubeTool>)

private val TileSize = 36.dp
private val RowPadding = 4.dp
private val TileGap = 12.dp
private val ChevronSize = 24.dp
private val ColumnGap = 8.dp

/** Everything in a row that is not the label: padding, icon tile, gaps and chevron. */
private val RowChrome = RowPadding * 2 + TileSize + TileGap + RowPadding + ChevronSize

/**
 * The Kubernetes screens that work with these credentials alone, grouped by family: an icon
 * on a quiet secondary tile, the label in onSurface and a chevron. Primary stays for selection.
 */
@Composable
internal fun KubeToolsCard(
    nav: KubeHomeNavigation,
    crossplane: Boolean = false,
    tailscale: Boolean = false,
    clusterLifecycle: Boolean = false,
    argoRollouts: Boolean = false,
    virtualMachines: Boolean = false,
    policies: Boolean = false,
    /** Opens the Talos hypervisor's VMs (Talos overview); null hides the entry (no VM, older Talos). */
    talosVms: (() -> Unit)? = null,
    /** The active CRD plugins of other categories than Data services, each a tool in its family. */
    plugins: List<PluginDetectItem> = emptyList(),
    /** The integrations read with Data services: those outside storage open from their family. */
    dataServices: DataServices? = null,
) {
    val groups = kubeToolGroups(nav, crossplane = crossplane, tailscale = tailscale, clusterLifecycle = clusterLifecycle, argoRollouts = argoRollouts, virtualMachines = virtualMachines, policies = policies, talosVms = talosVms, plugins = plugins, dataServices = dataServices)
    val labelStyle = MaterialTheme.typography.bodyLarge
    SectionCard(stringResource(R.string.common_kind_kubernetes)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val twoColumns = labelsFitTwoColumns(groups.flatMap { g -> g.tools.map { it.label } }, labelStyle, maxWidth)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                groups.forEachIndexed { index, group ->
                    if (index > 0) Spacer(Modifier.height(8.dp))
                    KubeToolGroupSection(group, twoColumns, labelStyle)
                }
            }
        }
    }
}

/**
 * Two columns only when the widest label, measured at the user's text size, fits on one line
 * in half the width; otherwise one column, where a long label wraps instead of being cut.
 */
@Composable
private fun labelsFitTwoColumns(labels: List<String>, style: TextStyle, width: Dp): Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widest = labels.maxOfOrNull { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width } ?: 0
    val room = (width - ColumnGap) / 2 - RowChrome
    return with(density) { widest.toDp() } <= room
}

@Composable
private fun KubeToolGroupSection(group: KubeToolGroup, twoColumns: Boolean, labelStyle: TextStyle) {
    Text(
        group.title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = RowPadding).semantics { heading() },
    )
    if (!twoColumns) {
        group.tools.forEach { KubeToolRow(it, labelStyle, Modifier.fillMaxWidth()) }
        return
    }
    group.tools.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(ColumnGap)) {
            pair.forEach { KubeToolRow(it, labelStyle, Modifier.weight(1f).fillMaxHeight()) }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

/** A 48 dp minimum row that opens [tool]'s screen; the label wraps at large text sizes. */
@Composable
private fun KubeToolRow(tool: KubeTool, labelStyle: TextStyle, modifier: Modifier) {
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = tool.onClick)
            .padding(RowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(TileSize)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(tool.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(TileGap))
        Text(tool.label, style = labelStyle, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        tool.health?.let {
            Spacer(Modifier.width(RowPadding))
            HealthDot(it)
        }
        tool.pro?.let { ProLockBadge(it) }
        Spacer(Modifier.width(RowPadding))
        Icon(
            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(ChevronSize),
        )
    }
}

/** Every tools-card screen in its family; the conditional ones only when the cluster serves them. */
@Composable
private fun kubeToolGroups(
    nav: KubeHomeNavigation,
    crossplane: Boolean,
    tailscale: Boolean,
    clusterLifecycle: Boolean,
    argoRollouts: Boolean,
    virtualMachines: Boolean,
    policies: Boolean,
    talosVms: (() -> Unit)?,
    plugins: List<PluginDetectItem>,
    dataServices: DataServices?,
): List<KubeToolGroup> = kubeToolGroupsNative(nav, crossplane, tailscale, clusterLifecycle, argoRollouts, virtualMachines, policies, talosVms).mapIndexed { index, group ->
    val systems = dataServices?.let { services ->
        services.detected.filter { serviceToolGroup(it.family) == index }.map { kind ->
            val health = services.summary(kind)?.takeIf { it.attention > 0 }?.health
            KubeTool(kind.title, kind.fallbackIcon, { nav.onDataServices(kind, true) }, health)
        }
    }.orEmpty()
    val extra = plugins.filter { pluginToolGroup(it.category) == index }.map { KubeTool(it.name, Icons.Outlined.Extension, { nav.onPlugin(it) }) }
    group.copy(tools = group.tools + systems + extra)
}.filter { it.tools.isNotEmpty() }

// The families' indexes in kubeToolGroupsNative.
private const val WORKLOADS = 0
private const val NETWORKING = 1
private const val SECURITY = 3
private const val BROWSE = 5

/**
 * Which family a plugin's tool joins: workloads, networking, security, else browse. Storage gets
 * none: data services plugins are tabs of the Data services screen instead.
 */
private fun pluginToolGroup(category: String): Int = when (category) {
    "workloads", "compute" -> WORKLOADS
    "networking" -> NETWORKING
    "policies", "security" -> SECURITY
    else -> BROWSE
}

/** Which family a system read with Data services joins; none (-1) for storage, which stays there. */
private fun serviceToolGroup(family: ServiceFamily): Int = when (family) {
    ServiceFamily.WORKLOADS -> WORKLOADS
    ServiceFamily.NETWORKING -> NETWORKING
    ServiceFamily.SECURITY -> SECURITY
    ServiceFamily.DATA -> -1
}

@Composable
private fun kubeToolGroupsNative(
    nav: KubeHomeNavigation,
    crossplane: Boolean,
    tailscale: Boolean,
    clusterLifecycle: Boolean,
    argoRollouts: Boolean,
    virtualMachines: Boolean,
    policies: Boolean,
    talosVms: (() -> Unit)?,
): List<KubeToolGroup> = listOf(
    KubeToolGroup(
        stringResource(R.string.kube_tools_group_workloads),
        listOfNotNull(
            KubeTool(stringResource(R.string.overview_action_workloads), Icons.Outlined.Widgets, nav.onWorkloads),
            KubeTool(stringResource(R.string.kube_jobs_title), Icons.Outlined.TaskAlt, nav.onJobs),
            KubeTool(stringResource(R.string.kb_helm_title), Icons.Outlined.Inventory2, nav.onHelm),
            KubeTool(stringResource(R.string.autoscaling_title), Icons.Outlined.Speed, nav.onAutoscaling),
            // Only when the cluster serves KubeVirt: the read answers "not installed" quickly.
            if (virtualMachines) KubeTool(stringResource(R.string.vm_title), Icons.Outlined.Computer, nav.onVirtualMachines) else null,
            // Only when the cluster serves Argo Rollouts: the read answers "not installed" quickly.
            if (argoRollouts) KubeTool(stringResource(R.string.argo_rollouts_title), Icons.Outlined.Upgrade, nav.onArgoRollouts) else null,
        ),
    ),
    KubeToolGroup(
        stringResource(R.string.kube_tools_group_networking),
        listOfNotNull(
            KubeTool(stringResource(R.string.kube_services_title), Icons.Outlined.Lan, nav.onServices),
            KubeTool(stringResource(R.string.netpol_title), Icons.Outlined.Policy, nav.onNetworkPolicies),
            KubeTool(stringResource(R.string.lb_title), Icons.Outlined.Balance, nav.onLoadBalancing),
            // Only when the cluster runs the Tailscale operator.
            if (tailscale) KubeTool(stringResource(R.string.tailscale_title), Icons.Outlined.VpnLock, nav.onTailscale) else null,
        ),
    ),
    KubeToolGroup(
        stringResource(R.string.kube_tools_group_storage),
        listOfNotNull(
            KubeTool(stringResource(R.string.storage_title), Icons.Outlined.Storage, nav.onStorage),
            // The Talos hypervisor's VMs (not KubeVirt's): only once a node reports some.
            talosVms?.let { KubeTool(stringResource(R.string.talos_vms_title), Icons.Outlined.Computer, it, pro = ProFeature.TALOS_VMS) },
            KubeTool(stringResource(R.string.data_services_title), Icons.Outlined.Dataset, { nav.onDataServices(null, false) }),
        ),
    ),
    // Certificates and secrets: only the systems and plugins that join it, shown when one does.
    KubeToolGroup(stringResource(R.string.kube_tools_group_security), emptyList()),
    KubeToolGroup(
        stringResource(R.string.kube_tools_group_observe),
        listOfNotNull(
            KubeTool(stringResource(R.string.kube_events_stream_title), Icons.Outlined.Timeline, nav.onEvents),
            KubeTool(stringResource(R.string.metrics_title), Icons.Outlined.QueryStats, nav.onMetrics),
            KubeTool(stringResource(R.string.log_search_title), Icons.AutoMirrored.Outlined.ManageSearch, nav.onLogSearch),
            KubeTool(stringResource(R.string.checkup_title), Icons.Outlined.HealthAndSafety, nav.onCheckup),
            KubeTool(stringResource(R.string.capacity_title), Icons.Outlined.DataUsage, nav.onCapacity),
            KubeTool(stringResource(R.string.apihealth_title), Icons.Outlined.MonitorHeart, nav.onApiHealth),
            // Only when the cluster runs Kyverno or Gatekeeper: the read answers "not installed" quickly.
            if (policies) KubeTool(stringResource(R.string.kpol_title), Icons.Outlined.Gavel, nav.onPolicies) else null,
        ),
    ),
    KubeToolGroup(
        stringResource(R.string.kube_tools_group_browse),
        listOfNotNull(
            KubeTool(stringResource(R.string.kb_title), Icons.Outlined.Category, nav.onResources),
            // Only when the cluster runs Crossplane: the read answers "not installed" quickly.
            if (crossplane) KubeTool(stringResource(R.string.crossplane_title), Icons.Outlined.Extension, nav.onCrossplane) else null,
            // Only on a management cluster running Cluster API or Sidero Metal.
            if (clusterLifecycle) KubeTool(stringResource(R.string.cluster_lifecycle_title), Icons.Outlined.AccountTree, nav.onClusterLifecycle) else null,
        ),
    ),
)
