package name.levis.ichor.ui.pro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Restore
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import name.levis.ichor.BuildConfig
import name.levis.ichor.R
import name.levis.ichor.data.AccessStore
import name.levis.ichor.data.PLUS_MANAGE_URL
import name.levis.ichor.data.PlusPlan
import name.levis.ichor.data.PlusState
import name.levis.ichor.data.PlusStore
import name.levis.ichor.data.PurchaseResult
import name.levis.ichor.data.StoreState
import name.levis.ichor.data.listedFeatures
import name.levis.ichor.security.findFragmentActivity
import name.levis.ichor.ui.app
import name.levis.ichor.ui.asString
import name.levis.ichor.ui.components.BackButton
import name.levis.ichor.ui.components.InfoNotice
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.ui.components.StatusPill
import name.levis.ichor.ui.components.TooltipIconButton
import name.levis.ichor.ui.components.pageContent
import name.levis.ichor.ui.design.IchorAlertDialog
import name.levis.ichor.ui.design.IchorScaffold
import name.levis.ichor.ui.design.IchorTextButton
import name.levis.ichor.ui.design.IchorTopAppBar
import name.levis.ichor.ui.factory
import name.levis.ichor.ui.settings.openUrl
import name.levis.ichor.ui.theme.LocalStatusColors

/**
 * The Plus subscription, and behind the paywall the non-consumables ([access]: the lifetime
 * unlock and the cluster packs). Without the paywall [access] is null: the screen is the Plus
 * screen it was, and no other store is asked.
 */
class ProViewModel(private val plus: PlusStore, private val access: AccessStore?) : ViewModel() {
    val state: StateFlow<PlusState> = plus.state
    val result: StateFlow<PurchaseResult?> = plus.result
    val storeState: StateFlow<StoreState> = access?.state ?: MutableStateFlow(StoreState.Unavailable)
    val owned: StateFlow<Set<String>> = access?.owned ?: MutableStateFlow(emptySet())
    val accessResult: StateFlow<PurchaseResult?> = access?.result ?: MutableStateFlow(null)

    /** Asks Play again: also how a purchase made on another phone is restored. */
    fun refresh() {
        viewModelScope.launch {
            plus.refresh()
            access?.refresh()
        }
    }

    fun dismiss() {
        plus.dismiss()
        access?.dismiss()
    }
}

/**
 * Play build: Ichor Pro (behind the paywall: status, lifetime unlock, Plus, cluster packs, what
 * Pro unlocks), or without it the Ichor Plus screen: subscribe, or see the subscription.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProScreen(
    onBack: () -> Unit,
    onFunding: () -> Unit,
    /** The section to scroll to (the cluster pack, from an allowance hint); null: the top. */
    anchor: ProAnchor? = null,
    vm: ProViewModel = viewModel(factory = factory { ProViewModel(app.plusStore, if (BuildConfig.PAYWALL) app.accessStore else null) }),
) {
    val context = LocalContext.current
    val app = context.applicationContext as name.levis.ichor.TalosApp
    val state by vm.state.collectAsStateWithLifecycle()
    val result by vm.result.collectAsStateWithLifecycle()
    val accessResult by vm.accessResult.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    (result ?: accessResult)?.let { PlusResultDialog(it, vm::dismiss) }
    val subscribe: (String) -> Unit = { plan -> context.findFragmentActivity()?.let { app.plusStore.subscribe(it, plan) } }
    val subscription: @Composable () -> Unit = { Subscription(state, subscribe, onManage = { openUrl(context, PLUS_MANAGE_URL) }) }

    IchorScaffold(
        topBar = {
            IchorTopAppBar(
                title = { Text(stringResource(if (BuildConfig.PAYWALL) R.string.pro_title else R.string.plus_title)) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (BuildConfig.PAYWALL) TooltipIconButton(Icons.Outlined.Restore, stringResource(R.string.pro_restore), onClick = vm::refresh)
                },
            )
        },
    ) { padding ->
        val listState = rememberLazyListState()
        LaunchedEffect(anchor) { if (BuildConfig.PAYWALL && anchor == ProAnchor.PACKS) listState.animateScrollToItem(PACK_ITEM) }
        LazyColumn(
            Modifier.pageContent(padding).fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (BuildConfig.PAYWALL) {
                proItems(vm, subscription, onFunding)
            } else {
                item { Text(stringResource(R.string.plus_intro), style = MaterialTheme.typography.bodyMedium) }
                item { Features(paywall = false) }
                item { subscription() }
            }
        }
    }
}

/** The index of the cluster pack's item in [proItems], where [ProAnchor.PACKS] scrolls. */
private const val PACK_ITEM = 3

/**
 * Behind the paywall: what the user has, the lifetime unlock first, then Plus and the cluster
 * pack ([PACK_ITEM]), what Pro unlocks, and the links (restore, tips, early buyers).
 */
private fun LazyListScope.proItems(vm: ProViewModel, subscription: @Composable () -> Unit, onFunding: () -> Unit) {
    item { ProStatus() }
    item { ProLifetimeOffer(vm) }
    item {
        val plus by vm.state.collectAsStateWithLifecycle()
        if (showsPlus(rememberAccess().paid, plus)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionTitle(stringResource(R.string.plus_title))
                subscription()
            }
        }
    }
    item { ProPackOffer(vm) }
    item { Features(paywall = true) }
    item { ProLinks(onRestore = vm::refresh, onFunding = onFunding) }
}

@Composable
private fun Features(paywall: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle(stringResource(if (paywall) R.string.pro_features_title else R.string.plus_perks_title))
        listedFeatures(paywall, rememberAccess().trialTier).forEach { Text("• " + stringResource(it.title), style = MaterialTheme.typography.bodyMedium) }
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
internal fun planLabel(plan: PlusPlan): String = when (plan.period) {
    "P1W" -> stringResource(R.string.plus_price_week, plan.price)
    "P1M" -> stringResource(R.string.plus_price_month, plan.price)
    "P1Y" -> stringResource(R.string.plus_price_year, plan.price)
    else -> stringResource(R.string.plus_price_other, plan.price, plan.period)
}

@Composable
private fun PlusResultDialog(result: PurchaseResult, onDismiss: () -> Unit) {
    val paywall = BuildConfig.PAYWALL
    val body = when (result) {
        is PurchaseResult.Thanks -> stringResource(if (paywall) R.string.pro_thanks else R.string.plus_thanks)
        PurchaseResult.Pending -> stringResource(if (paywall) R.string.pro_pending else R.string.plus_pending)
        is PurchaseResult.Failed -> stringResource(if (paywall) R.string.pro_failed else R.string.plus_failed, result.message.asString())
    }
    IchorAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (paywall) R.string.pro_title else R.string.plus_title)) },
        text = { Text(body) },
        confirmButton = { IchorTextButton(onClick = onDismiss) { Text(stringResource(R.string.common_ok)) } },
    )
}
