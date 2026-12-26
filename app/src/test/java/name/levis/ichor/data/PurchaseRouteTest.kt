package name.levis.ichor.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PurchaseRouteTest {
    @Test
    fun theSubscriptionGoesToPlus() {
        assertEquals(PurchaseRoute.PLUS, purchaseRoute(listOf(PLUS_PRODUCT_ID)))
    }

    @Test
    fun nonConsumablesGoToAccess() {
        NON_CONSUMABLE_IDS.forEach { assertEquals(PurchaseRoute.ACCESS, purchaseRoute(listOf(it))) }
    }

    @Test
    fun tipsFundingAndUnknownIdsGoToFunding() {
        listOf("tip_2", "fund_alpha_5", "something_else").forEach { assertEquals(PurchaseRoute.FUNDING, purchaseRoute(listOf(it))) }
    }

    @Test
    fun onlyTipsAndFundingAreEverConsumed() {
        assertTrue(isConsumable("tip_10"))
        assertTrue(isConsumable("fund_beta_2"))
        (NON_CONSUMABLE_IDS + PLUS_PRODUCT_ID + "something_else").forEach { assertFalse(it, isConsumable(it)) }
    }

    @Test
    fun theNonConsumablesAreTheLifetimeUnlockAndThreePacks() {
        assertEquals(setOf("pro_lifetime", "clusters_3_a", "clusters_3_b", "clusters_3_c"), NON_CONSUMABLE_IDS)
    }
}
