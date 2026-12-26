import Foundation
import IchorCore

/// Every screen the app pushes; `MainNavigation` shows each one.
enum Route: Hashable {
    case node(NodeRef)
    /// Node tabs opened on Live; node hub with a reboot/shutdown confirmation (from row swipes).
    case nodeLive(NodeRef)
    case nodePower(NodeRef, PowerAction)
    /// Every node to a Talos version, one after the other ("": the newest stable release).
    case clusterUpgrade(version: String)
    /// The Kubernetes upgrade (talosctl upgrade-k8s).
    case k8sUpgrade
    /// "Add a node…": a node in maintenance mode, booted from the Talos ISO.
    case joinNode
    /// Add a node preset by Replace a control plane: template, the old host name, Replacing on.
    case joinNodePreset(JoinPreset)
    /// Step 0 of Add a node (and all of it on Omni): where the new node comes from, nil asks.
    case bootMedia(AddNodePath?)
    case omniAllocate
    /// Node hub opened on its cordon / uncordon confirmation (from a row's menu).
    case nodeCordon(NodeRef)
    /// Node tabs opened on a tab (a hub row, a share link that names a tab).
    case nodeTab(NodeRef, tab: NodeTabsView.Tab)
    /// Every node of a large cluster (see isDenseCluster), as the overview loaded them; filter preselects one.
    /// On an iPad, every cluster's, beside the selected node's hub (a link to a node selects it).
    case nodes(filter: NodeFilter?, nodes: [NodeOverview], selected: NodeRef? = nil)
    /// Every node of a large cluster added from a kubeconfig, as its home loaded them; filter preselects one,
    /// query fills the search (a node or disk alert names its node).
    case kubeNodes(filter: NodeFilter?, nodes: [KubeNodeInfo], query: String = "")
    case logs(node: String, hostname: String, service: String?)
    /// A node's packet capture; the hub pushes its own, this one is the screenshot walk's.
    case capture(node: String, hostname: String)
    /// Log of one Kubernetes container (from the Pods tab).
    case containerLogs(node: String, hostname: String, container: LogContainer)
    case insights
    /// Free room per node and N+1 (os:admin), from the Talos overview; the Kubernetes home and
    /// the checkup open their own.
    case capacity
    /// PromQL panels from the cluster's Prometheus, Mimir, Thanos or VictoriaMetrics.
    case metrics
    case supportBundle
    /// The operators the cluster runs that Ichor does not show yet, to request (os:admin).
    case integrations
    /// The bundled release history.
    case changelog
    /// The bundled third-party licenses.
    case licenses
    /// The projects the app integrates with, and which ones the cluster runs.
    case supportedIntegrations
    case etcd
    /// The guided replacement of a failed etcd member; node: its address as last seen.
    case replaceControlPlane(memberId: String, node: String, hostname: String)
    case kubespan
    /// The cluster's Talos virtual machines (a Talos VM alert).
    case talosVMs
    /// Kubernetes Deployments, StatefulSets and DaemonSets (os:admin).
    case workloads
    /// The Kubernetes screen on a tab, showing one workload, pod or CronJob (a share link).
    case kubernetes(KubeFocus)
    /// The Kubernetes screen on its network test (a followed test's Live Activity).
    case networkTest
    /// Longhorn, Garage and CloudNativePG health (os:admin); hints: catalog ids from the
    /// inventory, downNodes: hostnames Talos reports not ready, for the likely cause; kind: the
    /// system to open on (nil: the first); solo: that system alone, for one the Kubernetes home
    /// files in another family.
    case dataServices(hints: String, downNodes: Set<String>, kind: DataServiceKind? = nil, solo: Bool = false)
    /// The Data services screen on a CRD plugin's tab (a plugin tile); hints and downNodes as
    /// for dataServices.
    case dataServicesPlugin(hints: String, downNodes: Set<String>, plugin: String)
    /// A CRD plugin of another category than Data services, on a screen of its own (a tile of
    /// the Kubernetes home).
    case plugin(id: String)
    /// Argo CD Applications (os:admin); downNodes as for dataServices; selected: the app shown
    /// beside the list on an iPad (a link to an app).
    case argoCD(downNodes: Set<String>, selected: ArgoAppRoute? = nil)
    /// Every Argo CD sync window, freezes first (from a freeze reminder).
    case argoWindows
    /// One Argo CD Application (a share link; the list pushes its own ArgoAppRoute).
    case argoApp(namespace: String, name: String)
    /// What a sync of an Argo CD Application would change; the app pushes its own, this one is
    /// the screenshot walk's.
    case argoDiff(namespace: String, name: String)
    /// One Flux object (a share link; the list pushes its own FluxAppRoute).
    case fluxApp(kind: String, namespace: String, name: String)
    /// The directory dir (from the repository root) of an app's source, at the commit the cluster runs.
    case gitOpsSource(GitSource, dir: String, app: GitOpsAppRef)
    /// One file of an app's source, read only.
    case gitOpsFile(GitSource, path: String, app: GitOpsAppRef)
    /// Flux Kustomizations, HelmReleases and sources (os:admin); downNodes as for dataServices;
    /// selected: the object shown beside the list on an iPad (a link to one).
    case flux(downNodes: Set<String>, selected: FluxAppRoute? = nil)
    /// The cluster checkup (a share link; the Kubernetes screens push their own).
    case checkup
    /// The Alertmanager's alerts and silences (os:admin).
    case alerts
    /// Search in the log backend (os:admin), running `query` at once when set.
    case logSearch(query: String = "")
    case health
    case settings
    /// One group of Settings on its own page.
    case settingsPage(SettingsPage)
    case importConfig
    /// The imported clusters: switch, color, remove, add.
    case clusters
    case debugShell(node: String, hostname: String)
    /// A node's Storage screen: volumes, mounts and disks' health (a share link, a storage alert).
    case storage(node: String, hostname: String)
    /// A node's Hardware screen: sensors, CPUs and PCI devices (a share link, a temperature alert).
    case hardware(node: String, hostname: String)
    /// A node's Network screen: links, neighbours and BGP sessions (a share link, a BGP alert).
    case network(node: String, hostname: String)
    /// The drain of a node (the maintenance screen, drain only); on a cluster without Talos,
    /// node and hostname are its Kubernetes name.
    case drain(node: String, hostname: String)
    /// A node's upgrade, maintenance or machine config screen, where its followed run shows
    /// (a run's Live Activity).
    case upgrade(node: String, hostname: String)
    case maintenance(node: String, hostname: String)
    case machineConfig(node: String, hostname: String)
    /// The Kubernetes pods on a Talos node (its Kubernetes name is asked of Talos).
    case nodeKubePods(node: String, hostname: String)
    /// The pods on a node of a cluster without Talos, by its Kubernetes name.
    case kubeNodePods(node: String)
    /// A root shell on a node of a cluster without Talos, by its Kubernetes name.
    case kubeNodeDebug(node: String)
    /// A node's taints and labels; on a cluster without Talos, node and hostname are its
    /// Kubernetes name.
    case nodeMeta(node: String, hostname: String)
    /// Events timeline for one node, or all of them (node nil); hostnames by address.
    case events(node: String?, hostnames: [String: String])
    /// The apps running in the cluster; hostnames by address, for the nodes pods run on;
    /// filter: the chip it opens on.
    case apps(hostnames: [String: String], filter: AppFilter = .all)
    /// Issue a talosconfig (os:admin): renew this device's certificate, or one for another device.
    case issueConfig(renew: Bool)
    case rotateCA
    /// AI diagnosis (optional, see AISettings); note: what the opening screen already knows.
    case diagnosis(note: String)
    /// The action audit log; cluster: a context name, "" for every cluster.
    case activity(cluster: String)
    /// The redacted diagnostics log and MetricKit's crash reports, exported as a zip.
    case diagnostics
    /// Every cluster's nodes, pods, workloads and GitOps apps, as last seen.
    case search
    /// Every cluster's last background check, worst first ("All clusters").
    case fleet
    /// The cluster's runbooks (docs/runbooks.md), one runbook's plan, and its run.
    case runbooks
    /// The images and charts with a newer version (the cluster menu's "Updates…").
    case updates
    case runbookPlan(id: String)
    case runbookRun(id: String)
}
