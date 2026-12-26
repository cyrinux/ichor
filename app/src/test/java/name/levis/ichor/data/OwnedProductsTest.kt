package name.levis.ichor.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnedProductsTest {
    private val prefs = MemoryPrefs()

    private fun owned() = OwnedProducts(prefs)

    private fun bought(vararg ids: String) = HeldPurchase(ids.toList(), purchased = true)

    private fun pending(vararg ids: String) = HeldPurchase(ids.toList(), purchased = false)

    @Test
    fun startsEmpty() {
        assertEquals(emptySet<String>(), owned().owned.value)
    }

    @Test
    fun whatPlayReturnsIsOwnedAndRemembered() {
        val store = owned()
        store.playAnswered(listOf(bought(PRO_LIFETIME_ID), bought(CLUSTER_PACK_A_ID)))
        assertEquals(setOf(PRO_LIFETIME_ID, CLUSTER_PACK_A_ID), store.owned.value)
        assertEquals(setOf(PRO_LIFETIME_ID, CLUSTER_PACK_A_ID), owned().owned.value)
    }

    @Test
    fun aRefundClearsIt() {
        val store = owned()
        store.playAnswered(listOf(bought(PRO_LIFETIME_ID)))
        store.playAnswered(emptyList())
        assertEquals(emptySet<String>(), store.owned.value)
        assertEquals(emptySet<String>(), owned().owned.value)
    }

    @Test
    fun offlineKeepsTheLastAnswer() {
        owned().playAnswered(listOf(bought(PRO_LIFETIME_ID)))
        val store = owned()
        store.playUnreachable()
        assertTrue(PRO_LIFETIME_ID in store.owned.value)
    }

    @Test
    fun aPendingPurchaseIsNotOwnedYet() {
        val store = owned()
        store.playAnswered(listOf(pending(PRO_LIFETIME_ID), bought(CLUSTER_PACK_B_ID)))
        assertEquals(setOf(CLUSTER_PACK_B_ID), store.owned.value)
    }

    @Test
    fun consumablesAndTheSubscriptionAreNeverOwnedProducts() {
        val store = owned()
        store.playAnswered(listOf(bought("tip_5"), bought("fund_alpha_2"), bought(PLUS_PRODUCT_ID)))
        assertEquals(emptySet<String>(), store.owned.value)
    }

    @Test
    fun aNewPurchaseIsAddedToWhatIsOwned() {
        val store = owned()
        store.playAnswered(listOf(bought(CLUSTER_PACK_A_ID)))
        store.delivered(bought(CLUSTER_PACK_B_ID))
        store.delivered(pending(CLUSTER_PACK_C_ID))
        assertEquals(setOf(CLUSTER_PACK_A_ID, CLUSTER_PACK_B_ID), owned().owned.value)
        assertFalse(CLUSTER_PACK_C_ID in store.owned.value)
    }
}
