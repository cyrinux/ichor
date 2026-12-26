package name.levis.ichor.ui.pro

import name.levis.ichor.data.Access
import name.levis.ichor.data.ProFeature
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
        )
        expected.forEach { (route, feature) -> assertEquals(route, feature, proFeatureOf(route)) }
    }

    @Test
    fun theEverydayScreensStayFree() {
        listOf(
            Routes.OVERVIEW, Routes.IMPORT, Routes.DEMO, Routes.DEMO_KUBE, Routes.NEW_CLUSTER, Routes.UPGRADE,
            Routes.LOG_SEARCH, Routes.REPO_FILE, Routes.REPO_SOURCE, Routes.GITOPS_FILE, Routes.SETTINGS,
            Routes.PRO, Routes.PLUS, Routes.FUNDING,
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
}
