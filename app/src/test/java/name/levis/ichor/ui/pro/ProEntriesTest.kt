package name.levis.ichor.ui.pro

import name.levis.ichor.data.Access
import name.levis.ichor.data.ProFeature
import name.levis.ichor.model.AllowanceSlots
import name.levis.ichor.model.KubeHomeAction
import name.levis.ichor.model.OverviewAction
import name.levis.ichor.ui.nav.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProEntriesTest {
    private val free = Access(pro = false, extraClusters = 0)
    private val pro = Access(pro = true, extraClusters = 0)

    @Test
    fun proIsOfferedOnlyBehindThePaywallUntilPro() {
        assertTrue(offersPro(paywall = true, access = free))
        assertFalse(offersPro(paywall = true, access = pro))
        assertFalse(offersPro(paywall = false, access = free))
        assertFalse(offersPro(paywall = false, access = Access.UNLIMITED))
    }

    @Test
    fun standingSaysFreeProOrEarlyBuyer() {
        assertEquals(ProStanding.FREE, proStanding(free, earlyBuyer = false))
        assertEquals(ProStanding.PRO, proStanding(pro, earlyBuyer = false))
        assertEquals(ProStanding.EARLY_BUYER, proStanding(pro, earlyBuyer = true))
        // A pack buyer is still free: packs add clusters, not Pro.
        assertEquals(ProStanding.FREE, proStanding(Access(pro = false, extraClusters = 3), earlyBuyer = false))
    }

    @Test
    fun theHintShowsAtOrNearTheAllowance() {
        assertTrue(allowanceHintShown(AllowanceSlots(used = 1, allowed = 2), free, locked = 0))
        assertTrue(allowanceHintShown(AllowanceSlots(used = 2, allowed = 2), free, locked = 0))
        assertTrue(allowanceHintShown(AllowanceSlots(used = 4, allowed = 5), free, locked = 0))
    }

    @Test
    fun theHintStaysAwayWithRoomLeftOrNothingCounted() {
        assertFalse(allowanceHintShown(AllowanceSlots(used = 2, allowed = 5), free, locked = 0))
        // Only the demo: nothing counts yet.
        assertFalse(allowanceHintShown(AllowanceSlots(used = 0, allowed = 2), free, locked = 0))
    }

    @Test
    fun aLockedClusterAlwaysShowsTheHint() {
        // Two Talos clusters: one slot left on paper (the Kubernetes one), yet one is locked.
        assertTrue(allowanceHintShown(AllowanceSlots(used = 2, allowed = 5), free, locked = 1))
    }

    @Test
    fun proNeverSeesTheHint() {
        assertFalse(allowanceHintShown(AllowanceSlots(used = 9, allowed = 2), pro, locked = 7))
        assertFalse(allowanceHintShown(AllowanceSlots(used = 9, allowed = Int.MAX_VALUE), Access.UNLIMITED, locked = 0))
    }

    @Test
    fun onlySearchIsAProActionInTheBars() {
        assertEquals(ProFeature.FLEET, OverviewAction.SEARCH.proFeature())
        assertEquals(ProFeature.FLEET, KubeHomeAction.SEARCH.proFeature())
        OverviewAction.entries.filter { it != OverviewAction.SEARCH }.forEach { assertNull(it.name, it.proFeature()) }
        KubeHomeAction.entries.filter { it != KubeHomeAction.SEARCH }.forEach { assertNull(it.name, it.proFeature()) }
    }

    @Test
    fun theAnchorRoundTripsThroughTheRoute() {
        assertEquals("pro?section=", Routes.pro())
        assertEquals("pro?section=packs", Routes.pro(ProAnchor.PACKS))
        assertEquals(ProAnchor.PACKS, ProAnchor.of("packs"))
        assertNull(ProAnchor.of(""))
        assertNull(ProAnchor.of(null))
        assertNull(ProAnchor.of("unknown"))
    }
}
