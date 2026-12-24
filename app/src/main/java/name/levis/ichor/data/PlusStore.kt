package name.levis.ichor.data

import android.app.Activity
import android.content.SharedPreferences
import androidx.annotation.StringRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import name.levis.ichor.R

/** The Ichor Plus subscription's product id in the Play Console. */
const val PLUS_PRODUCT_ID = "plus"

/** Where a subscriber manages or cancels Ichor Plus (Play's subscription deep link). */
const val PLUS_MANAGE_URL = "https://play.google.com/store/account/subscriptions?sku=$PLUS_PRODUCT_ID&package=name.levis.ichor"

/**
 * One base plan of the subscription as Play sells it. [period] is Play's ISO 8601 billing
 * period (`P1M`, `P1Y`); [micros] orders the plans.
 */
data class PlusPlan(val basePlanId: String, val price: String, val period: String, val micros: Long)

sealed interface PlusState {
    data object Loading : PlusState

    /** No store on this device (or the open-source builds), or Play could not be asked. */
    data object Unavailable : PlusState

    /** Play answered, but the product is missing or inactive in the Console: no button. */
    data object NotOnSale : PlusState

    data class Offered(val plans: List<PlusPlan>) : PlusState

    /** Paid with a slow method: subscribed once Play confirms the payment. */
    data object Pending : PlusState

    /** [autoRenewing] false: cancelled, still entitled until the paid period ends. */
    data class Subscribed(val autoRenewing: Boolean) : PlusState
}

/** What Ichor Plus unlocks, listed on the Plus screen. */
enum class PlusPerk(@param:StringRes val title: Int) {
    /** The Midnight and Gold launcher icons, in Settings → Appearance ([AppIcon]), and the backer badge in About. */
    ALTERNATE_ICONS(R.string.plus_perk_icons),

    /** Acknowledge a repeating critical alert from the Wear OS watch (WearAckService). */
    WATCH_ACKNOWLEDGE(R.string.plus_perk_watch_ack),
}

/**
 * The Ichor Plus subscription (Google Play Billing in the Play build, nothing in the
 * open-source builds, see `createPlusStore`). Unlike the funding products it unlocks perks,
 * read from [entitled].
 */
interface PlusStore {
    val state: StateFlow<PlusState>

    /** True while the user holds the subscription, as [PlusEntitlement] remembers it. */
    val entitled: StateFlow<Boolean>

    /** The outcome of the last subscribe until [dismiss]; a cancelled flow leaves it null. */
    val result: StateFlow<PurchaseResult?>

    /** Asks Play what the user holds and what is on sale; acknowledges a new subscription. */
    suspend fun refresh()

    fun subscribe(activity: Activity, basePlanId: String)

    fun dismiss()
}

/**
 * The last answer Play gave about the subscription, and when. A "yes" stays valid for
 * [GRACE_MS] while Play cannot be asked (offline, no Play services); a "no" clears it at
 * once. Play itself handles grace periods and holds: no expiry date is kept here.
 */
class PlusEntitlement(private val prefs: SharedPreferences, private val clock: () -> Long) {
    private val _entitled = MutableStateFlow(current())
    val entitled: StateFlow<Boolean> = _entitled.asStateFlow()

    /** Play answered: [subscribed] is whether it returned an active Plus purchase. */
    fun playAnswered(subscribed: Boolean) {
        prefs.edit().putBoolean(KEY_SUBSCRIBED, subscribed).putLong(KEY_ANSWERED_AT, clock()).apply()
        _entitled.value = subscribed
    }

    /** Play could not be asked: the last "yes" holds until it is [GRACE_MS] old. */
    fun playUnreachable() {
        _entitled.value = current()
    }

    private fun current(): Boolean {
        if (!prefs.getBoolean(KEY_SUBSCRIBED, false)) return false
        val age = clock() - prefs.getLong(KEY_ANSWERED_AT, 0L)
        // A clock set back before the answer is not a reason to extend it.
        return age in 0..GRACE_MS
    }

    companion object {
        const val FILE = "ichor-plus"
        const val GRACE_MS = 3L * 24 * 60 * 60 * 1000
        private const val KEY_SUBSCRIBED = "subscribed"
        private const val KEY_ANSWERED_AT = "answered_at"
    }
}
