package name.levis.ichor.data

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** Google Play Billing: the lifetime unlock and the cluster packs, checked on the phone only (no server). */
fun createAccessStore(context: Context, owned: OwnedProducts): AccessStore = PlayAccessStore(PlayBilling.get(context), owned)

/**
 * Non-consumables: bought once and kept, so they are acknowledged, never consumed (the funding
 * store leaves them alone, see [isConsumable]).
 */
private class PlayAccessStore(private val billing: PlayBilling, private val ownedProducts: OwnedProducts) :
    AccessStore,
    PurchasesUpdatedListener {
    private val _state = MutableStateFlow<StoreState>(StoreState.Loading)
    override val state: StateFlow<StoreState> = _state.asStateFlow()
    override val owned: StateFlow<Set<String>> = ownedProducts.owned

    private val _result = MutableStateFlow<PurchaseResult?>(null)
    override val result: StateFlow<PurchaseResult?> = _result.asStateFlow()

    @Volatile
    private var details: Map<String, ProductDetails> = emptyMap()

    /** Purchase tokens being acknowledged: a resume and the purchase flow can both see one. */
    private val acknowledging = ConcurrentHashMap.newKeySet<String>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val client get() = billing.client

    init {
        billing.access = this
    }

    override suspend fun refresh() {
        val purchases = if (billing.connect()) queryPurchases() else null
        if (purchases == null) {
            ownedProducts.playUnreachable()
            _state.value = StoreState.Unavailable
            return
        }
        ownedProducts.playAnswered(purchases.map(::held))
        purchases.filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }.forEach(::acknowledge)
        val products = queryDetails() ?: run {
            _state.value = StoreState.Unavailable
            return
        }
        details = products.associateBy { it.productId }
        _state.value = StoreState.Ready(
            products.mapNotNull { product ->
                product.oneTimePurchaseOfferDetails?.let { product.productId to ProductPrice(it.formattedPrice, it.priceAmountMicros) }
            }.toMap(),
        )
    }

    override fun buy(activity: Activity, productId: String) {
        val product = details[productId] ?: return
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product).build()))
            .build()
        val launched = billing.launch(activity, params, by = this)
        if (launched.responseCode != BillingClient.BillingResponseCode.OK) _result.value = launched.failure()
    }

    override fun dismiss() {
        _result.value = null
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> purchases.orEmpty().forEach(::delivered)
            BillingClient.BillingResponseCode.USER_CANCELED -> Unit
            // Bought before (another device, a reinstall): asking Play again restores it.
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> scope.launch { refresh() }
            else -> _result.value = result.failure()
        }
    }

    /** A purchase from the flow the user just went through. */
    private fun delivered(purchase: Purchase) {
        ownedProducts.delivered(held(purchase))
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> {
                acknowledge(purchase)
                _result.value = PurchaseResult.Thanks(purchase.products.firstOrNull().orEmpty())
            }
            Purchase.PurchaseState.PENDING -> _result.value = PurchaseResult.Pending
            else -> Unit
        }
    }

    /** Play refunds a purchase left unacknowledged for 3 days: a failure is retried on the next resume. */
    private fun acknowledge(purchase: Purchase) {
        if (purchase.isAcknowledged) return
        val token = purchase.purchaseToken
        if (!acknowledging.add(token)) return
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()
        client.acknowledgePurchase(params) { acknowledging.remove(token) }
    }

    private fun held(purchase: Purchase) =
        HeldPurchase(purchase.products, purchased = purchase.purchaseState == Purchase.PurchaseState.PURCHASED)

    /** The user's non-consumable purchases (owned or pending); null when Play could not be asked. */
    private suspend fun queryPurchases(): List<Purchase>? {
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        return suspendCancellableCoroutine { continuation ->
            client.queryPurchasesAsync(params) { result, purchases ->
                val list = if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    purchases.filter { purchaseRoute(it.products) == PurchaseRoute.ACCESS }
                } else {
                    null
                }
                if (continuation.isActive) continuation.resume(list)
            }
        }
    }

    /** The non-consumables Play sells; null when Play could not be asked. */
    private suspend fun queryDetails(): List<ProductDetails>? {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                NON_CONSUMABLE_IDS.map {
                    QueryProductDetailsParams.Product.newBuilder().setProductId(it).setProductType(BillingClient.ProductType.INAPP).build()
                },
            )
            .build()
        return suspendCancellableCoroutine { continuation ->
            client.queryProductDetailsAsync(params) { result, found ->
                val list = if (result.responseCode == BillingClient.BillingResponseCode.OK) found.productDetailsList else null
                if (continuation.isActive) continuation.resume(list)
            }
        }
    }
}
