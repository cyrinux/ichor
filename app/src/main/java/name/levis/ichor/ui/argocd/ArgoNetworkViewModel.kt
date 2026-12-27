package name.levis.ichor.ui.argocd

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import name.levis.ichor.data.GitOpsRepository
import name.levis.ichor.model.ArgoApp
import name.levis.ichor.model.NetMap
import name.levis.ichor.ui.UiState
import name.levis.ichor.ui.refreshFailed
import name.levis.ichor.ui.uiText

/**
 * The network view of one app detail: loaded when the section first shows, then again each
 * time the app itself reloads (pull to refresh, the polling while a sync runs). A reload never
 * interrupts one in flight, so a slow cluster still gets an answer between two polls.
 */
class ArgoNetworkViewModel(private val gitOps: GitOpsRepository) : ViewModel() {
    private val _state = MutableStateFlow<UiState<NetMap>>(UiState.Loading)
    val state: StateFlow<UiState<NetMap>> = _state.asStateFlow()
    private var job: Job? = null
    private var source: Any? = null

    /** Loads [app]'s graph once per [key] (when the app was fetched); the data on screen stays meanwhile. */
    fun load(app: ArgoApp, key: Any) {
        if (key == source) return
        source = key
        if (job?.isActive == true) return
        fetch(app)
    }

    /** Reads [app]'s graph again (Retry after a failed read, a pod deleted), unless a read is under way. */
    fun retry(app: ArgoApp) {
        if (job?.isActive == true) return
        fetch(app)
    }

    private fun fetch(app: ArgoApp) {
        job = viewModelScope.launch {
            _state.value = try {
                UiState.Loaded(gitOps.argoNetwork(app))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value.refreshFailed(e.uiText())
            }
        }
    }
}
