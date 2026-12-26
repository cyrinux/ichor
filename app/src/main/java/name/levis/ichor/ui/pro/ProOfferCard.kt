package name.levis.ichor.ui.pro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import name.levis.ichor.BuildConfig
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.data.PRO_LIFETIME_ID
import name.levis.ichor.data.StoreState
import name.levis.ichor.data.SupportPrompt
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.design.IchorCard
import name.levis.ichor.ui.design.IchorTextButton

/**
 * The Play build's support card behind the paywall (see SupportPrompt's Play policy): what Pro
 * is, with the lifetime and Plus prices Play gives, "Not now", the Pro screen, or the lifetime
 * unlock bought straight away. No "never" (it stops once Pro) and no countdown.
 */
@Composable
fun ProOfferCard(prompt: SupportPrompt) {
    val app = LocalContext.current.applicationContext as TalosApp
    val openPro = LocalOpenPro.current
    val buy = rememberBuyAccess()
    val store by app.accessStore.state.collectAsStateWithLifecycle()
    val lifetime = (store as? StoreState.Ready)?.prices?.get(PRO_LIFETIME_ID)
    val plan = if (BuildConfig.PLUS) quotedPlan(app.plusStore.state.collectAsStateWithLifecycle().value) else null
    IchorCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.pro_offer_title), style = MaterialTheme.typography.titleSmall)
            MutedText(stringResource(R.string.pro_offer_body))
            val prices = listOfNotNull(
                lifetime?.let { stringResource(R.string.pro_offer_lifetime_price, it.formatted) },
                plan?.let { stringResource(R.string.pro_offer_plus_price, planLabel(it)) },
            )
            if (prices.isNotEmpty()) Text(prices.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                IchorTextButton(onClick = prompt::later) { Text(stringResource(R.string.overview_support_later)) }
                IchorTextButton(onClick = {
                    prompt.later()
                    openPro()
                }) { Text(stringResource(R.string.pro_offer_see)) }
                if (lifetime != null) {
                    IchorTextButton(onClick = {
                        prompt.later()
                        buy(PRO_LIFETIME_ID)
                    }) { Text(stringResource(R.string.pro_offer_buy)) }
                }
            }
        }
    }
}

