package name.levis.ichor.ui.nav

import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import name.levis.ichor.TalosApp
import name.levis.ichor.data.TalosJson
import name.levis.ichor.model.ShareTarget
import name.levis.ichor.model.TalosVmChange
import name.levis.ichor.model.TalosVmForm
import name.levis.ichor.data.activeSummary
import name.levis.ichor.model.DriftFix
import name.levis.ichor.model.PatchPrefill
import name.levis.ichor.model.SnippetPrefill
import name.levis.ichor.model.K8S_CONTAINERS
import name.levis.ichor.model.LogSource
import name.levis.ichor.model.NodeFilter
import name.levis.ichor.model.address
import name.levis.ichor.model.containerLogSubtitle
import name.levis.ichor.model.containerLogTitle
import name.levis.ichor.model.isDemo
import name.levis.ichor.model.sensitive
import name.levis.ichor.ui.capture.CaptureFileScreen
import name.levis.ichor.ui.capture.CaptureScreen
import name.levis.ichor.ui.capture.CapturesScreen
import name.levis.ichor.ui.debug.DebugShellScreen
import name.levis.ichor.ui.debug.ShellKey
import name.levis.ichor.ui.etcd.EtcdScreen
import name.levis.ichor.ui.etcd.ReplaceControlPlaneScreen
import name.levis.ichor.ui.events.EventsScreen
import name.levis.ichor.ui.factory
import name.levis.ichor.ui.hardware.HardwareScreen
import name.levis.ichor.ui.health.HealthScreen
import name.levis.ichor.ui.images.ImagesScreen
import name.levis.ichor.ui.issueconfig.IssueConfigScreen
import name.levis.ichor.ui.rotateca.RotateCAScreen
import name.levis.ichor.ui.kubespan.KubeSpanScreen
import name.levis.ichor.ui.logs.LogsScreen
import name.levis.ichor.ui.machineconfig.MachineConfigScreen
import name.levis.ichor.ui.nettools.NetToolsScreen
import name.levis.ichor.ui.upgrade.ClusterUpgradeScreen
import name.levis.ichor.ui.upgrade.K8sUpgradeScreen
import name.levis.ichor.ui.join.AddNodePath
import name.levis.ichor.ui.join.BootMediaScreen
import name.levis.ichor.ui.join.JoinPreset
import name.levis.ichor.ui.join.JoinNodeScreen
import name.levis.ichor.ui.join.OmniAllocateScreen
import name.levis.ichor.ui.maintenance.MaintenanceScreen
import name.levis.ichor.ui.network.NetworkScreen
import name.levis.ichor.ui.node.NodeDetailScreen
import name.levis.ichor.ui.node.NodeMetaScreen
import name.levis.ichor.ui.node.NodeTabsScreen
import name.levis.ichor.ui.node.PowerAction
import name.levis.ichor.ui.nodes.NodesListDetail
import name.levis.ichor.ui.overview.OverviewViewModel
import name.levis.ichor.ui.resources.ResourceDetailScreen
import name.levis.ichor.ui.resources.ResourceListScreen
import name.levis.ichor.ui.resources.ResourceRef
import name.levis.ichor.ui.resources.ResourceTypesScreen
import name.levis.ichor.ui.storage.StorageScreen
import name.levis.ichor.ui.talosvms.TalosVmsScreen
import name.levis.ichor.ui.node.NodeFilesScreen
import name.levis.ichor.ui.upgrade.UpgradeScreen

/** The Talos screens: a node and its tabs, logs, storage, resources, shells, events, KubeSpan, etcd, health. */
internal fun NavGraphBuilder.talosGraph(nav: NavHostController, app: TalosApp) {
    composable(Routes.NODES, arguments = listOf(navArgument("filter") { type = NavType.StringType; defaultValue = "" })) { entry ->
        // The overview's data and refresh: only ever opened from it, so it is below on the stack.
        val home = remember(entry) { nav.getBackStackEntry(Routes.OVERVIEW) }
        NodesListDetail(
            initialFilter = NodeFilter.entries.firstOrNull { it.name == entry.arguments?.getString("filter") },
            vm = viewModel(viewModelStoreOwner = home, factory = factory { OverviewViewModel(app.talosRepository, app.configRepository, app::overviewSeed) }),
            onBack = { nav.popBackStack() },
            onNodeAction = nav::openNodeAction,
            onOpenNode = { nav.navigate(Routes.node(it.node, it.hostname, it.role)) },
            onTab = { n, tab -> nav.navigate(Routes.nodeTabs(n.node, n.hostname, tab)) },
            onMenu = { n, entry -> nodeMenuRoute(n.node, n.hostname, entry)?.let(nav::navigate) },
            onTalosVms = { n -> nav.navigate(Routes.talosVms(n.node, n.hostname)) },
        )
    }
    composable(
        Routes.NODE,
        arguments = listOf(
            navArgument("addr") { type = NavType.StringType },
            navArgument("host") { type = NavType.StringType },
            navArgument("role") { type = NavType.StringType; defaultValue = "unknown" },
            navArgument("action") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        val host = entry.arguments?.getString("host") ?: addr
        RecordOpened(app, ShareTarget.node(addr, host, 0), host)
        NodeDetailScreen(
            node = addr,
            hostname = host,
            role = entry.arguments?.getString("role") ?: "unknown",
            initialAction = when (entry.arguments?.getString("action")) {
                "reboot" -> PowerAction.REBOOT
                "shutdown" -> PowerAction.SHUTDOWN
                else -> null
            },
            initialCordon = entry.arguments?.getString("action") == "cordon",
            onBack = { nav.popBackStack() },
            onTab = { tab -> nav.navigate(Routes.nodeTabs(addr, host, tab)) },
            onMenu = { item -> nodeMenuRoute(addr, host, item)?.let { nav.navigate(it) } },
            onTalosVms = { nav.navigate(Routes.talosVms(addr, host)) },
        )
    }
    proComposable(
        nav,
        Routes.TALOS_VMS,
        arguments = listOf(
            navArgument("addr") { type = NavType.StringType; defaultValue = "" },
            navArgument("host") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty().ifEmpty { null }
        TalosVmsScreen(
            node = addr,
            hostname = entry.arguments?.getString("host").orEmpty().ifEmpty { addr.orEmpty() },
            onBack = { nav.popBackStack() },
            onConsole = { node, _, vm ->
                val active = app.configRepository.config.value?.activeContext.orEmpty()
                nav.navigate(Routes.talosVmConsole(active, node, vm))
            },
            onLogs = { node, host, vm -> nav.navigate(Routes.talosVmLogs(node, host, vm)) },
            onConfigChange = { node, host, change -> nav.navigate(Routes.machineConfig(node, host, vm = change)) },
        )
    }
    proComposable(
        nav,
        Routes.TALOS_VM_CONSOLE,
        arguments = listOf("ctx", "addr", "vm").map { navArgument(it) { type = NavType.StringType; defaultValue = "" } },
        contextArgument = "ctx",
    ) { entry ->
        val a = entry.arguments
        val name = a?.getString("vm").orEmpty()
        DebugShellScreen(
            key = ShellKey(a?.getString("ctx").orEmpty(), a?.getString("addr").orEmpty(), vm = name, talosVm = true),
            hostname = name,
            onBack = { nav.popBackStack() },
        )
    }
    proComposable(
        nav,
        Routes.TALOS_VM_LOGS,
        arguments = listOf("addr", "host", "vm").map { navArgument(it) { type = NavType.StringType; defaultValue = "" } },
    ) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        LogsScreen(
            node = addr,
            hostname = entry.arguments?.getString("host").orEmpty().ifEmpty { addr },
            source = LogSource.TalosVm(entry.arguments?.getString("vm").orEmpty()),
            onBack = { nav.popBackStack() },
        )
    }
    composable(
        Routes.NODE_TABS,
        arguments = listOf(
            navArgument("addr") { type = NavType.StringType },
            navArgument("host") { type = NavType.StringType },
            navArgument("tab") { type = NavType.IntType; defaultValue = 0 },
        ),
    ) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        val host = entry.arguments?.getString("host") ?: addr
        NodeTabsScreen(
            node = addr,
            hostname = host,
            initialTab = entry.arguments?.getInt("tab") ?: 0,
            onBack = { nav.popBackStack() },
            onLogs = { service -> nav.navigate(Routes.logs(addr, host, service)) },
            onContainerLogs = { c ->
                nav.navigate(Routes.containerLogs(addr, host, c.namespace, c.id, containerLogTitle(c), containerLogSubtitle(c)))
            },
        )
    }
    composable(
        Routes.MACHINE_CONFIG,
        arguments = listOf(
            navArgument("addr") { type = NavType.StringType },
            navArgument("host") { type = NavType.StringType },
            navArgument("fix") { type = NavType.StringType; defaultValue = "" },
            navArgument("before") { type = NavType.StringType; defaultValue = "" },
            navArgument("after") { type = NavType.StringType; defaultValue = "" },
            navArgument("snippet") { type = NavType.StringType; defaultValue = "" },
            navArgument("snippetParams") { type = NavType.StringType; defaultValue = "" },
            navArgument("patch") { type = NavType.StringType; defaultValue = "" },
            navArgument("patchFrom") { type = NavType.StringType; defaultValue = "" },
            navArgument("vmForm") { type = NavType.StringType; defaultValue = "" },
            navArgument("vmRemove") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entry ->
        val args = entry.arguments
        val addr = args?.getString("addr").orEmpty()
        val fix = args?.getString("fix").orEmpty().takeIf { it.isNotEmpty() }?.let {
            DriftFix(it, args?.getString("before").orEmpty(), args?.getString("after").orEmpty())
        }
        val snippet = SnippetPrefill.decode(args?.getString("snippet").orEmpty(), args?.getString("snippetParams").orEmpty())
        val patch = args?.getString("patch").orEmpty().takeIf { it.isNotEmpty() }?.let { PatchPrefill(it, args?.getString("patchFrom").orEmpty()) }
        MachineConfigScreen(
            node = addr,
            hostname = args?.getString("host") ?: addr,
            onBack = { nav.popBackStack() },
            fix = fix,
            snippet = snippet,
            patch = patch,
            vmChange = talosVmChange(args?.getString("vmForm").orEmpty(), args?.getString("vmRemove").orEmpty()),
            onRepoFile = { path, line -> nav.navigate(Routes.repoFile(path, line, noTry = true)) },
            onRepoEdit = { path, quick -> nav.navigate(Routes.repoEdit(path, quick)) },
        )
    }
    composable(Routes.NETWORK, arguments = nodeArguments()) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        NetworkScreen(node = addr, hostname = entry.arguments?.getString("host") ?: addr, onBack = { nav.popBackStack() })
    }
    composable(Routes.HARDWARE, arguments = nodeArguments()) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        HardwareScreen(node = addr, hostname = entry.arguments?.getString("host") ?: addr, onBack = { nav.popBackStack() })
    }
    composable(Routes.IMAGES, arguments = nodeArguments()) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        ImagesScreen(node = addr, hostname = entry.arguments?.getString("host") ?: addr, onBack = { nav.popBackStack() })
    }
    proComposable(
        nav,
        Routes.CAPTURE,
        arguments = nodeArguments() + listOf(
            navArgument("peer") { type = NavType.StringType; defaultValue = "" },
            navArgument("peerHost") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        CaptureScreen(
            node = addr,
            hostname = entry.arguments?.getString("host") ?: addr,
            onBack = { nav.popBackStack() },
            onCaptures = { nav.navigate(Routes.CAPTURES) },
            peer = entry.arguments?.getString("peer").orEmpty(),
            peerHost = entry.arguments?.getString("peerHost").orEmpty(),
        )
    }
    proComposable(nav, Routes.CAPTURES) {
        CapturesScreen(onBack = { nav.popBackStack() }, onOpen = { nav.navigate(Routes.captureFile(it)) })
    }
    proComposable(nav, Routes.CAPTURE_FILE, arguments = listOf(navArgument("name") { type = NavType.StringType })) { entry ->
        CaptureFileScreen(name = entry.arguments?.getString("name").orEmpty(), onBack = { nav.popBackStack() })
    }
    proComposable(
        nav,
        Routes.UPGRADE,
        arguments = nodeArguments() + navArgument("version") { type = NavType.StringType; defaultValue = "" },
    ) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        UpgradeScreen(
            node = addr,
            hostname = entry.arguments?.getString("host") ?: addr,
            initialVersion = entry.arguments?.getString("version").orEmpty(),
            onBack = { nav.popBackStack() },
            onMaintenance = {
                nav.popBackStack()
                nav.navigate(Routes.maintenance(addr, entry.arguments?.getString("host") ?: addr))
            },
        )
    }
    proComposable(
        nav,
        Routes.MAINTENANCE,
        arguments = nodeArguments() + navArgument("drain") { type = NavType.BoolType; defaultValue = false },
    ) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        MaintenanceScreen(
            node = addr,
            hostname = entry.arguments?.getString("host") ?: addr,
            drainOnly = entry.arguments?.getBoolean("drain") ?: false,
            onBack = { nav.popBackStack() },
        )
    }
    composable(Routes.NODE_META, arguments = nodeArguments()) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        NodeMetaScreen(node = addr, hostname = entry.arguments?.getString("host") ?: addr, onBack = { nav.popBackStack() })
    }
    proComposable(
        nav,
        Routes.CLUSTER_UPGRADE,
        arguments = listOf(navArgument("version") { type = NavType.StringType; defaultValue = "" }),
    ) { entry ->
        ClusterUpgradeScreen(initialVersion = entry.arguments?.getString("version").orEmpty(), onBack = { nav.popBackStack() })
    }
    composable(Routes.NET_TOOLS, arguments = nodeArguments()) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        NetToolsScreen(node = addr, hostname = entry.arguments?.getString("host") ?: addr, onBack = { nav.popBackStack() })
    }
    proComposable(nav, Routes.K8S_UPGRADE) { K8sUpgradeScreen(onBack = { nav.popBackStack() }) }
    proComposable(
        nav,
        Routes.JOIN_NODE_PRESET,
        arguments = listOf(
            navArgument("template") { type = NavType.StringType; defaultValue = "" },
            navArgument("host") { type = NavType.StringType; defaultValue = "" },
            navArgument("replacing") { type = NavType.BoolType; defaultValue = false },
        ),
    ) { entry ->
        // Omni joins the machine itself: Add a node is only its boot media there.
        if (app.configRepository.config.value?.activeSummary?.omni == true) {
            BootMediaScreen(
                onBack = { nav.popBackStack() },
                onAddNode = null,
                onAllocate = { nav.navigate(Routes.OMNI_ALLOCATE) { launchSingleTop = true } },
            )
        } else {
            JoinNodeScreen(
                preset = JoinPreset(
                    template = entry.arguments?.getString("template").orEmpty(),
                    hostname = entry.arguments?.getString("host").orEmpty(),
                    replacing = entry.arguments?.getBoolean("replacing") == true,
                ),
                onBack = { nav.popBackStack() },
                onOpenNode = { addr, hostname, role ->
                    nav.popBackStack()
                    nav.navigate(Routes.node(addr, hostname, role))
                },
                onPath = { nav.navigate(Routes.bootMedia(it)) { launchSingleTop = true } },
            )
        }
    }
    composable(Routes.BOOT_MEDIA, arguments = listOf(navArgument("path") { type = NavType.StringType; defaultValue = "" })) { entry ->
        // Add a node takes a machine in maintenance mode; Omni adds its machines itself.
        val active = app.configRepository.config.value?.activeSummary
        val omni = active?.omni == true
        BootMediaScreen(
            initialPath = AddNodePath.fromRoute(entry.arguments?.getString("path")),
            // The demo shows its samples there too, and refuses to allocate.
            onAllocate = if (omni || active?.isDemo == true) {
                { nav.navigate(Routes.OMNI_ALLOCATE) { launchSingleTop = true } }
            } else {
                null
            },
            onBack = { nav.popBackStack() },
            onAddNode = if (omni) null else {
                {
                    // Back to Add a node when it opened this screen, else a new one.
                    if (!nav.popBackStack(Routes.JOIN_NODE_PRESET, inclusive = false)) nav.navigate(Routes.JOIN_NODE)
                }
            },
        )
    }
    composable(Routes.OMNI_ALLOCATE) { OmniAllocateScreen(onBack = { nav.popBackStack() }) }
    composable(Routes.ISSUE_CONFIG) { IssueConfigScreen(onBack = { nav.popBackStack() }) }
    proComposable(nav, Routes.ROTATE_CA) {
        RotateCAScreen(
            onBack = { nav.popBackStack() },
            onIssueConfig = {
                nav.popBackStack()
                nav.navigate(Routes.ISSUE_CONFIG)
            },
        )
    }
    composable(
        Routes.LOGS,
        arguments = listOf(
            navArgument("addr") { type = NavType.StringType },
            navArgument("host") { type = NavType.StringType },
            navArgument("service") { type = NavType.StringType; defaultValue = "" },
            navArgument("container") { type = NavType.StringType; defaultValue = "" },
            navArgument("ns") { type = NavType.StringType; defaultValue = "" },
            navArgument("title") { type = NavType.StringType; defaultValue = "" },
            navArgument("subtitle") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        val container = entry.arguments?.getString("container").orEmpty()
        LogsScreen(
            node = addr,
            hostname = entry.arguments?.getString("host") ?: addr,
            source = if (container.isEmpty()) {
                LogSource.Service(entry.arguments?.getString("service")?.takeIf { it.isNotEmpty() })
            } else {
                LogSource.Container(
                    id = container,
                    namespace = entry.arguments?.getString("ns").orEmpty().ifEmpty { K8S_CONTAINERS },
                    title = entry.arguments?.getString("title").orEmpty().ifEmpty { container.take(12) },
                    subtitle = entry.arguments?.getString("subtitle").orEmpty(),
                )
            },
            onBack = { nav.popBackStack() },
        )
    }
    composable(Routes.STORAGE, arguments = nodeArguments()) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        StorageScreen(node = addr, hostname = entry.arguments?.getString("host") ?: addr, onBack = { nav.popBackStack() })
    }
    composable(Routes.NODE_FILES, arguments = nodeArguments()) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        NodeFilesScreen(node = addr, hostname = entry.arguments?.getString("host") ?: addr, onBack = { nav.popBackStack() })
    }
    composable(Routes.RESOURCES, arguments = nodeArguments()) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        val host = entry.arguments?.getString("host") ?: addr
        ResourceTypesScreen(
            node = addr,
            hostname = host,
            onBack = { nav.popBackStack() },
            onType = { nav.navigate(Routes.resourceList(addr, host, it.namespace, it.type, it.sensitive)) },
        )
    }
    composable(Routes.RESOURCE_LIST, arguments = resourceArguments()) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        val host = entry.arguments?.getString("host") ?: addr
        val ref = entry.resourceRef(addr)
        ResourceListScreen(
            ref = ref,
            hostname = host,
            onBack = { nav.popBackStack() },
            // The item's own namespace when the list spans several.
            onItem = { nav.navigate(Routes.resource(addr, host, ref.copy(namespace = it.namespace.ifEmpty { ref.namespace }), it.id)) },
        )
    }
    composable(Routes.RESOURCE, arguments = resourceArguments() + navArgument("id") { type = NavType.StringType }) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        ResourceDetailScreen(
            ref = entry.resourceRef(addr),
            id = entry.arguments?.getString("id").orEmpty(),
            onBack = { nav.popBackStack() },
        )
    }
    proComposable(
        nav,
        Routes.DEBUG,
        arguments = listOf(
            navArgument("addr") { type = NavType.StringType },
            navArgument("host") { type = NavType.StringType },
            navArgument("ctx") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty()
        val context = entry.arguments?.getString("ctx").orEmpty()
            .ifEmpty { app.configRepository.config.value?.activeContext.orEmpty() }
        DebugShellScreen(
            key = ShellKey(context, addr),
            hostname = entry.arguments?.getString("host") ?: addr,
            onBack = { nav.popBackStack() },
        )
    }
    composable(
        Routes.EVENTS,
        arguments = listOf(
            navArgument("addr") { type = NavType.StringType; defaultValue = "" },
            navArgument("host") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entry ->
        val addr = entry.arguments?.getString("addr").orEmpty().ifEmpty { null }
        EventsScreen(
            node = addr,
            hostname = addr?.let { entry.arguments?.getString("host")?.ifEmpty { null } ?: it },
            onBack = { nav.popBackStack() },
        )
    }
    composable(Routes.KUBESPAN) {
        KubeSpanScreen(
            onBack = { nav.popBackStack() },
            // Only a node the talosconfig targets has a detail screen.
            onNode = { n -> if (n.node.isNotBlank()) nav.navigate(Routes.node(n.node, n.hostname, n.role)) },
            onCaptureBoth = { a, b -> nav.navigate(Routes.capture(a.node, a.hostname, b.node, b.hostname)) },
        )
    }
    composable(Routes.ETCD) {
        EtcdScreen(
            onBack = { nav.popBackStack() },
            onReplace = { m -> nav.navigate(Routes.replaceControlPlane(m.id, m.address, m.hostname)) },
        )
    }
    composable(
        Routes.REPLACE_CONTROL_PLANE,
        arguments = listOf(
            navArgument("member") { type = NavType.StringType },
            navArgument("addr") { type = NavType.StringType },
            navArgument("host") { type = NavType.StringType },
        ),
    ) { entry ->
        ReplaceControlPlaneScreen(
            memberId = entry.arguments?.getString("member").orEmpty(),
            node = entry.arguments?.getString("addr").orEmpty(),
            hostname = entry.arguments?.getString("host").orEmpty(),
            onBack = { nav.popBackStack() },
            onOpenConfig = { addr, host -> nav.navigate(Routes.machineConfig(addr, host)) },
            onJoinNode = { template, host -> nav.navigate(Routes.joinNode(template, host, replacing = true)) },
        )
    }
    composable(Routes.HEALTH) {
        HealthScreen(
            onBack = { nav.popBackStack() },
            onDiagnose = { note -> nav.navigate(Routes.diagnosis(note)) },
            onKubeSpan = { nav.navigate(Routes.KUBESPAN) },
        )
    }
}

/** The addr/host arguments of a per-node screen. */
private fun nodeArguments() = listOf(
    navArgument("addr") { type = NavType.StringType },
    navArgument("host") { type = NavType.StringType },
)

/** The arguments of the resource browser's list and detail screens. */
private fun resourceArguments() = nodeArguments() + listOf(
    navArgument("ns") { type = NavType.StringType; defaultValue = "" },
    navArgument("type") { type = NavType.StringType },
    navArgument("sensitive") { type = NavType.BoolType; defaultValue = false },
)

private fun NavBackStackEntry.resourceRef(addr: String) = ResourceRef(
    node = addr,
    namespace = arguments?.getString("ns").orEmpty(),
    type = arguments?.getString("type").orEmpty(),
    sensitive = arguments?.getBoolean("sensitive") ?: false,
)

/** The Talos VM change the machine config route carries: a form (JSON) or a VM to remove. */
private fun talosVmChange(form: String, remove: String): TalosVmChange? = when {
    form.isNotEmpty() -> runCatching { TalosVmChange.Draft(TalosJson.decodeFromString(TalosVmForm.serializer(), form)) }.getOrNull()
    remove.isNotEmpty() -> TalosVmChange.Remove(remove)
    else -> null
}
