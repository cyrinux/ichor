package name.levis.ichor.ui.pro

import name.levis.ichor.data.Access
import name.levis.ichor.data.CLUSTER_PACK_A_ID
import name.levis.ichor.data.CLUSTER_PACK_IDS
import name.levis.ichor.data.PRO_LIFETIME_ID
import name.levis.ichor.data.PlusState
import name.levis.ichor.data.ProFeature
import name.levis.ichor.model.ContextSummary
import name.levis.ichor.ui.nav.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProRoutesTest {
    @Test
    fun theProScreensMapToTheirFeature() {
        val expected = mapOf(
            Routes.FLEET to ProFeature.FLEET,
            Routes.SEARCH to ProFeature.FLEET,
            Routes.INSIGHTS to ProFeature.FLEET,
            Routes.DIAGNOSIS to ProFeature.AI,
            Routes.RUNBOOKS to ProFeature.RUNBOOKS,
            Routes.RUNBOOK_PLAN to ProFeature.RUNBOOKS,
            Routes.RUNBOOK_RUN to ProFeature.RUNBOOKS,
            Routes.AUDIT to ProFeature.RUNBOOKS,
            Routes.REPO_EDIT to ProFeature.REPO_EDIT,
            Routes.GITOPS_EDIT to ProFeature.REPO_EDIT,
            Routes.CAPTURE to ProFeature.CAPTURE,
            Routes.CAPTURES to ProFeature.CAPTURE,
            Routes.CAPTURE_FILE to ProFeature.CAPTURE,
            Routes.TALOS_VMS to ProFeature.TALOS_VMS,
            Routes.TALOS_VM_CONSOLE to ProFeature.TALOS_VMS,
            Routes.TALOS_VM_LOGS to ProFeature.TALOS_VMS,
            Routes.DEBUG to ProFeature.ACTIONS,
            Routes.POD_SHELL to ProFeature.ACTIONS,
            Routes.KUBE_NODE_DEBUG to ProFeature.ACTIONS,
            Routes.VM_CONSOLE to ProFeature.ACTIONS,
            Routes.UPGRADE to ProFeature.ACTIONS,
            Routes.CLUSTER_UPGRADE to ProFeature.ACTIONS,
            Routes.K8S_UPGRADE to ProFeature.ACTIONS,
            Routes.MAINTENANCE to ProFeature.ACTIONS,
            Routes.JOIN_NODE_PRESET to ProFeature.ACTIONS,
            Routes.ROTATE_CA to ProFeature.ACTIONS,
        )
        expected.forEach { (route, feature) -> assertEquals(route, feature, proFeatureOf(route)) }
    }

    @Test
    fun theEverydayScreensStayFree() {
        listOf(
            Routes.OVERVIEW, Routes.IMPORT, Routes.DEMO, Routes.DEMO_KUBE, Routes.NEW_CLUSTER, Routes.MACHINE_CONFIG,
            Routes.LOG_SEARCH, Routes.REPO_FILE, Routes.REPO_SOURCE, Routes.GITOPS_FILE, Routes.SETTINGS,
            Routes.PRO, Routes.PLUS, Routes.FUNDING, Routes.LOGS,
        ).forEach { assertNull(it, proFeatureOf(it)) }
    }

    @Test
    fun onlyAProFeatureWithoutProIsLocked() {
        val free = Access(pro = false, extraClusters = 0)
        assertTrue(isLocked(ProFeature.FLEET, free))
        assertFalse(isLocked(null, free))
        assertFalse(isLocked(ProFeature.FLEET, Access.UNLIMITED))
        assertFalse(isLocked(ProFeature.FLEET, Access(pro = true, extraClusters = 0)))
    }

    @Test
    fun talosVmsLockOnARealClusterWithoutProButNotOnTheDemo() {
        val free = Access(pro = false, extraClusters = 0)
        assertTrue(isLocked(ProFeature.TALOS_VMS, free))
        assertTrue(isLocked(ProFeature.TALOS_VMS, free, demo = false))
        // The demo cluster shows the whole Talos VM feature without Pro.
        assertFalse(isLocked(ProFeature.TALOS_VMS, free, demo = true))
        assertFalse(isLocked(ProFeature.TALOS_VMS, Access(pro = true, extraClusters = 0)))
        assertFalse(isLocked(ProFeature.TALOS_VMS, Access.UNLIMITED))
    }

    @Test
    fun theFreeLogsRouteCannotShowATalosVmLog() {
        assertFalse(Routes.LOGS, "{vm}" in Routes.LOGS)
        assertTrue(Routes.TALOS_VM_LOGS.startsWith("talos-vm-logs?"))
        assertTrue("{vm}" in Routes.TALOS_VM_LOGS)
    }

    @Test
    fun aConsoleIsJudgedByItsOwnCluster() {
        val contexts = listOf(ContextSummary("lab"), ContextSummary("demo", demo = true))
        val free = Access(pro = false, extraClusters = 0)
        // A real cluster's console stays locked while the demo is active.
        assertFalse(screenIsDemo(contexts, active = "demo", screen = "lab"))
        assertTrue(isLocked(ProFeature.TALOS_VMS, free, demo = screenIsDemo(contexts, active = "demo", screen = "lab")))
        // The demo's console stays open while a real cluster is active.
        assertTrue(screenIsDemo(contexts, active = "lab", screen = "demo"))
        assertFalse(isLocked(ProFeature.TALOS_VMS, free, demo = screenIsDemo(contexts, active = "lab", screen = "demo")))
        // A route without a cluster argument keeps the active cluster.
        assertTrue(screenIsDemo(contexts, active = "demo"))
        assertTrue(screenIsDemo(contexts, active = "demo", screen = ""))
        assertFalse(screenIsDemo(contexts, active = "lab"))
        assertFalse(screenIsDemo(contexts, active = "lab", screen = "gone"))
    }

    @Test
    fun theDemoOpensOnlyTheFeaturesMarkedForIt() {
        val free = Access(pro = false, extraClusters = 0)
        assertEquals(listOf(ProFeature.TALOS_VMS), ProFeature.entries.filter { it.demoOpen })
        assertTrue(isLocked(ProFeature.CAPTURE, free, demo = true))
        assertTrue(isLocked(ProFeature.FLEET, free, demo = true))
    }

    @Test
    fun actionsLockOnlyAfterTheTrialWithoutPro() {
        // An install that never had the trial keeps shells, node operations and upgrades free.
        assertFalse(isLocked(ProFeature.ACTIONS, Access(pro = false, extraClusters = 0)))
        assertTrue(isLocked(ProFeature.FLEET, Access(pro = false, extraClusters = 0)))
        // After the trial they are part of Pro.
        assertTrue(isLocked(ProFeature.ACTIONS, Access(pro = false, extraClusters = 3, trialTier = true)))
        assertFalse(isLocked(ProFeature.ACTIONS, Access(pro = true, extraClusters = 0, trialTier = true)))
        assertFalse(isLocked(ProFeature.ACTIONS, Access(pro = true, extraClusters = 0, trialEndsAt = 1L, trialTier = true)))
        assertFalse(isLocked(ProFeature.ACTIONS, Access.UNLIMITED))
    }

    @Test
    fun plusIsOfferedOnlyToThoseWithoutPro() {
        val offered = PlusState.Offered(emptyList())
        assertTrue(showsPlus(pro = false, plus = offered))
        assertTrue(showsPlus(pro = false, plus = PlusState.Unavailable))
        assertFalse(showsPlus(pro = true, plus = offered))
        assertFalse(showsPlus(pro = true, plus = PlusState.NotOnSale))
        assertTrue(showsPlus(pro = true, plus = PlusState.Subscribed(autoRenewing = true)))
        assertTrue(showsPlus(pro = true, plus = PlusState.Pending))
    }

    @Test
    fun nothingOnSaleWhenPlaySellsNeitherLifetimeNorAMissingPack() {
        assertTrue(nothingOnSale(owned = emptySet(), onSale = emptySet()))
        assertTrue(nothingOnSale(owned = CLUSTER_PACK_IDS.toSet(), onSale = CLUSTER_PACK_IDS.toSet()))
        assertFalse(nothingOnSale(owned = emptySet(), onSale = setOf(PRO_LIFETIME_ID)))
        assertFalse(nothingOnSale(owned = setOf(CLUSTER_PACK_A_ID), onSale = CLUSTER_PACK_IDS.toSet()))
    }

    @Test
    fun theEarlyBuyerLinkMailsTheProjectContact() {
        assertEquals("mailto:ichorformobile@proton.me?subject=Ichor%20Pro%3A%20early%20buyer", EARLY_BUYER_MAILTO)
    }
}
