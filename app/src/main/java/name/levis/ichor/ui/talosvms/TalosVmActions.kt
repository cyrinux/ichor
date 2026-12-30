package name.levis.ichor.ui.talosvms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import name.levis.ichor.R
import name.levis.ichor.data.TalosRepository
import name.levis.ichor.model.ContextSummary
import name.levis.ichor.model.Feature
import name.levis.ichor.model.TalosVm
import name.levis.ichor.model.TalosVmAction
import name.levis.ichor.model.allows
import name.levis.ichor.ui.KeyedActions
import name.levis.ichor.ui.UiText
import name.levis.ichor.ui.components.ConfirmDialog
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.ResultToasts
import name.levis.ichor.ui.components.RoleNotice
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.ui.design.IchorOutlinedButton
import name.levis.ichor.ui.node.HostnameConfirmDialog
import name.levis.ichor.ui.uiText

/** A power action of a Talos VM as the sheet asks it: the verb, and whether it skips the guest. */
data class TalosVmPower(val action: TalosVmAction, val force: Boolean = false)

/** Outcome of [power] on the VM [target] ("node/name"), or the error. */
data class TalosVmActionOutcome(val power: TalosVmPower, val target: String, val vm: String, val error: UiText?)

/**
 * Start, stop and reboot of Talos VMs, run in [scope] (a ViewModel's); never retried. [onChanged]
 * runs after one went through: the list follows the VM's new state.
 */
class TalosVmActions(
    private val scope: CoroutineScope,
    private val talos: TalosRepository,
    private val onChanged: () -> Unit,
) {
    private val actions = KeyedActions<TalosVmActionOutcome>(scope)

    /** Keys ("node/name") of the VMs with an action in flight. */
    val busy: StateFlow<Set<String>> get() = actions.busy
    val results: Flow<TalosVmActionOutcome> get() = actions.results

    fun run(node: String, vm: TalosVm, power: TalosVmPower) {
        val key = "$node/${vm.name}"
        actions.launch(key, { talos.nodeVmAction(node, vm.name, power.action, power.force) }, {
            TalosVmActionOutcome(power, key, vm.name, it.exceptionOrNull()?.uiText())
        }, onChanged)
    }
}

/** A toast for each outcome of [results]. */
@Composable
fun TalosVmResultToasts(results: Flow<TalosVmActionOutcome>) = ResultToasts(results) { context, r ->
    val verb = context.getString(r.power.label)
    val text = r.error?.resolve(context)?.let { context.getString(R.string.vm_action_failed, verb, r.vm, it) }
        ?: context.getString(R.string.vm_action_requested, verb, r.vm)
    text to (r.error != null)
}

/** The button label of a power action. */
val TalosVmPower.label: Int
    get() = when (action) {
        TalosVmAction.START -> R.string.vm_start
        TalosVmAction.STOP -> if (force) R.string.talos_vm_force_stop else R.string.vm_stop
        TalosVmAction.REBOOT -> if (force) R.string.power_force_reboot else R.string.power_reboot
    }

private val SHOWN = listOf(
    TalosVmPower(TalosVmAction.START),
    TalosVmPower(TalosVmAction.STOP),
    TalosVmPower(TalosVmAction.REBOOT),
    TalosVmPower(TalosVmAction.STOP, force = true),
    TalosVmPower(TalosVmAction.REBOOT, force = true),
)

/**
 * The power buttons in a wrapping row: enabled when the VM's state allows and [cluster]'s
 * talosconfig role may (os:operator); the hint that start and stop last until the node reboots,
 * and the role notice when the role is too low.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TalosVmActionRow(vm: TalosVm, cluster: ContextSummary?, busy: Boolean, onAction: (TalosVmPower) -> Unit) {
    val canPower = cluster?.allows(Feature.POWER) == true
    SectionTitle(stringResource(R.string.vm_actions), Modifier.padding(top = 8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SHOWN.forEach { power ->
            IchorOutlinedButton(onClick = { onAction(power) }, enabled = canPower && !busy && vm.allows(power.action)) {
                Text(stringResource(power.label))
            }
        }
    }
    MutedText(stringResource(R.string.talos_vm_until_node_reboot))
    if (busy) MutedText(stringResource(R.string.vm_action_running))
    if (!canPower && cluster != null) RoleNotice(Feature.POWER, cluster, Modifier.padding(top = 8.dp))
}

/** Start, stop and reboot ask plainly; a forced stop or reboot asks for the VM's name typed. */
@Composable
fun TalosVmConfirm(vm: TalosVm, power: TalosVmPower, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val verb = stringResource(power.label)
    val title = stringResource(R.string.vm_confirm_title, verb, vm.name)
    val text = stringResource(
        when (power.action) {
            TalosVmAction.START -> R.string.talos_vm_start_text
            TalosVmAction.STOP -> if (power.force) R.string.talos_vm_force_stop_text else R.string.talos_vm_stop_text
            TalosVmAction.REBOOT -> if (power.force) R.string.talos_vm_force_reboot_text else R.string.talos_vm_reboot_text
        },
    )
    if (power.force) {
        HostnameConfirmDialog(
            title = title,
            hostname = vm.name,
            confirmLabel = verb,
            emphasized = true,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
        ) { Text(text) }
    } else {
        ConfirmDialog(
            title = title,
            text = text,
            confirm = verb,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            destructive = power.action != TalosVmAction.START,
        )
    }
}
