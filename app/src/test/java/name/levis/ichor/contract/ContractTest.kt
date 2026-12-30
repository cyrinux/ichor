package name.levis.ichor.contract

import java.io.File
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import name.levis.ichor.data.TalosJson
import name.levis.ichor.model.AmAlerts
import name.levis.ichor.model.ArgoStatus
import name.levis.ichor.model.CheckupReport
import name.levis.ichor.model.OVHImageCost
import name.levis.ichor.model.OVHImageResult
import name.levis.ichor.model.ScalewayCheck
import name.levis.ichor.model.ScalewayImageCost
import name.levis.ichor.model.ScalewayImageResult
import name.levis.ichor.model.ScalewayNetwork
import name.levis.ichor.model.ScalewayOptions
import name.levis.ichor.model.defaultSecurityGroup
import name.levis.ichor.model.hasClusterImage
import name.levis.ichor.model.hourlyPrice
import name.levis.ichor.model.imagesTalosFirst
import name.levis.ichor.model.NodeDirListing
import name.levis.ichor.model.NodeFileText
import name.levis.ichor.model.ClusterOverview
import name.levis.ichor.model.ClusterTopology
import name.levis.ichor.model.ClusterUpdates
import name.levis.ichor.model.DiagEntry
import name.levis.ichor.model.FleetSummary
import name.levis.ichor.model.PluginIndex
import name.levis.ichor.model.FleetTone
import name.levis.ichor.model.UpdateProposalPlan
import name.levis.ichor.model.updateSections
import name.levis.ichor.model.DiffChange
import name.levis.ichor.model.FluxDiff
import name.levis.ichor.model.FluxStatus
import name.levis.ichor.model.HelmReleaseDetail
import name.levis.ichor.model.HelmReleaseList
import name.levis.ichor.model.HelmRollbackFollowProgress
import name.levis.ichor.model.HelmRollbackPhase
import name.levis.ichor.model.HelmRollbackPlan
import name.levis.ichor.model.canRun
import name.levis.ichor.model.Inventory
import name.levis.ichor.model.ImageReport
import name.levis.ichor.model.KubeCronJobList
import name.levis.ichor.model.KubeNodesOverview
import name.levis.ichor.model.KubePodPage
import name.levis.ichor.model.KubeSpanMeshHealth
import name.levis.ichor.model.ContainerSample
import name.levis.ichor.model.SYSTEM_CONTAINERS
import name.levis.ichor.model.TALOS_CONTAINERS
import name.levis.ichor.model.TalosContainersHealth
import name.levis.ichor.monitor.DATA_WARNING
import name.levis.ichor.monitor.talosContainerSeverity
import name.levis.ichor.model.KubeSpanOverview
import name.levis.ichor.model.KubeTopPods
import name.levis.ichor.model.KubeWorkloadList
import name.levis.ichor.model.NetMap
import name.levis.ichor.model.NodeGroupUpdate
import name.levis.ichor.model.NodeGroupsReport
import name.levis.ichor.model.EksUpgradePlan
import name.levis.ichor.model.EksUpgradeState
import name.levis.ichor.model.state
import name.levis.ichor.model.LogEntry
import name.levis.ichor.model.OnCallIncidents
import name.levis.ichor.model.PodActionId
import name.levis.ichor.model.PodActionList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The facade contract (CYR-440): each golden fixture Go writes (go/ichorgo/testdata/contract,
 * `just contract-update`) is decoded as the app decodes it, then every key Go wrote must be one
 * the model reads. A renamed Go json tag shows up here as an unread key, instead of a silent
 * default in the app. [Row.ignored] lists the keys the app does not read on purpose.
 */
class ContractTest {
    private class Row<T>(val serializer: KSerializer<T>, val ignored: Set<String> = emptySet(), val check: (T) -> Unit = {})

    private val rows: Map<String, Row<*>> = mapOf(
        "cluster-overview" to Row(ClusterOverview.serializer()) { assertEquals("demo", it.context); assertTrue(it.nodes.isNotEmpty()) },
        "kube-pods" to Row(KubePodPage.serializer()) { assertTrue(it.pods.first().name.isNotEmpty()) },
        "kube-workloads" to Row(KubeWorkloadList.serializer()) { assertTrue(it.workloads.first().name.isNotEmpty()) },
        "kube-cronjobs" to Row(KubeCronJobList.serializer()) { assertTrue(it.cronJobs.first().name.isNotEmpty()) },
        "kube-nodes" to Row(KubeNodesOverview.serializer()) { assertTrue(it.nodes.isNotEmpty()) },
        "kube-nodegroups" to Row(NodeGroupsReport.serializer()) {
            assertEquals(listOf("gpu", "system"), it.groups.map { g -> g.name })
            assertTrue(it.groups[0].atMax)
            assertEquals("AsgInstanceLaunchFailures", it.groups[0].issues.first().code)
            assertEquals("1.34", it.clusterVersion)
            assertEquals(listOf(true, false), it.groups.map { g -> g.behind })
        },
        "eks-upgrade-plan" to Row(EksUpgradePlan.serializer()) {
            assertEquals("1.35", it.next)
            assertTrue(it.nextKnown)
            assertEquals(listOf("gpu"), it.groupsBehind)
            assertEquals(null, it.updating)
            assertFalse(it.canUpgrade)
        },
        "eks-upgrade-plan-running" to Row(EksUpgradePlan.serializer()) {
            assertEquals("c-run", it.updating?.id)
            assertEquals(EksUpgradeState.RUNNING, it.state(null))
        },
        "kube-nodegroup-update" to Row(NodeGroupUpdate.serializer()) {
            assertEquals("Failed", it.status)
            assertEquals("Could not launch On-Demand Instances", it.failure)
            assertEquals(listOf("eks-system-asg"), it.errors.first().resourceIds)
        },
        "node-files" to Row(NodeDirListing.serializer()) {
            assertEquals(listOf("dir", "file", "link"), it.entries.map { e -> e.type })
            assertEquals("/var/log/pods", it.entries.last().target)
        },
        "node-file-read" to Row(NodeFileText.serializer()) { assertTrue(it.redacted && !it.binary && it.text.contains("<redacted>")) },
        "kube-top-pod" to Row(KubeTopPods.serializer()) { assertEquals(2, it.pods.single().containers.size) },
        "pod-actions" to Row(PodActionList.serializer()) {
            assertEquals(listOf(PodActionId.SHELL, PodActionId.OPEN_OWNER, PodActionId.DELETE), it.actions.map { a -> a.action })
            assertTrue(it.action(PodActionId.SHELL)?.denied?.denied == true)
            assertEquals("Deployment", it.action(PodActionId.OPEN_OWNER)?.target?.kind)
            assertEquals("terminating", it.action(PodActionId.DELETE)?.why)
            assertEquals(14, it.pod?.restarts)
        },
        "argocd" to Row(ArgoStatus.serializer()) { assertTrue(it.installed && it.apps.isNotEmpty()) },
        "flux" to Row(FluxStatus.serializer()) { assertTrue(it.installed) },
        "alerts" to Row(AmAlerts.serializer()) { assertTrue(it.groups.isNotEmpty()) },
        "oncall-incidents" to Row(OnCallIncidents.serializer()) { assertEquals("PDEMO01", it.incidentOf("a1c3e5f7a9b1c3d5")?.id) },
        "checkup" to Row(CheckupReport.serializer()),
        "inventory" to Row(Inventory.serializer()),
        "image-report" to Row(ImageReport.serializer()) { assertEquals(2, it.summary.unpinned); assertEquals("quay.io/cilium/cilium", it.multiTag[0].repository) },
        "kubespan" to Row(KubeSpanOverview.serializer()) { assertTrue(it.nodes.isNotEmpty()) },
        "topology" to Row(ClusterTopology.serializer()),
        "netmap" to Row(NetMap.serializer()) { assertEquals("Node", it.problem?.kind); assertTrue(it.edges.isNotEmpty()) },
        "kubespan-mesh" to Row(KubeSpanMeshHealth.serializer()) { assertEquals(it.broken, it.issues.size) },
        "talos-containers" to Row(ContainerSample.serializer()) {
            assertEquals(listOf(SYSTEM_CONTAINERS, TALOS_CONTAINERS, TALOS_CONTAINERS), it.containers.map { c -> c.namespace })
            assertEquals(12L, it.containers[2].restartCount)
            assertTrue(it.containers[2].lastLog.isNotEmpty())
        },
        "talos-containers-health" to Row(TalosContainersHealth.serializer()) {
            assertEquals(listOf("192.0.2.21"), it.unread)
            assertEquals(DATA_WARNING, talosContainerSeverity(it.issues.values.single()))
        },
        "cluster-updates" to Row(ClusterUpdates.serializer()) { assertTrue(updateSections(it).images.isNotEmpty()) },
        "update-proposal-plan" to Row(UpdateProposalPlan.serializer()) { assertEquals(2, it.files[0].changes.size) },
        "diag-entries" to Row(ListSerializer(DiagEntry.serializer())) { assertEquals("ClusterOverview", it[0].attrs.getValue("fn").content) },
        "fleet-summary" to Row(FleetSummary.serializer()) { assertEquals(FleetTone.BAD, it.worst); assertEquals("nodes", it.clusters[0].topFinding?.track) },
        "log-entry" to Row(LogEntry.serializer()) {
            assertEquals("upstream timeout", it.msg)
            assertEquals("#ff8700", it.spans[0].fgRgb)
            assertTrue(it.spans[0].b && it.spans[2].i && it.spans[2].u)
            assertEquals(6, it.spans[2].fg)
        },
        "plugin-index" to Row(PluginIndex.serializer()) { assertEquals(true, it.plugins[0].installed); assertEquals("kube-green", it.plugins[0].iconApp.icon) },
        "flux-diff" to Row(FluxDiff.serializer()) { assertEquals(DiffChange.CHANGED, it.resources[0].change); assertEquals("3", it.resources[0].liveChanges[0].live) },
        "argocd-diff" to Row(FluxDiff.serializer()) { assertEquals("Application", it.kind); assertEquals("spec.replicas", it.resources[0].liveChanges[0].label) },
        "helm-releases" to Row(HelmReleaseList.serializer()) { assertEquals("cert-manager", it.releases[0].name); assertEquals("v1.18.2", it.releases[0].appVersion) },
        "helm-release" to Row(HelmReleaseDetail.serializer()) { assertEquals("ingress-nginx", it.name); assertEquals("Upgrade complete", it.history[0].description) },
        // The sheet names the release by its Secrets' namespace; where its objects go shows on each change.
        "helm-rollback-plan" to Row(HelmRollbackPlan.serializer(), ignored = setOf("releaseNamespace")) {
            assertEquals("flux-system/ingress-nginx", it.fluxOwner)
            assertTrue(it.force && !it.canRun)
        },
        "helm-rollback-progress" to Row(HelmRollbackFollowProgress.serializer()) { assertEquals(HelmRollbackPhase.RUNNING, it.phase); assertEquals(2, it.total) },
        "scaleway-options" to Row(ScalewayOptions.serializer()) {
            assertTrue(it.images.first().talos)
            assertEquals("demo-sg", it.defaultSecurityGroup?.id)
            assertTrue(it.types.any { t -> t.blockOnly })
            assertEquals("demo-talos", it.imagesTalosFirst.first { i -> i.matches(it) }.id)
            assertTrue(it.hasClusterImage("amd64"))
        },
        "scaleway-test" to Row(ScalewayCheck.serializer()) { assertTrue(it.canCreate && it.checked) },
        "scaleway-image-estimate" to Row(ScalewayImageCost.serializer()) { assertEquals("DEV1-S", it.type); assertEquals(10, it.snapshotGB) },
        "scaleway-image-result" to Row(ScalewayImageResult.serializer()) { assertEquals("amd64", it.arch); assertEquals(10, it.sizeGB) },
        "ovh-image-estimate" to Row(OVHImageCost.serializer()) { assertEquals("d2-2", it.flavor); assertEquals("0.0099 EUR", it.hourlyPrice) },
        "ovh-image-result" to Row(OVHImageResult.serializer()) { assertEquals("GRA11", it.region); assertEquals(2.5, it.sizeGB, 0.0) },
        "scaleway-network" to Row(ScalewayNetwork.serializer()) {
            assertTrue(it.created)
            assertTrue(it.rules[0].isMember && it.rules[1].isPhone(it.phoneIp))
        },
    )

    /** Every default written out, so the re-encoded object names every key the model reads. */
    private val everyKey = Json(TalosJson) { encodeDefaults = true; explicitNulls = true }

    private val dir: File = listOf("../go/ichorgo/testdata/contract", "go/ichorgo/testdata/contract").map(::File).first { it.isDirectory }

    @Test
    fun everyFixtureHasARow() {
        val fixtures = dir.listFiles { f -> f.extension == "json" }.orEmpty().map { it.nameWithoutExtension }.toSet()
        assertEquals("fixtures without a row here (or rows without a fixture)", fixtures, rows.keys)
    }

    @Test
    fun everyKeyGoWritesIsOneTheModelReads() {
        val problems = rows.flatMap { (name, row) -> unread(name, row) }
        assertTrue("keys Go writes that the Kotlin models do not read:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    private fun <T> unread(name: String, row: Row<T>): List<String> {
        val text = File(dir, "$name.json").readText()
        val value = TalosJson.decodeFromString(row.serializer, text)
        row.check(value)
        val fixture = TalosJson.parseToJsonElement(text)
        val model = everyKey.encodeToJsonElement(row.serializer, value)
        return missing(fixture, model, "").filter { path -> row.ignored.none { path == it || path.startsWith("$it.") } }.map { "$name: $it" }
    }

    /** The paths of [fixture]'s keys that [model] lacks (arrays: their first item). */
    private fun missing(fixture: JsonElement, model: JsonElement?, path: String): List<String> = when (fixture) {
        is JsonObject -> fixture.flatMap { (key, child) ->
            val at = if (path.isEmpty()) key else "$path.$key"
            val modelObject = model as? JsonObject
            if (modelObject == null || key !in modelObject) listOf(at) else missing(child, modelObject[key], at)
        }
        is JsonArray -> fixture.firstOrNull()?.let { first -> missing(first, (model as? JsonArray)?.firstOrNull(), "$path[]") }.orEmpty()
        else -> emptyList()
    }
}
