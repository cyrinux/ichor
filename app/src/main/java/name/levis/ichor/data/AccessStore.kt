package name.levis.ichor.data

import android.app.Activity
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The non-consumable products ([NON_CONSUMABLE_IDS]: the lifetime unlock and the cluster
 * packs), sold with Google Play Billing in the Play build and never in the open-source builds,
 * see `createAccessStore`. What the user owns is read from [owned].
 */
interface AccessStore {
    /** Prices of the products on sale; one missing from [StoreState.Ready.prices] is not on sale. */
    val state: StateFlow<StoreState>

    /** The products the user holds, as [OwnedProducts] remembers them. */
    val owned: StateFlow<Set<String>>

    /** The outcome of the last purchase until [dismiss]; a cancelled flow leaves it null. */
    val result: StateFlow<PurchaseResult?>

    /**
     * Asks Play what the user holds (a refund removes it) and what is on sale, and acknowledges
     * new purchases. Called on every resume: Play refunds one left unacknowledged for 3 days.
     */
    suspend fun refresh()

    fun buy(activity: Activity, productId: String)

    fun dismiss()
}

/** Where Play's purchase listener hands a purchase. */
enum class PurchaseRoute { PLUS, ACCESS, FUNDING }

/** The store a purchase of [products] belongs to: never the funding store for one kept for good. */
fun purchaseRoute(products: List<String>): PurchaseRoute = when {
    PLUS_PRODUCT_ID in products -> PurchaseRoute.PLUS
    products.any { it in NON_CONSUMABLE_IDS } -> PurchaseRoute.ACCESS
    else -> PurchaseRoute.FUNDING
}

/**
 * Whether the funding store may consume [productId]: only tips and feature funding. An allow-list,
 * so a product added later is never consumed (and lost to the user) by mistake.
 */
fun isConsumable(productId: String): Boolean = productId.startsWith("tip_") || productId.startsWith("fund_")

/** A purchase as Play lists it: [purchased] false while a slow payment is pending. */
data class HeldPurchase(val products: List<String>, val purchased: Boolean)

/**
 * The last answer Play gave about the non-consumables. Unlike the subscription
 * ([PlusEntitlement]) it has no grace period: a one-time purchase does not lapse, so the cache
 * holds while Play cannot be asked, and only Play's next answer (a refund) removes a product.
 */
class OwnedProducts(private val prefs: SharedPreferences) {
    private val _owned = MutableStateFlow(prefs.getStringSet(KEY_OWNED, null).orEmpty().toSet())
    val owned: StateFlow<Set<String>> = _owned.asStateFlow()

    /** Play answered with every purchase the user holds: it replaces what was remembered. */
    fun playAnswered(purchases: List<HeldPurchase>) {
        save(ownedIn(purchases))
    }

    /** A purchase from the flow the user just went through: added to what is owned. */
    fun delivered(purchase: HeldPurchase) {
        save(_owned.value + ownedIn(listOf(purchase)))
    }

    /** Play could not be asked: what it last said holds. */
    fun playUnreachable() {
        _owned.value = prefs.getStringSet(KEY_OWNED, null).orEmpty().toSet()
    }

    private fun save(ids: Set<String>) {
        prefs.edit().putStringSet(KEY_OWNED, ids).apply()
        _owned.value = ids
    }

    private fun ownedIn(purchases: List<HeldPurchase>): Set<String> =
        purchases.filter { it.purchased }.flatMap { it.products }.filter { it in NON_CONSUMABLE_IDS }.toSet()

    companion object {
        const val FILE = "ichor-access"
        private const val KEY_OWNED = "owned"
    }
}
