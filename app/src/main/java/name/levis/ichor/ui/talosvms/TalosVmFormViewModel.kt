package name.levis.ichor.ui.talosvms

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import name.levis.ichor.R
import name.levis.ichor.data.MachineConfigRepository
import name.levis.ichor.model.TalosVmForm
import name.levis.ichor.model.TalosVmFormField
import name.levis.ichor.model.TalosVmOptions
import name.levis.ichor.model.talosVmProblemsByField
import name.levis.ichor.ui.LoadingViewModel
import name.levis.ichor.ui.UiText
import name.levis.ichor.ui.uiText

/** Where the form's check stands: running, what Go found wrong (by field), or a refusal. */
data class TalosVmFormCheck(
    val busy: Boolean = false,
    val problems: Map<TalosVmFormField, List<String>> = emptyMap(),
    /** A refusal that is not about a field: the call failed, or the node has the VM as it is. */
    val message: UiText? = null,
)

/**
 * The New and Edit sheet of a Talos VM on [node] (os:admin): what the node offers, the form
 * (a new VM's defaults, or [editing]'s current form), and its check by the Go core before the
 * machine config editor gets it. Nothing is applied here.
 */
class TalosVmFormViewModel(
    private val configs: MachineConfigRepository,
    private val node: String,
    private val editing: String?,
) : LoadingViewModel<TalosVmOptions>() {
    private val _form = MutableStateFlow<TalosVmForm?>(null)

    /** Null until the options are read. */
    val form: StateFlow<TalosVmForm?> = _form.asStateFlow()

    private val _check = MutableStateFlow(TalosVmFormCheck())
    val check: StateFlow<TalosVmFormCheck> = _check.asStateFlow()

    private var checking: Job? = null

    override suspend fun fetch(): TalosVmOptions = configs.vmOptions(node).also { options ->
        if (_form.value == null) _form.value = editing?.let { options.forms[it] } ?: TalosVmForm.new(options)
    }

    /** One change to the form; what Go said about the previous one no longer holds. */
    fun update(change: (TalosVmForm) -> TalosVmForm) {
        val current = _form.value ?: return
        checking?.cancel()
        _form.value = change(current)
        _check.value = TalosVmFormCheck()
    }

    /**
     * Asks the Go core to build and check the form against the node's config; [onReady] gets
     * the form once it makes a change, which the machine config editor then reviews and tries.
     */
    fun review(onReady: (TalosVmForm) -> Unit) {
        val form = _form.value ?: return
        if (_check.value.busy) return
        _check.value = TalosVmFormCheck(busy = true)
        checking = viewModelScope.launch {
            try {
                val result = configs.vmConfigDraft(node, form)
                if (_form.value != form) return@launch // changed meanwhile
                _check.value = when {
                    result.problems.isNotEmpty() -> TalosVmFormCheck(problems = talosVmProblemsByField(result.problems))
                    result.same -> TalosVmFormCheck(message = UiText.Res(R.string.talos_vm_form_same))
                    else -> TalosVmFormCheck().also { onReady(form) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _check.update { TalosVmFormCheck(message = e.uiText()) }
            }
        }
    }
}
