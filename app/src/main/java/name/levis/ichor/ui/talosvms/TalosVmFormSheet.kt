package name.levis.ichor.ui.talosvms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import name.levis.ichor.R
import name.levis.ichor.model.TalosVmForm
import name.levis.ichor.model.TalosVmFormField
import name.levis.ichor.model.TalosVmOptions
import name.levis.ichor.ui.UiState
import name.levis.ichor.ui.app
import name.levis.ichor.ui.asString
import name.levis.ichor.ui.components.LoadFailureRow
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.design.IchorButton
import name.levis.ichor.ui.design.IchorSwitch
import name.levis.ichor.ui.factory
import name.levis.ichor.ui.join.GCPDropdown
import name.levis.ichor.ui.theme.LocalStatusColors
import name.levis.ichor.util.formatBytes

/**
 * The New sheet (no [editing]) or the Edit sheet of [editing] for a Talos VM on [node] (os:admin):
 * name, CPUs and memory against the node's totals, hardware profile, wanted power state, serial
 * console, disks and network interfaces. Review asks the Go core to check the form against the
 * node's config; problems show under the field they concern (or at the top), and a form that
 * passes goes to [onReview]: the machine config editor reviews its diff and tries it. A node
 * without a storage pool gets one line saying so instead of the form.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TalosVmFormSheet(
    node: String,
    hostname: String,
    editing: String?,
    onReview: (TalosVmForm) -> Unit,
    onDismiss: () -> Unit,
    vm: TalosVmFormViewModel = viewModel(
        key = "talos-vm-form-$node-${editing.orEmpty()}",
        factory = factory { TalosVmFormViewModel(app.machineConfigRepository, node, editing) },
    ),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val form by vm.form.collectAsStateWithLifecycle()
    val check by vm.check.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                if (editing == null) stringResource(R.string.talos_vm_new) else stringResource(R.string.talos_vm_edit_title, editing),
                style = MaterialTheme.typography.titleMedium,
            )
            MutedText(hostname)
            when (val s = state) {
                UiState.Loading -> CircularProgressIndicator(Modifier.padding(16.dp).align(Alignment.CenterHorizontally))
                is UiState.Failed -> LoadFailureRow(s.message, onRetry = { vm.refresh() })
                is UiState.Loaded -> {
                    val current = form
                    when {
                        s.data.pools.isEmpty() -> MutedText(stringResource(R.string.talos_vm_form_no_pool))
                        current != null -> FormBody(s.data, current, editing, check, vm::update) { vm.review(onReview) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormBody(
    options: TalosVmOptions,
    form: TalosVmForm,
    editing: String?,
    check: TalosVmFormCheck,
    onChange: ((TalosVmForm) -> TalosVmForm) -> Unit,
    onReview: () -> Unit,
) {
    val problems = check.problems
    Problems(problems[TalosVmFormField.GENERAL].orEmpty())
    check.message?.let { MutedText(it.asString()) }
    val taken = editing == null && form.name.trim() in options.existing
    OutlinedTextField(
        value = form.name,
        onValueChange = { v -> onChange { it.copy(name = v) } },
        label = { Text(stringResource(R.string.talos_vm_form_name)) },
        singleLine = true,
        enabled = editing == null,
        isError = taken || problems.containsKey(TalosVmFormField.NAME),
        supportingText = if (taken) ({ Text(stringResource(R.string.talos_vm_form_name_taken)) }) else null,
        modifier = Modifier.fillMaxWidth(),
    )
    Problems(problems[TalosVmFormField.NAME].orEmpty())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(
            form.cpus, stringResource(R.string.talos_vm_form_cpus),
            total = options.cpus.takeIf { it > 0 }?.toString(), over = options.cpus > 0 && form.cpus > options.cpus,
            modifier = Modifier.weight(1f),
        ) { v -> onChange { it.copy(cpus = v) } }
        NumberField(
            form.memoryMiB, stringResource(R.string.talos_vm_form_memory),
            total = options.memoryBytes.takeIf { it > 0 }?.let { formatBytes(it) },
            over = options.memoryMiB > 0 && form.memoryMiB > options.memoryMiB,
            modifier = Modifier.weight(1f),
        ) { v -> onChange { it.copy(memoryMiB = v) } }
    }
    Problems(problems[TalosVmFormField.CPUS].orEmpty() + problems[TalosVmFormField.MEMORY].orEmpty())
    GCPDropdown(
        label = stringResource(R.string.talos_vms_profile),
        choices = listOf("" to stringResource(R.string.talos_vm_form_profile_default)) + options.profiles.map { it to it },
        selected = form.profile,
    ) { v -> onChange { it.copy(profile = v) } }
    Problems(problems[TalosVmFormField.PROFILE].orEmpty())
    SwitchRow(stringResource(R.string.talos_vm_form_running), form.running) { on ->
        onChange { it.copy(powerState = if (on) TalosVmForm.POWER_RUNNING else TalosVmForm.POWER_STOPPED) }
    }
    Problems(problems[TalosVmFormField.POWER].orEmpty())
    SwitchRow(stringResource(R.string.talos_vm_form_serial), form.serialConsole) { on -> onChange { it.copy(serialConsole = on) } }
    TalosVmDisksSection(options, form, problems[TalosVmFormField.DISKS].orEmpty(), onChange)
    TalosVmInterfacesSection(options, form, problems[TalosVmFormField.INTERFACES].orEmpty(), onChange)
    MutedText(stringResource(R.string.talos_vm_form_try_note), Modifier.padding(top = 8.dp))
    IchorButton(onClick = onReview, enabled = form.complete && !taken && !check.busy, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.talos_vm_form_review))
    }
}

/** A whole number field; [total] is what the node has, said under it (red when [over]). */
@Composable
internal fun NumberField(value: Long, label: String, total: String?, over: Boolean, modifier: Modifier = Modifier, onValue: (Long) -> Unit) {
    OutlinedTextField(
        value = if (value > 0) value.toString() else "",
        onValueChange = { text -> onValue(text.filter(Char::isDigit).take(MAX_DIGITS).toLongOrNull() ?: 0) },
        label = { Text(label) },
        singleLine = true,
        isError = over,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        supportingText = if (total != null) ({ Text(stringResource(R.string.talos_vm_form_of_node, total)) }) else null,
        modifier = modifier,
    )
}

private const val MAX_DIGITS = 9

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        IchorSwitch(checked = checked, onCheckedChange = onChange)
    }
}

/** The Go core's problems about one part of the form, in red under it. */
@Composable
internal fun Problems(problems: List<String>) {
    problems.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = LocalStatusColors.current.bad) }
}
