package name.levis.ichor.data

import androidx.annotation.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import name.levis.ichor.R

/** The one-time purchase that unlocks Pro for good. */
const val PRO_LIFETIME_ID = "pro_lifetime"

/**
 * Cluster packs: three identical products, because Play lets a user own a non-consumable
 * only once. Each adds [CLUSTERS_PER_PACK] clusters; the buy button sells the next one not owned.
 */
const val CLUSTER_PACK_A_ID = "clusters_3_a"
const val CLUSTER_PACK_B_ID = "clusters_3_b"
const val CLUSTER_PACK_C_ID = "clusters_3_c"
const val CLUSTERS_PER_PACK = 3

val CLUSTER_PACK_IDS: List<String> = listOf(CLUSTER_PACK_A_ID, CLUSTER_PACK_B_ID, CLUSTER_PACK_C_ID)

/** The products bought once and kept (never consumed): the lifetime unlock and the packs. */
val NON_CONSUMABLE_IDS: Set<String> = setOf(PRO_LIFETIME_ID) + CLUSTER_PACK_IDS

/**
 * What the user may use. [extraClusters] adds to the free allowance (one Talos and one
 * Kubernetes cluster); [UNLIMITED] is every build without a paywall.
 */
data class Access(val pro: Boolean, val extraClusters: Int) {
    companion object {
        val UNLIMITED = Access(pro = true, extraClusters = Int.MAX_VALUE)
    }
}

/**
 * What Pro unlocks. [title] lists it on the Plus screen; the features without one are not
 * listed (nor gated) yet: their text comes with the Pro screen.
 */
enum class ProFeature(@param:StringRes val title: Int?) {
    /** The Midnight and Gold launcher icons, in Settings → Appearance ([AppIcon]), and the backer badge in About. */
    ALTERNATE_ICONS(R.string.plus_perk_icons),

    /** Acknowledge a repeating critical alert from the Wear OS watch (WearAckService). */
    WATCH_ACKNOWLEDGE(R.string.plus_perk_watch_ack),

    /** The fleet view, cross-cluster search and insights. */
    FLEET(null),

    /** AI diagnosis and the on-device model. */
    AI(null),

    /** Runbooks and their audit trail. */
    RUNBOOKS(null),

    /** Editing the cluster's Git repository and GitOps sources. */
    REPO_EDIT(null),

    /** Network capture. */
    CAPTURE(null),
}

/**
 * The access the inputs give. Without a [paywall] (the open-source builds, and the Play build
 * until the switch) everything is unlimited, whatever was bought. [owned] may hold other ids:
 * only the lifetime unlock and the packs count.
 */
fun accessOf(paywall: Boolean, legacy: Boolean, plus: Boolean, owned: Set<String>): Access {
    if (!paywall) return Access.UNLIMITED
    return Access(
        pro = legacy || plus || PRO_LIFETIME_ID in owned,
        extraClusters = CLUSTERS_PER_PACK * CLUSTER_PACK_IDS.count { it in owned },
    )
}

/**
 * The one source of truth for what the user may use. Without a [paywall] the inputs are never
 * read, so an open-source build never touches a store: they are lambdas for that reason.
 * [legacy]: an early buyer of the paid download ([LegacyAccess]); [plus]: the subscription;
 * [owned]: the non-consumables Play returned ([OwnedProducts]).
 */
class Entitlements(
    paywall: Boolean,
    legacy: () -> Boolean,
    plus: () -> StateFlow<Boolean>,
    owned: () -> StateFlow<Set<String>>,
    scope: CoroutineScope? = null,
) {
    val access: StateFlow<Access> = if (!paywall) {
        MutableStateFlow(Access.UNLIMITED).asStateFlow()
    } else {
        val early = legacy()
        val plusFlow = plus()
        val ownedFlow = owned()
        val initial = accessOf(true, early, plusFlow.value, ownedFlow.value)
        val combined = combine(plusFlow, ownedFlow) { p, o -> accessOf(true, early, p, o) }
        combined.stateIn(requireNotNull(scope) { "a paywall build needs a scope" }, SharingStarted.Eagerly, initial)
    }

    /** Whether [feature] may be used now. Every feature is Pro's: the argument names the gate at the call site. */
    @Suppress("UNUSED_PARAMETER")
    fun allows(feature: ProFeature): Boolean = access.value.pro
}
