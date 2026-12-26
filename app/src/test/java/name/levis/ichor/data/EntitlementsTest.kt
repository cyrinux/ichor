package name.levis.ichor.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EntitlementsTest {
    private val packs = listOf(CLUSTER_PACK_A_ID, CLUSTER_PACK_B_ID, CLUSTER_PACK_C_ID)

    /** Every subset of the products the paywall build sells, plus an unrelated id. */
    private val ownedSets: List<Set<String>> = run {
        val ids = listOf(PRO_LIFETIME_ID) + packs + "tip_2"
        (0 until (1 shl ids.size)).map { mask -> ids.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.toSet() }
    }

    @Test
    fun withoutThePaywallEverythingIsUnlimitedWhateverTheInputs() {
        for (legacy in listOf(false, true)) for (plus in listOf(false, true)) for (owned in ownedSets) {
            assertSame(Access.UNLIMITED, accessOf(paywall = false, legacy = legacy, plus = plus, owned = owned))
        }
    }

    @Test
    fun withThePaywallProComesFromLegacyPlusOrLifetime() {
        for (legacy in listOf(false, true)) for (plus in listOf(false, true)) for (owned in ownedSets) {
            val access = accessOf(paywall = true, legacy = legacy, plus = plus, owned = owned)
            assertEquals(legacy || plus || PRO_LIFETIME_ID in owned, access.pro)
            assertEquals(CLUSTERS_PER_PACK * packs.count { it in owned }, access.extraClusters)
        }
    }

    @Test
    fun aFreeUserHasNothingExtra() {
        assertEquals(Access(pro = false, extraClusters = 0), accessOf(paywall = true, legacy = false, plus = false, owned = emptySet()))
    }

    @Test
    fun eachPackAddsThreeClusters() {
        assertEquals(3, accessOf(true, false, false, setOf(CLUSTER_PACK_B_ID)).extraClusters)
        assertEquals(9, accessOf(true, false, false, packs.toSet()).extraClusters)
    }

    @Test
    fun withoutThePaywallTheStoresAreNeverRead() {
        val entitlements = Entitlements(
            paywall = false,
            legacy = { error("legacy read") },
            plus = { error("plus read") },
            owned = { error("owned read") },
        )
        assertSame(Access.UNLIMITED, entitlements.access.value)
        ProFeature.entries.forEach { assertTrue(entitlements.allows(it)) }
    }

    @Test
    fun withThePaywallAccessFollowsTheStores() = runTest {
        val plus = MutableStateFlow(false)
        val owned = MutableStateFlow(emptySet<String>())
        val entitlements = Entitlements(paywall = true, legacy = { false }, plus = { plus }, owned = { owned }, scope = backgroundScope)
        assertFalse(entitlements.allows(ProFeature.FLEET))

        owned.value = setOf(CLUSTER_PACK_A_ID)
        runCurrent()
        assertEquals(Access(pro = false, extraClusters = 3), entitlements.access.value)

        plus.value = true
        runCurrent()
        assertTrue(entitlements.allows(ProFeature.FLEET))

        plus.value = false
        owned.value = setOf(PRO_LIFETIME_ID)
        runCurrent()
        assertEquals(Access(pro = true, extraClusters = 0), entitlements.access.value)

        // A refund removes the product from the owned set: the access goes with it.
        owned.value = emptySet()
        runCurrent()
        assertFalse(entitlements.access.value.pro)
    }

    @Test
    fun withThePaywallTheFirstValueIsReadAtOnce() = runTest {
        val entitlements = Entitlements(
            paywall = true,
            legacy = { false },
            plus = { MutableStateFlow(false) },
            owned = { MutableStateFlow(setOf(PRO_LIFETIME_ID)) },
            scope = backgroundScope,
        )
        assertTrue(entitlements.access.value.pro)
    }

    @Test
    fun anEarlyBuyerIsProWithoutBuyingAnything() = runTest {
        val entitlements = Entitlements(
            paywall = true,
            legacy = { true },
            plus = { MutableStateFlow(false) },
            owned = { MutableStateFlow(emptySet()) },
            scope = backgroundScope,
        )
        ProFeature.entries.forEach { assertTrue(entitlements.allows(it)) }
    }

    @Test
    fun theTodaysPlusPerksAreStillListed() {
        val listed = ProFeature.entries.filter { it.title != null }
        assertEquals(listOf(ProFeature.ALTERNATE_ICONS, ProFeature.WATCH_ACKNOWLEDGE), listed)
    }
}
