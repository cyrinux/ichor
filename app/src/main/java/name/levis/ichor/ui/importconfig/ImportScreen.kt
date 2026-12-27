package name.levis.ichor.ui.importconfig

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import name.levis.ichor.bringToFront
import name.levis.ichor.ui.components.BackButton
import name.levis.ichor.ui.components.MutedText
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import name.levis.ichor.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import name.levis.ichor.ui.components.predictiveBackPreview
import name.levis.ichor.ui.components.rememberPredictiveBack
import name.levis.ichor.ui.design.IchorButton
import name.levis.ichor.ui.design.IchorCard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.ui.platform.LocalContext
import name.levis.ichor.TalosApp
import androidx.compose.material3.MaterialTheme
import name.levis.ichor.ui.design.IchorOutlinedButton
import androidx.compose.material3.OutlinedTextField
import name.levis.ichor.ui.design.IchorScaffold
import name.levis.ichor.ui.design.IchorSwitch
import androidx.compose.material3.Text
import name.levis.ichor.ui.design.IchorTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import name.levis.ichor.model.isDemo
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import name.levis.ichor.model.ImportChoice
import name.levis.ichor.model.ImportConflict
import name.levis.ichor.model.TalosForm
import name.levis.ichor.ui.app
import name.levis.ichor.ui.backup.RestoreBackupButton
import name.levis.ichor.ui.components.InfoRow
import name.levis.ichor.ui.factory
import name.levis.ichor.ui.theme.LocalStatusColors
import name.levis.ichor.currentAccess
import name.levis.ichor.ui.pro.AllowanceNotice
import name.levis.ichor.util.daysUntil
import name.levis.ichor.ui.components.TooltipIconButton
import name.levis.ichor.ui.components.pageContent

// As the Go core's limit on a decoded "ichor-config:" payload, and iOS.
internal const val MAX_CONFIG_BYTES = 1 shl 20

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    onImported: () -> Unit,
    onBack: (() -> Unit)? = null,
    autoStartDemo: Boolean = false,
    /** With [autoStartDemo]: the Kubernetes demo rather than the Talos one. */
    kubeDemo: Boolean = false,
    incoming: String? = null,
    onIncomingTaken: () -> Unit = {},
    /** Opens "New Talos cluster" (null: not offered here). */
    onNewCluster: (() -> Unit)? = null,
    vm: ImportViewModel = viewModel(factory = factory { ImportViewModel(
        app.configRepository,
        app.kubeAuthRepository,
        onBrowserDone = app::bringToFront,
        // The Kubernetes demo has another home: no tour there yet.
        onDemoSaved = { kube -> if (!kube) app.uiPreferences.offerDemoTour() },
        access = { app.currentAccess() },
    ) }),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // Keep the demo entry visible on first launch; config help is available in the toolbar.
    val firstRun = app().configRepository.config.collectAsStateWithLifecycle().value == null
    var showHelp by rememberSaveable { mutableStateOf(false) }
    // Hoisted so the chosen source and pasted text survive the Validating -> Invalid round trip.
    var source by rememberSaveable { mutableStateOf(ImportSource.PICK) }
    // In the paste or QR view: back returns to the drop zone, not out of the screen.
    val inSource = source != ImportSource.PICK && (state is ImportState.Idle || state is ImportState.Invalid)
    val back = rememberPredictiveBack(enabled = inSource) { source = ImportSource.PICK }
    // Not saveable: it may contain the client private key, which must not land in saved instance state.
    var pasted by remember { mutableStateOf("") }
    // Not saveable either, for the same reason.
    var form by remember { mutableStateOf(TalosForm()) }

    LaunchedEffect(autoStartDemo) {
        if (autoStartDemo && state is ImportState.Idle) vm.startDemo(kubeDemo)
    }

    // A config opened with the app (a file manager, a mail): straight to its preview.
    LaunchedEffect(incoming) {
        val text = incoming ?: return@LaunchedEffect
        vm.submit(text)
        onIncomingTaken()
    }

    // The first real cluster on this phone: the home then offers background alerts, once.
    val wasEmpty = remember { firstRun }
    val talosApp = app()
    LaunchedEffect(state) {
        if (state !is ImportState.Saved) return@LaunchedEffect
        val contexts = talosApp.configRepository.config.value?.summary?.contexts.orEmpty()
        if (wasEmpty && contexts.any { !it.isDemo }) talosApp.uiPreferences.offerAlertsOnce()
        onImported()
    }

    if (showHelp) AddClusterHelpDialog(onDismiss = { showHelp = false })

    IchorScaffold(
        topBar = {
            IchorTopAppBar(
                title = { Text(stringResource(R.string.import_title)) },
                navigationIcon = {
                    if (inSource) {
                        BackButton { source = ImportSource.PICK }
                    } else {
                        onBack?.let { BackButton(it) }
                    }
                },
                actions = {
                    TooltipIconButton(Icons.AutoMirrored.Outlined.HelpOutline, stringResource(R.string.import_help), onClick = { showHelp = true })
                },
            )
        },
    ) { padding ->
        Box(Modifier.pageContent(padding).fillMaxSize()) {
            when (val s = state) {
                is ImportState.Preview -> PreviewCard(
                    s,
                    adding = !firstRun,
                    onRename = vm::rename,
                    onReplace = vm::setReplace,
                    onConfirm = vm::confirm,
                    onCancel = vm::reset,
                )
                is ImportState.KubePreview -> KubePreviewCard(
                    s,
                    adding = !firstRun,
                    onInclude = vm::setIncluded,
                    onRename = vm::rename,
                    onReplace = vm::setReplace,
                    onConfirm = vm::confirm,
                    onCancel = vm::reset,
                )
                is ImportState.Discover -> DiscoverCard(
                    s,
                    onDiscover = vm::discover,
                    onDiscoverWithSignIn = vm::discoverWithSignIn,
                    onCancelSignIn = vm::cancelDiscoverSignIn,
                    onSignInCode = vm::completeSignInWithCode,
                    onFailed = vm::discoverFailed,
                    onCancel = vm::reset,
                )
                is ImportState.Omni -> OmniCard(s, onAccount = vm::omniAccount, onServiceAccount = vm::omniServiceAccount, onCancel = vm::reset)
                is ImportState.Validating -> s.signIn?.let { SignInProgressCard(it) } ?: Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator()
                }
                is ImportState.Added -> SignInFailedCard(s.failed, onDone = vm::finishAdded)
                ImportState.Saved -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator()
                }
                else -> SourcePicker(
                    source = source,
                    error = (s as? ImportState.Invalid)?.let { invalid -> invalid.messageRes?.let { stringResource(it) } ?: invalid.message },
                    pasted = pasted,
                    onPasted = { pasted = it },
                    form = form,
                    onForm = { form = it },
                    onSubmitForm = vm::submitForm,
                    onSource = { source = it },
                    onYaml = vm::submit,
                    onDemo = vm::startDemo,
                    onDiscover = vm::startDiscovery,
                    onNewCluster = onNewCluster,
                    // A restore replaces every cluster: offered when there is none yet.
                    restore = if (firstRun) ({ RestoreBackupButton(onRestored = onImported) }) else null,
                    // The paste, QR or form view follows a back swipe to the drop zone.
                    modifier = Modifier.predictiveBackPreview(back),
                )
            }
        }
    }
}

@Composable
private fun PreviewCard(
    preview: ImportState.Preview,
    adding: Boolean,
    onRename: (Int, String) -> Unit,
    onReplace: (Int, Boolean) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val summary = preview.summary
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.import_valid), style = MaterialTheme.typography.titleLarge)
        summary.contexts.forEachIndexed { index, ctx ->
            IchorCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    val name = if (ctx.name == summary.current) stringResource(R.string.import_context_current, ctx.name) else ctx.name
                    Text(name, style = MaterialTheme.typography.titleMedium)
                    InfoRow(stringResource(R.string.common_label_endpoints), ctx.endpoints.joinToString("\n"), mono = true)
                    val noNodes = stringResource(if (ctx.omni) R.string.import_nodes_omni else R.string.import_nodes_endpoints)
                    InfoRow(stringResource(R.string.common_label_nodes), if (ctx.nodes.isEmpty()) noNodes else "${ctx.nodes.size}")
                    if (ctx.omni) {
                        InfoRow(stringResource(R.string.import_omni_cluster), ctx.cluster)
                        InfoRow(stringResource(R.string.import_omni_identity), ctx.identity, mono = true)
                    } else {
                        InfoRow(stringResource(R.string.common_label_roles), ctx.roles.joinToString())
                        InfoRow(stringResource(R.string.common_label_cert_expires), certExpiry(ctx.certNotAfter))
                    }
                    if (index in preview.locked) AllowanceNotice(R.string.pro_import_locked_added)
                    preview.conflicts.firstOrNull { it.index == index }?.let { conflict ->
                        NameConflict(
                            name = ctx.name,
                            conflict = conflict,
                            choice = preview.choices.firstOrNull { it.index == index } ?: ImportChoice(index),
                            taken = index in preview.takenNames,
                            onRename = { onRename(index, it) },
                            onReplace = { onReplace(index, it) },
                        )
                    }
                }
            }
        }
        // The clusters already imported stay: say what this import does to them.
        if (adding) Text(stringResource(R.string.import_adds_cluster), style = MaterialTheme.typography.bodyMedium)
        preview.error?.let { Text(it, color = LocalStatusColors.current.bad, style = MaterialTheme.typography.bodyMedium) }
        MutedText(stringResource(R.string.import_stored_encrypted))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IchorOutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.common_cancel)) }
            IchorButton(onClick = onConfirm, enabled = preview.canImport, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.import_import))
            }
        }
        Box(Modifier.height(8.dp))
    }
}

/**
 * A context named like a stored cluster: it is never overwritten silently. The user names
 * it (the suggested free name by default) or, for the same cluster, replaces the stored one.
 */
@Composable
internal fun NameConflict(
    name: String,
    conflict: ImportConflict,
    choice: ImportChoice,
    taken: Boolean,
    onRename: (String) -> Unit,
    onReplace: (Boolean) -> Unit,
) {
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.import_name_conflict, name),
            color = LocalStatusColors.current.warn,
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            value = choice.name,
            onValueChange = onRename,
            enabled = !choice.replace,
            singleLine = true,
            label = { Text(stringResource(R.string.import_name_as)) },
            placeholder = { Text(conflict.suggested) },
            isError = taken,
            supportingText = if (taken) {
                { Text(stringResource(R.string.import_name_taken)) }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        conflict.sameAs?.let { same ->
            val label = stringResource(R.string.import_name_replace_a11y, same)
            Row(
                Modifier.fillMaxWidth()
                    .semantics { contentDescription = label }
                    .toggleable(value = choice.replace, role = Role.Switch, onValueChange = onReplace),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.import_name_replace, same),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                IchorSwitch(checked = choice.replace, onCheckedChange = null)
            }
        }
    }
}

@Composable
fun certExpiry(notAfter: Long): String {
    val days = daysUntil(notAfter).toInt()
    return if (days < 0) {
        pluralStringResource(R.plurals.common_cert_expired_days_ago, -days, -days)
    } else {
        pluralStringResource(R.plurals.common_cert_in_days, days, days)
    }
}

@Composable
private fun app(): TalosApp = LocalContext.current.applicationContext as TalosApp
