package name.levis.ichor.model

import name.levis.ichor.model.ClusterMenuItem.ADD_NODE
import name.levis.ichor.model.ClusterMenuItem.ADD_TO_HOME
import name.levis.ichor.model.ClusterMenuItem.EXPORT_KUBECONFIG
import name.levis.ichor.model.ClusterMenuItem.FLEET
import name.levis.ichor.model.ClusterMenuItem.INCIDENT_SUMMARY
import name.levis.ichor.model.ClusterMenuItem.ISSUE_CONFIG
import name.levis.ichor.model.ClusterMenuItem.MANAGE
import name.levis.ichor.model.ClusterMenuItem.ROTATE_CA
import name.levis.ichor.model.ClusterMenuItem.RUNBOOKS
import name.levis.ichor.model.ClusterMenuItem.SHARE_LINK
import name.levis.ichor.model.ClusterMenuItem.SWITCH
import name.levis.ichor.model.ClusterMenuItem.UPGRADE_CLUSTER
import name.levis.ichor.model.ClusterMenuItem.UPDATES
import name.levis.ichor.model.ClusterMenuItem.UPGRADE_KUBERNETES
import org.junit.Assert.assertEquals
import org.junit.Test

class ClusterMenuItemsTest {

    private val share = listOf(INCIDENT_SUMMARY, SHARE_LINK, ADD_TO_HOME)

    @Test
    fun talosAdminGetsEveryGroupInOrder() {
        val admin = ContextSummary(name = "admin@lab", roles = listOf("os:admin"))
        assertEquals(
            listOf(
                listOf(SWITCH, FLEET, MANAGE),
                listOf(UPGRADE_CLUSTER, UPGRADE_KUBERNETES, ADD_NODE, ROTATE_CA, UPDATES, RUNBOOKS),
                listOf(ISSUE_CONFIG, EXPORT_KUBECONFIG),
                share,
            ),
            clusterMenuGroups(admin, canSwitch = true),
        )
    }

    @Test
    fun talosOperatorHasNoCredentialEntries() {
        val operator = ContextSummary(name = "operator@lab", roles = listOf("os:operator"))
        val groups = clusterMenuGroups(operator, canSwitch = false)
        assertEquals(3, groups.size)
        assertEquals(emptyList<ClusterMenuItem>(), groups.flatten().filter { it in setOf(ROTATE_CA, ISSUE_CONFIG, EXPORT_KUBECONFIG) })
    }

    @Test
    fun talosReaderCannotUpgradeNorIssue() {
        val reader = ContextSummary(name = "reader@lab", roles = listOf("os:reader"))
        val groups = clusterMenuGroups(reader, canSwitch = true)
        assertEquals(listOf(ADD_NODE, UPDATES, RUNBOOKS), groups[1])
        assertEquals(share, groups[2])
        assertEquals(3, groups.size)
    }

    @Test
    fun omniUpgradesAddsANodeAndExportsTheKubeconfig() {
        val omni = ContextSummary(name = "omni-lab", omni = true)
        assertEquals(
            listOf(
                listOf(MANAGE),
                listOf(UPGRADE_CLUSTER, UPGRADE_KUBERNETES, ADD_NODE, UPDATES, RUNBOOKS),
                listOf(EXPORT_KUBECONFIG),
                share,
            ),
            clusterMenuGroups(omni, canSwitch = false),
        )
    }

    @Test
    fun kubeconfigClusterOperatesWithRunbooksAndExportsItsKubeconfig() {
        val kube = ContextSummary(name = "kind-dev", kind = KIND_KUBE)
        assertEquals(
            listOf(listOf(SWITCH, FLEET, MANAGE), listOf(UPDATES, RUNBOOKS), listOf(EXPORT_KUBECONFIG), share),
            clusterMenuGroups(kube, canSwitch = true),
        )
    }

    @Test
    fun noActiveClusterHasNoIncidentSummary() {
        assertEquals(
            listOf(listOf(MANAGE), listOf(RUNBOOKS), listOf(SHARE_LINK, ADD_TO_HOME)),
            clusterMenuGroups(null, canSwitch = false),
        )
    }
}
