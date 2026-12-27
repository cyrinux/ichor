package name.levis.ichor.ui.pro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import name.levis.ichor.BuildConfig
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.data.CLUSTERS_PER_PACK
import name.levis.ichor.data.PRO_LIFETIME_ID
import name.levis.ichor.data.PlusState
import name.levis.ichor.data.StoreState
import name.levis.ichor.data.nextClusterPack
import name.levis.ichor.model.allowanceSlots
import name.levis.ichor.security.findFragmentActivity
import name.levis.ichor.ui.components.InfoNotice
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.StatusPill
import name.levis.ichor.ui.design.IchorButton
import name.levis.ichor.ui.design.IchorOutlinedButton
import name.levis.ichor.ui.design.IchorTextButton
import name.levis.ichor.ui.settings.openUrl
import name.levis.ichor.ui.theme.LocalStatusColors

/** Buys the non-consumable [productId] through Play, from the screen's activity. */
@Composable
internal fun rememberBuyAccess(): (String) -> Unit {
    val context = LocalContext.current
    val app = context.applicationContext as TalosApp
    return { productId -> context.findFragmentActivity()?.let { app.accessStore.buy(it, productId) } }
}

/** What the user has: Pro (thanked as an early buyer), or how many of their clusters are free. */
@Composable
internal fun ProStatus() {
    val app = LocalContext.current.applicationContext as TalosApp
    val access = rememberAccess()
    val config by app.configRepository.config.collectAsStateWithLifecycle()
    val ok = LocalStatusColors.current.ok
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.pro_intro), style = MaterialTheme.typography.bodyMedium)
        if (access.trial) {
            val days = trialDaysLeft(access)
            StatusPill(pluralStringResource(R.plurals.pro_trial_days_left, days, days), ok)
            MutedText(stringResource(R.string.pro_trial_status))
        } else if (access.pro) {
            StatusPill(stringResource(R.string.pro_status_on), ok)
            if (rememberEarlyBuyerShown()) Text(stringResource(R.string.pro_status_early_buyer), style = MaterialTheme.typography.bodyMedium)
        } else {
            val slots = allowanceSlots(config?.summary?.contexts.orEmpty(), access)
            Text(
                stringResource(R.string.pro_status_clusters, slots.used.toString(), slots.allowed.toString()),
                style = MaterialTheme.typography.titleSmall,
            )
            MutedText(stringResource(if (access.trialTier) R.string.pro_status_free_tier_watch else R.string.pro_status_free_tier))
        }
        FreePreviewSwitch()
    }
}

/**
 * The lifetime unlock with Play's price, the screen's primary button; while Play is asked, or
 * when it sells nothing the user lacks, says so instead. Nothing once Pro.
 */
@Composable
internal fun ProLifetimeOffer(vm: ProViewModel) {
    val store by vm.storeState.collectAsStateWithLifecycle()
    val owned by vm.owned.collectAsStateWithLifecycle()
    if (rememberAccess().paid) return
    val buy = rememberBuyAccess()
    when (val s = store) {
        StoreState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        StoreState.Unavailable -> InfoNotice(stringResource(R.string.plus_unavailable))
        // Play answered without the products (not created or not active yet): say so, not a blank.
        is StoreState.Ready -> if (nothingOnSale(owned, s.prices.keys)) {
            InfoNotice(stringResource(R.string.plus_unavailable))
        } else {
            s.prices[PRO_LIFETIME_ID]?.let { price ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    IchorButton(onClick = { buy(PRO_LIFETIME_ID) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.pro_lifetime_buy, price.formatted))
                    }
                    MutedText(stringResource(R.string.pro_lifetime_desc))
                }
            }
        }
    }
}

/** The next cluster pack with Play's price, below the lifetime unlock and Plus; nothing once Pro or all owned. */
@Composable
internal fun ProPackOffer(vm: ProViewModel) {
    val store by vm.storeState.collectAsStateWithLifecycle()
    val owned by vm.owned.collectAsStateWithLifecycle()
    if (rememberAccess().paid) return
    val buy = rememberBuyAccess()
    val prices = (store as? StoreState.Ready)?.prices ?: return
    nextClusterPack(owned, prices.keys)?.let { pack ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            IchorOutlinedButton(onClick = { buy(pack) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pro_pack_buy, CLUSTERS_PER_PACK.toString(), prices.getValue(pack).formatted))
            }
            MutedText(stringResource(R.string.pro_pack_desc))
        }
    }
}

/** Restore (ask Play again), the tips, and the early buyers' way in. */
@Composable
internal fun ProLinks(onRestore: () -> Unit, onFunding: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as TalosApp
    Column {
        IchorTextButton(onClick = onRestore) { Text(stringResource(R.string.pro_restore)) }
        if (BuildConfig.FEATURE_FUNDING) IchorTextButton(onClick = onFunding) { Text(stringResource(R.string.funding_title)) }
        if (!app.entitlements.earlyBuyer) {
            IchorTextButton(onClick = { openUrl(context, EARLY_BUYER_MAILTO) }) { Text(stringResource(R.string.pro_early_buyer_contact)) }
        }
    }
}

/** The Plus plan the support card quotes: the monthly one, else the cheapest. */
internal fun quotedPlan(state: PlusState) = (state as? PlusState.Offered)?.plans?.let { plans ->
    plans.firstOrNull { it.period == "P1M" } ?: plans.minByOrNull { it.micros }
}
