package name.levis.ichor.ui.plus

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import name.levis.ichor.R
import name.levis.ichor.data.PLUS_MANAGE_URL
import name.levis.ichor.data.PlusPlan
import name.levis.ichor.data.PlusState
import name.levis.ichor.data.PlusStore
import name.levis.ichor.data.ProFeature
import name.levis.ichor.data.PurchaseResult
import name.levis.ichor.security.findFragmentActivity
import name.levis.ichor.ui.app
import name.levis.ichor.ui.asString
import name.levis.ichor.ui.components.BackButton
import name.levis.ichor.ui.components.InfoNotice
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.ui.components.StatusPill
import name.levis.ichor.ui.components.pageContent
import name.levis.ichor.ui.design.IchorAlertDialog
import name.levis.ichor.ui.design.IchorScaffold
import name.levis.ichor.ui.design.IchorTextButton
import name.levis.ichor.ui.design.IchorTopAppBar
import name.levis.ichor.ui.factory
import name.levis.ichor.ui.settings.openUrl
import name.levis.ichor.ui.theme.LocalStatusColors

class PlusViewModel(private val store: PlusStore) : ViewModel() {
    val state: StateFlow<PlusState> = store.state
    val result: StateFlow<PurchaseResult?> = store.result

    fun refresh() {
        viewModelScope.launch { store.refresh() }
    }

    fun dismiss() = store.dismiss()
}

/** Play build: subscribe to Ichor Plus, or see the subscription and where to manage it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlusScreen(
    onBack: () -> Unit,
    vm: PlusViewModel = viewModel(factory = factory { PlusViewModel(app.plusStore) }),
) {
    val context = LocalContext.current
    val app = context.applicationContext as name.levis.ichor.TalosApp
    val state by vm.state.collectAsStateWithLifecycle()
    val result by vm.result.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    result?.let { PlusResultDialog(it, vm::dismiss) }
    val subscribe: (String) -> Unit = { plan -> context.findFragmentActivity()?.let { app.plusStore.subscribe(it, plan) } }

    IchorScaffold(
        topBar = {
            IchorTopAppBar(
                title = { Text(stringResource(R.string.plus_title)) },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.pageContent(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Text(stringResource(R.string.plus_intro), style = MaterialTheme.typography.bodyMedium) }
            item { Perks() }
            item { Subscription(state, subscribe, onManage = { openUrl(context, PLUS_MANAGE_URL) }) }
        }
    }
}

@Composable
private fun Perks() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle(stringResource(R.string.plus_perks_title))
        val titles = ProFeature.entries.mapNotNull { it.title }
        if (titles.isEmpty()) MutedText(stringResource(R.string.plus_perks_coming))
        titles.forEach { Text("• " + stringResource(it), style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun Subscription(state: PlusState, onSubscribe: (String) -> Unit, onManage: () -> Unit) {
    when (state) {
        PlusState.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
        PlusState.Unavailable -> InfoNotice(stringResource(R.string.plus_unavailable))
        PlusState.NotOnSale -> InfoNotice(stringResource(R.string.plus_not_on_sale))
        PlusState.Pending -> InfoNotice(stringResource(R.string.plus_pending))
        is PlusState.Offered -> Plans(state.plans, onSubscribe)
        is PlusState.Subscribed -> Subscribed(state.autoRenewing, onManage)
    }
}

@Composable
private fun Plans(plans: List<PlusPlan>, onSubscribe: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        plans.forEach { plan ->
            FilledTonalButton(onClick = { onSubscribe(plan.basePlanId) }, modifier = Modifier.fillMaxWidth()) {
                Text(planLabel(plan))
            }
        }
        MutedText(stringResource(R.string.plus_terms), modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun Subscribed(autoRenewing: Boolean, onManage: () -> Unit) {
    val colors = LocalStatusColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StatusPill(stringResource(R.string.plus_subscribed), colors.ok)
        MutedText(stringResource(if (autoRenewing) R.string.plus_renews else R.string.plus_ends))
        IchorTextButton(onClick = onManage) { Text(stringResource(R.string.plus_manage)) }
    }
}

/** "€2.99 / month"; Play's raw period for a length the app has no words for. */
@Composable
private fun planLabel(plan: PlusPlan): String = when (plan.period) {
    "P1W" -> stringResource(R.string.plus_price_week, plan.price)
    "P1M" -> stringResource(R.string.plus_price_month, plan.price)
    "P1Y" -> stringResource(R.string.plus_price_year, plan.price)
    else -> stringResource(R.string.plus_price_other, plan.price, plan.period)
}

@Composable
private fun PlusResultDialog(result: PurchaseResult, onDismiss: () -> Unit) {
    val body = when (result) {
        is PurchaseResult.Thanks -> stringResource(R.string.plus_thanks)
        PurchaseResult.Pending -> stringResource(R.string.plus_pending)
        is PurchaseResult.Failed -> stringResource(R.string.plus_failed, result.message.asString())
    }
    IchorAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.plus_title)) },
        text = { Text(body) },
        confirmButton = { IchorTextButton(onClick = onDismiss) { Text(stringResource(R.string.common_ok)) } },
    )
}
