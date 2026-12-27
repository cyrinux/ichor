package name.levis.ichor.data

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import name.levis.ichor.R
import name.levis.ichor.ui.UiText
import kotlin.coroutines.resume

/**
 * The one Play Billing client of the app, shared by the funding, Plus and access stores.
 * Play delivers every purchase to a single listener: purchases of [PLUS_PRODUCT_ID] go to
 * [plus], the non-consumables ([NON_CONSUMABLE_IDS]) to [access], the others to [funding]
 * (see [purchaseRoute]), so the funding store never sees (and never consumes) a subscription
 * or a product kept for good. A failed or cancelled flow goes to the store that launched it.
 */
internal class PlayBilling private constructor(context: Context) : PurchasesUpdatedListener {
    @Volatile
    var funding: PurchasesUpdatedListener? = null

    @Volatile
    var plus: PurchasesUpdatedListener? = null

    @Volatile
    var access: PurchasesUpdatedListener? = null

    /** The store whose purchase flow is open: it hears about a failure or a cancel. */
    @Volatile
    private var launchedBy: PurchasesUpdatedListener? = null

    private val connecting = Mutex()

    /** Set once the first connection succeeded; from then on the client reconnects by itself. */
    @Volatile
    private var connected = false

    val client: BillingClient = BillingClient.newBuilder(context)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    /** Opens Play's payment sheet; [by] hears the outcome when no purchase comes of it. */
    fun launch(activity: Activity, params: BillingFlowParams, by: PurchasesUpdatedListener): BillingResult {
        launchedBy = by
        return client.launchBillingFlow(activity, params)
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        if (result.responseCode != BillingClient.BillingResponseCode.OK || purchases.isNullOrEmpty()) {
            launchedBy?.onPurchasesUpdated(result, purchases)
            return
        }
        purchases.groupBy { purchaseRoute(it.products) }.forEach { (route, routed) ->
            val listener = when (route) {
                PurchaseRoute.PLUS -> plus
                PurchaseRoute.ACCESS -> access
                PurchaseRoute.FUNDING -> funding
            }
            listener?.onPurchasesUpdated(result, routed.toMutableList())
        }
    }

    /** Connects once; later calls wait for that attempt, or retry it if it failed. */
    suspend fun connect(): Boolean = connecting.withLock {
        if (connected || client.isReady) return true
        connected = suspendCancellableCoroutine { continuation ->
            client.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    if (continuation.isActive) continuation.resume(result.responseCode == BillingClient.BillingResponseCode.OK)
                }

                override fun onBillingServiceDisconnected() {
                    if (continuation.isActive) continuation.resume(false)
                }
            })
        }
        connected
    }

    companion object {
        @Volatile
        private var shared: PlayBilling? = null

        fun get(context: Context): PlayBilling =
            shared ?: synchronized(this) { shared ?: PlayBilling(context.applicationContext).also { shared = it } }
    }
}

/** Play's own message for a failed flow, or its response code when it gave none. */
internal fun BillingResult.failure(): PurchaseResult.Failed = PurchaseResult.Failed(
    debugMessage.takeIf { it.isNotBlank() }?.let { UiText.Raw(it) }
        ?: UiText.Res(R.string.funding_billing_error, responseCode),
)
