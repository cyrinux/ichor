package name.levis.ichor.ui.pro

import name.levis.ichor.data.Access
import name.levis.ichor.data.PRO_LIFETIME_ID
import name.levis.ichor.data.PlusState
import name.levis.ichor.data.ProFeature
import name.levis.ichor.data.nextClusterPack
import name.levis.ichor.ui.nav.Routes

/**
 * The Pro feature a screen belongs to, by its route pattern; null for the screens that are free
 * in every build (views, logs, shells, alerts, node operations, upgrades, try mode, import, demo).
 */
fun proFeatureOf(route: String): ProFeature? = when (route) {
    Routes.FLEET, Routes.SEARCH, Routes.INSIGHTS -> ProFeature.FLEET
    Routes.DIAGNOSIS -> ProFeature.AI
    Routes.RUNBOOKS, Routes.RUNBOOK_PLAN, Routes.RUNBOOK_RUN, Routes.AUDIT -> ProFeature.RUNBOOKS
    Routes.REPO_EDIT, Routes.GITOPS_EDIT -> ProFeature.REPO_EDIT
    Routes.CAPTURE, Routes.CAPTURES, Routes.CAPTURE_FILE -> ProFeature.CAPTURE
    else -> null
}

/** Whether [feature] is locked for [access]: never without the paywall ([Access.UNLIMITED] is Pro). */
fun isLocked(feature: ProFeature?, access: Access): Boolean = feature != null && !access.pro

/**
 * Whether the Pro screen offers the Plus plans: not to someone who already has Pro another way
 * (an early buyer, the lifetime unlock), unless they hold or are paying for the subscription, so
 * they can still manage it.
 */
fun showsPlus(pro: Boolean, plus: PlusState): Boolean = !pro || plus is PlusState.Subscribed || plus is PlusState.Pending

/**
 * Whether Play answered but sells neither the lifetime unlock nor a pack the user lacks
 * ([onSale]: the ids it priced): the screen says so instead of showing nothing.
 */
fun nothingOnSale(owned: Set<String>, onSale: Set<String>): Boolean =
    PRO_LIFETIME_ID !in onSale && nextClusterPack(owned, onSale) == null

/** Where an early buyer the app did not recognise writes in: the project's public contact. */
const val EARLY_BUYER_CONTACT = "ichorformobile@proton.me"

/** The mail the Pro screen's early-buyer link opens: [EARLY_BUYER_CONTACT], subject "Ichor Pro: early buyer". */
const val EARLY_BUYER_MAILTO = "mailto:$EARLY_BUYER_CONTACT?subject=Ichor%20Pro%3A%20early%20buyer"
