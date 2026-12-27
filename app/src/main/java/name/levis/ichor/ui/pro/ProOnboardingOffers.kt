package name.levis.ichor.ui.pro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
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
import name.levis.ichor.ui.components.InfoNotice
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.ui.design.IchorCard
import name.levis.ichor.ui.design.IchorOutlinedCard

/**
 * The onboarding's prices, all from Play: the lifetime unlock first and highlighted, Plus as
 * the lighter option, then the next cluster pack. While Play is asked a progress bar; when it
 * sells nothing, the Pro screen's notice instead of prices. Only shown, never bought here: the
 * Pro screen does that.
 */
@Composable
internal fun ProOnboardingOffers() {
    val app = LocalContext.current.applicationContext as TalosApp
    val store by app.accessStore.state.collectAsStateWithLifecycle()
    val owned by app.accessStore.owned.collectAsStateWithLifecycle()
    val plus = if (BuildConfig.PLUS) app.plusStore.state.collectAsStateWithLifecycle().value else PlusState.Unavailable
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.pro_onboarding_prices_title))
        when (val s = store) {
            StoreState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            StoreState.Unavailable -> InfoNotice(stringResource(R.string.plus_unavailable))
            is StoreState.Ready -> if (nothingOnSale(owned, s.prices.keys)) {
                InfoNotice(stringResource(R.string.plus_unavailable))
            } else {
                s.prices[PRO_LIFETIME_ID]?.let {
                    Offer(stringResource(R.string.pro_onboarding_lifetime), stringResource(R.string.pro_lifetime_desc), it.formatted, highlight = true)
                }
                (plus as? PlusState.Offered)?.plans?.takeIf { it.isNotEmpty() }?.let { plans ->
                    val prices = plans.map { planLabel(it) }.joinToString("\n")
                    Offer(stringResource(R.string.plus_title), stringResource(R.string.pro_onboarding_plus_desc), prices)
                }
                nextClusterPack(owned, s.prices.keys)?.let { pack ->
                    Offer(
                        stringResource(R.string.pro_onboarding_pack, CLUSTERS_PER_PACK.toString()),
                        stringResource(R.string.pro_pack_desc),
                        s.prices.getValue(pack).formatted,
                    )
                }
            }
        }
    }
}

/** One offer: its name and line on the left, Play's price on the right; [highlight] fills it. */
@Composable
private fun Offer(title: String, description: String, price: String, highlight: Boolean = false) {
    val content: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(description, style = MaterialTheme.typography.bodySmall)
            }
            Text(price, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.End)
        }
    }
    if (highlight) {
        IchorCard(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
        ) { content() }
    } else {
        IchorOutlinedCard(Modifier.fillMaxWidth()) { content() }
    }
}
