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

/** Google Play Billing: the `plus` subscription, checked on the phone only (no server). */
fun createPlusStore(context: Context, entitlement: PlusEntitlement): PlusStore =
    PlayPlusStore(PlayBilling.get(context), entitlement)

private class PlayPlusStore(private val billing: PlayBilling, private val entitlement: PlusEntitlement) :
    PlusStore,
    PurchasesUpdatedListener {
    private val _state = MutableStateFlow<PlusState>(PlusState.Loading)
    override val state: StateFlow<PlusState> = _state.asStateFlow()
    override val entitled: StateFlow<Boolean> = entitlement.entitled

    private val _result = MutableStateFlow<PurchaseResult?>(null)
    override val result: StateFlow<PurchaseResult?> = _result.asStateFlow()

    /** The offer token of each base plan, from the last [refresh]. */
    @Volatile
    private var offers: Map<String, Pair<ProductDetails, String>> = emptyMap()

    /** Purchase tokens being acknowledged: a resume and the purchase flow can both see one. */
    private val acknowledging = ConcurrentHashMap.newKeySet<String>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val client get() = billing.client

    init {
        billing.plus = this
    }

    override suspend fun refresh() {
        val purchases = if (billing.connect()) queryPurchases() else null
        if (purchases == null) {
            entitlement.playUnreachable()
            _state.value = PlusState.Unavailable
            return
        }
        val active = purchases.firstOrNull { it.purchaseState == Purchase.PurchaseState.PURCHASED }
        entitlement.playAnswered(subscribed = active != null)
        when {
            active != null -> subscribed(active)
            purchases.any { it.purchaseState == Purchase.PurchaseState.PENDING } -> _state.value = PlusState.Pending
            else -> _state.value = offered(queryDetails())
        }
    }

    override fun subscribe(activity: Activity, basePlanId: String) {
        val (product, token) = offers[basePlanId] ?: return
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product).setOfferToken(token).build()),
            )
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
            // Already subscribed (on another device, or before a reinstall): show it as such.
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> scope.launch { refresh() }
            else -> _result.value = result.failure()
        }
    }

    /** A purchase from the flow the user just went through. */
    private fun delivered(purchase: Purchase) {
        when (purchase.purchaseState) {
            Purchase.PurchaseState.PURCHASED -> {
                entitlement.playAnswered(subscribed = true)
                subscribed(purchase)
                _result.value = PurchaseResult.Thanks(PLUS_PRODUCT_ID)
            }
            Purchase.PurchaseState.PENDING -> {
                _state.value = PlusState.Pending
                _result.value = PurchaseResult.Pending
            }
            else -> Unit
        }
    }

    /** Shows [purchase] as held, and acknowledges it: Play refunds it after 3 days otherwise. */
    private fun subscribed(purchase: Purchase) {
        _state.value = PlusState.Subscribed(autoRenewing = purchase.isAutoRenewing)
        if (purchase.isAcknowledged) return
        val token = purchase.purchaseToken
        if (!acknowledging.add(token)) return
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()
        // A failed acknowledgement is retried on the next resume, as long as the 3 days last.
        client.acknowledgePurchase(params) { acknowledging.remove(token) }
    }

    /** What Play sells, one plan per base plan; null when Play could not be asked. */
    private fun offered(products: List<ProductDetails>?): PlusState {
        if (products == null) return PlusState.Unavailable
        val bases = products.flatMap { product ->
            product.subscriptionOfferDetails.orEmpty().filter { it.offerId == null }.map { product to it }
        }
        offers = bases.associate { (product, offer) -> offer.basePlanId to (product to offer.offerToken) }
        val plans = bases.mapNotNull { (_, offer) ->
            offer.pricingPhases.pricingPhaseList.lastOrNull()?.let {
                PlusPlan(offer.basePlanId, it.formattedPrice, it.billingPeriod, it.priceAmountMicros)
            }
        }.sortedBy { it.micros }
        return if (plans.isEmpty()) PlusState.NotOnSale else PlusState.Offered(plans)
    }

    /** The user's Plus purchases (active, in grace or pending); null when Play could not be asked. */
    private suspend fun queryPurchases(): List<Purchase>? {
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build()
        return suspendCancellableCoroutine { continuation ->
            client.queryPurchasesAsync(params) { result, purchases ->
                val list = if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    purchases.filter { PLUS_PRODUCT_ID in it.products }
                } else {
                    null
                }
                if (continuation.isActive) continuation.resume(list)
            }
        }
    }

    private suspend fun queryDetails(): List<ProductDetails>? {
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(PLUS_PRODUCT_ID)
            .setProductType(BillingClient.ProductType.SUBS)
            .build()
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()
        return suspendCancellableCoroutine { continuation ->
            client.queryProductDetailsAsync(params) { result, found ->
                val list = if (result.responseCode == BillingClient.BillingResponseCode.OK) found.productDetailsList else null
                if (continuation.isActive) continuation.resume(list)
            }
        }
    }
}
