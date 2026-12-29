package name.levis.ichor.ui.upgrade

import name.levis.ichor.ui.components.LoadFailureRow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import name.levis.ichor.ui.components.ClusterScreenTitle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import name.levis.ichor.ui.design.IchorButton
import name.levis.ichor.ui.design.IchorCard
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import name.levis.ichor.ui.design.IchorFilterChip
import androidx.compose.material3.MaterialTheme
import name.levis.ichor.ui.design.IchorOutlinedButton
import androidx.compose.material3.OutlinedTextField
import name.levis.ichor.ui.design.IchorScaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import name.levis.ichor.ui.design.IchorTopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.model.ImagePullNamespace
import name.levis.ichor.model.TalosRelease
import name.levis.ichor.model.UpgradeExtensionCheck
import name.levis.ichor.model.UpgradePlan
import name.levis.ichor.model.etcdBlocked
import name.levis.ichor.model.releaseSuggestions
import name.levis.ichor.model.upgradeAcknowledged
import name.levis.ichor.model.upgradeGate
import name.levis.ichor.model.upgradeRisks
import name.levis.ichor.security.AuthResult
import name.levis.ichor.security.authenticate
import name.levis.ichor.security.findFragmentActivity
import name.levis.ichor.ui.UiState
import name.levis.ichor.ui.app
import name.levis.ichor.ui.asString
import name.levis.ichor.ui.components.BackButton
import name.levis.ichor.ui.components.ConfirmDialog
import name.levis.ichor.ui.components.ErrorBox
import name.levis.ichor.ui.components.InfoRow
import name.levis.ichor.ui.components.LoadingBox
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.model.MaintenanceAction
import name.levis.ichor.model.MaintenanceUpgrade
import name.levis.ichor.ui.components.ToggleRow
import name.levis.ichor.ui.factory
import name.levis.ichor.ui.images.ImagePullSheet
import name.levis.ichor.ui.node.HostnameConfirmDialog
import name.levis.ichor.ui.theme.LocalStatusColors
import name.levis.ichor.ui.uiText
import name.levis.ichor.ui.components.TooltipIconButton
import name.levis.ichor.ui.components.pageContent

/** Release suggestions shown as chips; any other version can be typed. */
private const val MAX_RELEASE_CHIPS = 8

/** Choices made on the upgrade screen, passed to the confirmation and the run, with the [risks] to accept. */
private data class UpgradeChoice(
    val version: String,
    val image: String,
    val stage: Boolean,
    val force: Boolean,
    val risks: List<String> = emptyList(),
    /** Cordon and drain first, through a maintenance run (only when the plan is drainable). */
    val drain: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpgradeScreen(
    node: String,
    hostname: String,
    onBack: () -> Unit,
    initialVersion: String = "",
    /** Opens the node's maintenance screen, which follows an upgrade started with a drain. */
    onMaintenance: () -> Unit = {},
    planVm: UpgradePlanViewModel = viewModel(key = "upgrade-plan-$node", factory = factory { UpgradePlanViewModel(app.upgradeManager, node) }),
    targetVm: UpgradeTargetViewModel = viewModel(key = "upgrade-target-$node", factory = factory { UpgradeTargetViewModel(app.upgradeManager) }),
) {
    val context = LocalContext.current
    val app = context.applicationContext as TalosApp
    val upgrades = app.upgradeManager
    val current by upgrades.current.collectAsStateWithLifecycle()
    val plan by planVm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var force by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var forceWarning by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<UpgradeChoice?>(null) }
    var rollingBack by remember { mutableStateOf(false) }
    var prePullShown by remember { mutableStateOf(false) }
    val following = current?.takeIf { it.node == node }

    // App lock first (a fresh fingerprint/PIN), then the typed-hostname confirmation.
    fun requestStart(choice: UpgradeChoice) {
        val activity = context.findFragmentActivity()
        if (!app.appLock.enabled.value || activity == null) {
            confirming = choice
            return
        }
        scope.launch {
            when (val auth = authenticate(activity, context.getString(R.string.upgrade_auth_title, hostname), choice.version)) {
                AuthResult.Success -> confirming = choice
                is AuthResult.Failure -> snackbar.showSnackbar(auth.message)
            }
        }
    }

    // The same two steps as an upgrade: the node reboots at once, into another Talos.
    fun requestRollback() {
        val activity = context.findFragmentActivity()
        if (!app.appLock.enabled.value || activity == null) {
            rollingBack = true
            return
        }
        scope.launch {
            when (val auth = authenticate(activity, context.getString(R.string.rollback_title, hostname), context.getString(R.string.rollback_confirm))) {
                AuthResult.Success -> rollingBack = true
                is AuthResult.Failure -> snackbar.showSnackbar(auth.message)
            }
        }
    }

    fun rollback() {
        rollingBack = false
        scope.launch {
            val result = runCatching { app.nodeLifecycleRepository.rollback(node) }
            snackbar.showSnackbar(result.exceptionOrNull()?.uiText()?.resolve(context) ?: context.getString(R.string.rollback_started, hostname))
        }
    }

    // Drained first: a maintenance run (cordon, drain, upgrade, uncordon), followed on its screen.
    fun startDrained(choice: UpgradeChoice, acknowledged: Boolean) {
        val maintenances = app.maintenanceManager
        scope.launch {
            val wasCordoned = maintenances.cordoned.value[node] ?: false
            val upgrade = MaintenanceUpgrade(choice.image, choice.force)
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    maintenances.start(node, hostname, MaintenanceAction.UPGRADE, false, acknowledged, wasCordoned, upgrade)
                }
            }
            result.exceptionOrNull()?.let { snackbar.showSnackbar(it.uiText().resolve(context)) }
            when (result.getOrNull()) {
                true -> onMaintenance()
                false -> snackbar.showSnackbar(context.getString(R.string.maintenance_other_running, maintenances.current.value?.hostname.orEmpty()))
                null -> Unit
            }
        }
    }

    fun start(choice: UpgradeChoice, fromVersion: String, acknowledged: Boolean) {
        confirming = null
        if (choice.drain) {
            startDrained(choice, acknowledged)
            return
        }
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    upgrades.start(node, hostname, fromVersion, choice.image, choice.stage, choice.force, acknowledged)
                }
            }
            result.exceptionOrNull()?.let { snackbar.showSnackbar(it.uiText().resolve(context)) }
            if (result.getOrNull() == false) {
                snackbar.showSnackbar(context.getString(R.string.upgrade_other_running, upgrades.current.value?.hostname.orEmpty()))
            }
        }
    }

    val showForce = (plan as? UiState.Loaded)?.data?.etcdBlocked ?: false
    IchorScaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            IchorTopAppBar(
                title = { ClusterScreenTitle(stringResource(R.string.upgrade_title), hostname) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (following == null) {
                        Box {
                            TooltipIconButton(Icons.Outlined.MoreVert, stringResource(R.string.common_more), onClick = { menuOpen = true })
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                // Force is tucked away and only offered when etcd checks block the upgrade.
                                if (showForce) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.upgrade_force)) },
                                        trailingIcon = { Checkbox(checked = force, onCheckedChange = null) },
                                        onClick = {
                                            menuOpen = false
                                            if (force) force = false else forceWarning = true
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.rollback_menu)) },
                                    onClick = {
                                        menuOpen = false
                                        requestRollback()
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.pageContent(padding).fillMaxSize()) {
            if (following != null) {
                UpgradeProgress(
                    following,
                    onStopFollowing = {
                        upgrades.stopFollowing()
                        onBack()
                    },
                    onClose = {
                        upgrades.dismiss()
                        onBack()
                    },
                )
            } else {
                when (val s = plan) {
                    UiState.Loading -> LoadingBox()
                    is UiState.Failed -> ErrorBox(s.message, planVm::refresh)
                    is UiState.Loaded -> PullToRefreshBox(isRefreshing = s.refreshing, onRefresh = planVm::refresh) {
                        UpgradeSetup(
                            plan = s.data,
                            initialVersion = initialVersion,
                            targetVm = targetVm,
                            force = force && showForce,
                            otherRunning = current?.takeIf { it.running }?.hostname,
                            onStart = ::requestStart,
                            onPrePull = { image ->
                                app.imagePullManager.start(image, ImagePullNamespace.SYSTEM)
                                prePullShown = true
                            },
                        )
                    }
                }
            }
        }
    }

    if (prePullShown) ImagePullSheet(app.imagePullManager, onDismiss = { prePullShown = false })
    if (forceWarning) {
        ConfirmDialog(
            title = stringResource(R.string.upgrade_force_title),
            text = stringResource(R.string.upgrade_force_warning),
            confirm = stringResource(R.string.upgrade_force_enable),
            onConfirm = {
                forceWarning = false
                force = true
            },
            onDismiss = { forceWarning = false },
            destructive = true,
        )
    }
    if (rollingBack) {
        HostnameConfirmDialog(
            title = stringResource(R.string.rollback_title, hostname),
            hostname = hostname,
            confirmLabel = stringResource(R.string.rollback_confirm),
            onConfirm = ::rollback,
            onDismiss = { rollingBack = false },
            emphasized = true,
        ) {
            Text(stringResource(R.string.rollback_body), style = MaterialTheme.typography.bodyMedium)
        }
    }
    confirming?.let { choice ->
        val from = (plan as? UiState.Loaded)?.data?.currentVersion.orEmpty()
        var understood by remember(choice) { mutableStateOf(false) }
        HostnameConfirmDialog(
            title = stringResource(R.string.upgrade_confirm_title, hostname, choice.version),
            hostname = hostname,
            confirmLabel = stringResource(R.string.upgrade_start),
            onConfirm = { start(choice, from, acknowledged = choice.risks.isNotEmpty() && understood) },
            onDismiss = { confirming = null },
            emphasized = choice.force,
            enabled = upgradeAcknowledged(choice.risks, understood),
        ) {
            Text(stringResource(R.string.upgrade_confirm_body, choice.image), style = MaterialTheme.typography.bodyMedium)
            if (choice.force) {
                Text(stringResource(R.string.upgrade_force_on), color = LocalStatusColors.current.bad, style = MaterialTheme.typography.bodyMedium)
            }
            if (choice.risks.isNotEmpty()) RiskAcknowledgment(choice.risks, understood) { understood = it }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpgradeSetup(
    plan: UpgradePlan,
    initialVersion: String,
    targetVm: UpgradeTargetViewModel,
    force: Boolean,
    otherRunning: String?,
    onStart: (UpgradeChoice) -> Unit,
    onPrePull: (String) -> Unit,
) {
    val colors = LocalStatusColors.current
    val releases by targetVm.releases.collectAsStateWithLifecycle()
    val target by targetVm.target.collectAsStateWithLifecycle()
    var version by rememberSaveable { mutableStateOf(initialVersion) }
    var stage by rememberSaveable { mutableStateOf(false) }
    var drain by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(plan.currentVersion) { targetVm.loadReleases(plan.currentVersion) }
    LaunchedEffect(plan.currentImage, plan.currentVersion, version) { targetVm.setVersion(plan.currentImage, plan.currentVersion, version) }
    val image = if (target.version == version.trim() && !target.pending) target.image else ""
    val versionRisk = if (image.isNotEmpty()) target.risk else ""
    val gate = upgradeGate(plan, version, image, force, otherRunning != null)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IchorCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                InfoRow(stringResource(R.string.upgrade_current_version), plan.currentVersion.ifEmpty { "—" })
                if (plan.controlPlane) InfoRow(stringResource(R.string.upgrade_role), stringResource(R.string.upgrade_control_plane))
                Text(stringResource(R.string.upgrade_current_image), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                SelectionContainer { Text(plan.currentImage.ifEmpty { "—" }, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                if (plan.schematic.isNotEmpty()) {
                    Text(stringResource(R.string.upgrade_schematic), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    SelectionContainer { Text(plan.schematic, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                }
            }
        }

        SectionTitle(stringResource(R.string.upgrade_target_version))
        OutlinedTextField(
            value = version,
            onValueChange = { version = it },
            label = { Text(stringResource(R.string.upgrade_target_version)) },
            placeholder = { Text(stringResource(R.string.upgrade_target_hint)) },
            singleLine = true,
            isError = target.error != null && target.version == version.trim(),
            supportingText = target.error?.takeIf { target.version == version.trim() }?.let { { Text(it.asString()) } },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
        )
        ReleaseChips(releases, plan.currentVersion, version, { targetVm.loadReleases(plan.currentVersion, force = true) }) { version = it }

        if (image.isNotEmpty()) {
            Text(stringResource(R.string.upgrade_image), style = MaterialTheme.typography.labelMedium)
            SelectionContainer { Text(image, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            ExtensionCheckRow(plan.node, image)
            // Pulling the installer on every node first keeps each node's reboot short.
            IchorOutlinedButton(onClick = { onPrePull(image) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.upgrade_prepull)) }
            MutedText(stringResource(R.string.upgrade_prepull_desc))
        }
        if (version.trim().isNotEmpty() && version.trim() == plan.currentVersion) {
            Text(stringResource(R.string.upgrade_same_version, plan.currentVersion), color = colors.warn, style = MaterialTheme.typography.bodySmall)
        }

        // The upgrade path that does not drain the node has no staged upgrade either.
        if (plan.drainable) {
            ToggleRow(
                title = stringResource(R.string.upgrade_drain_first),
                description = stringResource(R.string.upgrade_drain_first_desc),
                checked = drain,
                onChange = { drain = it },
            )
        } else {
            ToggleRow(
                title = stringResource(R.string.upgrade_stage),
                description = stringResource(R.string.upgrade_stage_desc),
                checked = stage,
                onChange = { stage = it },
            )
        }

        PlanChecks(plan, versionRisk)
        if (force) Text(stringResource(R.string.upgrade_force_on), color = colors.bad, style = MaterialTheme.typography.bodyMedium)
        if (otherRunning != null) {
            Text(stringResource(R.string.upgrade_other_running, otherRunning), color = colors.warn, style = MaterialTheme.typography.bodySmall)
        }
        IchorButton(
            onClick = {
                val drained = plan.drainable && drain
                onStart(UpgradeChoice(version.trim(), image, stage && !plan.drainable, force, upgradeRisks(plan, versionRisk), drained))
            },
            enabled = gate.canStart,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.upgrade_start)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReleaseChips(
    releases: UiState<List<TalosRelease>>,
    currentVersion: String,
    selected: String,
    onRetry: () -> Unit,
    onPick: (String) -> Unit,
) {
    when (releases) {
        UiState.Loading -> Unit
        is UiState.Failed -> LoadFailureRow(releases.message, onRetry, compact = true)
        is UiState.Loaded -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            releaseSuggestions(releases.data).filter { it.version != currentVersion }.take(MAX_RELEASE_CHIPS).forEach { r ->
                IchorFilterChip(
                    selected = selected.trim() == r.version,
                    onClick = { onPick(r.version) },
                    label = {
                        Text(if (r.prerelease) stringResource(R.string.upgrade_prerelease, r.version) else r.version, fontFamily = FontFamily.Monospace)
                    },
                )
            }
        }
    }
}

@Composable
private fun PlanChecks(plan: UpgradePlan, versionRisk: String) {
    val colors = LocalStatusColors.current
    val risks = upgradeRisks(plan, versionRisk)
    IchorCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(stringResource(R.string.upgrade_checks))
            plan.etcd?.takeIf { it.thisNodeMember }?.let { e ->
                Text(stringResource(R.string.upgrade_etcd_members, e.healthy, e.members), style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(if (e.quorumAfterLoss) R.string.upgrade_etcd_quorum_ok else R.string.upgrade_etcd_quorum_lost),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (e.quorumAfterLoss) colors.ok else colors.bad,
                )
            }
            plan.blockers.forEach { Text("✕ $it", color = colors.bad, style = MaterialTheme.typography.bodyMedium) }
            if (risks.isNotEmpty()) {
                Text(stringResource(R.string.upgrade_acknowledge_title), style = MaterialTheme.typography.labelMedium)
                risks.forEach { Text("⚠ $it", color = colors.warn, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium) }
            }
            plan.warnings.forEach { Text("! $it", color = colors.warn, style = MaterialTheme.typography.bodyMedium) }
            if (plan.blockers.isEmpty() && risks.isEmpty() && plan.warnings.isEmpty()) {
                Text(stringResource(R.string.upgrade_no_issues), color = colors.ok, style = MaterialTheme.typography.bodyMedium)
            }
            plan.notes.forEach { MutedText("ⓘ $it") }
        }
    }
}

/** The [risks] the confirmation lists, and the box to tick to accept them (required to start). */
@Composable
private fun RiskAcknowledgment(risks: List<String>, understood: Boolean, onChange: (Boolean) -> Unit) {
    val colors = LocalStatusColors.current
    risks.forEach { Text("⚠ $it", color = colors.warn, style = MaterialTheme.typography.bodyMedium) }
    Row(
        Modifier.fillMaxWidth().toggleable(value = understood, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = understood, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp, top = 8.dp, bottom = 8.dp))
        Text(stringResource(R.string.upgrade_acknowledge_check), style = MaterialTheme.typography.bodyMedium)
    }
}

/** The node's extensions against the Image Factory's list for [image]'s version; nothing while it is read or when there are none. */
@Composable
private fun ExtensionCheckRow(node: String, image: String) {
    val app = LocalContext.current.applicationContext as TalosApp
    val colors = LocalStatusColors.current
    val check by produceState<UpgradeExtensionCheck?>(null, node, image) {
        value = runCatching { app.nodeLifecycleRepository.upgradeExtensionCheck(node, image) }.getOrNull()
    }
    val c = check ?: return
    when {
        c.missing.isNotEmpty() -> Text(
            stringResource(R.string.upgrade_ext_missing, c.targetVersion, c.missing.joinToString(", ")),
            color = colors.warn,
            style = MaterialTheme.typography.bodySmall,
        )
        c.error.isNotEmpty() -> MutedText(c.error)
        c.unknown && c.installed.isNotEmpty() -> MutedText(stringResource(R.string.upgrade_ext_not_factory))
        c.installed.isNotEmpty() -> Text(
            stringResource(R.string.upgrade_ext_ok, c.targetVersion),
            color = colors.ok,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
