package name.levis.ichor.ui.pro

import name.levis.ichor.data.Access
import name.levis.ichor.data.PRO_LIFETIME_ID
import name.levis.ichor.data.PlusState
import name.levis.ichor.data.ProFeature
import name.levis.ichor.data.nextClusterPack
import name.levis.ichor.model.ContextSummary
import name.levis.ichor.model.isDemo
import name.levis.ichor.ui.nav.Routes

/**
 * The Pro feature a screen belongs to, by its route pattern; null for the screens that are free
 * in every build (views, logs, alerts, try mode, import, demo). Shells, consoles, node
 * maintenance, upgrades, joining a node and rotating the CA are [ProFeature.ACTIONS]: free unless
 * the install went through the Pro trial ([Access.actions]).
 */
fun proFeatureOf(route: String): ProFeature? = when (route) {
    Routes.FLEET, Routes.SEARCH, Routes.INSIGHTS -> ProFeature.FLEET
    Routes.DIAGNOSIS -> ProFeature.AI
    Routes.RUNBOOKS, Routes.RUNBOOK_PLAN, Routes.RUNBOOK_RUN, Routes.AUDIT -> ProFeature.RUNBOOKS
    Routes.REPO_EDIT, Routes.GITOPS_EDIT -> ProFeature.REPO_EDIT
    Routes.CAPTURE, Routes.CAPTURES, Routes.CAPTURE_FILE -> ProFeature.CAPTURE
    Routes.TALOS_VMS, Routes.TALOS_VM_CONSOLE, Routes.TALOS_VM_LOGS -> ProFeature.TALOS_VMS
    Routes.DEBUG, Routes.POD_SHELL, Routes.KUBE_NODE_DEBUG, Routes.VM_CONSOLE,
    Routes.UPGRADE, Routes.CLUSTER_UPGRADE, Routes.K8S_UPGRADE, Routes.MAINTENANCE,
    Routes.JOIN_NODE, Routes.JOIN_NODE_PRESET, Routes.ROTATE_CA,
    -> ProFeature.ACTIONS
    else -> null
}

/**
 * Whether [feature] is locked for [access]: never without the paywall ([Access.UNLIMITED] is
 * Pro); [ProFeature.ACTIONS] follows [Access.actions]. On the [demo] cluster a
 * [ProFeature.demoOpen] feature is never locked, so the demo can show it.
 */
fun isLocked(feature: ProFeature?, access: Access, demo: Boolean = false): Boolean = when {
    feature == null -> false
    demo && feature.demoOpen -> false
    feature == ProFeature.ACTIONS -> !access.actions
    else -> !access.pro
}

/**
 * Whether the cluster a screen belongs to is the demo: the context its route names ([screen]),
 * or the [active] one when it names none. A console reopened from its notification keeps its own
 * cluster while another one is active.
 */
fun screenIsDemo(contexts: List<ContextSummary>, active: String, screen: String? = null): Boolean {
    val name = screen?.takeIf { it.isNotBlank() } ?: active
    return contexts.firstOrNull { it.name == name }?.isDemo == true
}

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
