package name.levis.ichor.ui.pod

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import name.levis.ichor.data.KubeRepository
import name.levis.ichor.model.KubePod
import name.levis.ichor.model.LogEntry
import name.levis.ichor.model.LogFilter
import name.levis.ichor.model.POD_LOG_TAIL
import name.levis.ichor.model.containersToChoose
import name.levis.ichor.model.toEntries
import name.levis.ichor.ui.UiState
import name.levis.ichor.ui.cancellableCatching
import name.levis.ichor.ui.uiText

/** What the log sheet shows: the current or [previous] run of [container] ("" for the only one). */
data class PodLogQuery(val container: String = "", val previous: Boolean = false, val filter: LogFilter = LogFilter())

/** A pod log read once: [text] as received, [entries] its lines without escapes, with their colours. */
data class PodLogSnapshot(val text: String, val entries: List<LogEntry>)

/**
 * The log of the pod the sheet shows ([open]), through the Kubernetes API; for a pod with
 * several containers, the one picked. One for every pod: [close] drops the text.
 */
class PodLogViewModel(private val kube: KubeRepository) : ViewModel() {
    private var pod: KubePod? = null

    private val _query = MutableStateFlow(PodLogQuery())
    val query: StateFlow<PodLogQuery> = _query.asStateFlow()

    private val _containers = MutableStateFlow<List<String>>(emptyList())
    /** The containers to pick from; empty for a pod with one container. */
    val containers: StateFlow<List<String>> = _containers.asStateFlow()

    private val _detail = MutableStateFlow<KubePod?>(null)
    /**
     * The pod with its containers and last termination: read in full when the list's row
     * lacks them (a Table row of a large cluster); the row itself if that fails.
     */
    val detail: StateFlow<KubePod?> = _detail.asStateFlow()

    private val _state = MutableStateFlow<UiState<PodLogSnapshot>>(UiState.Loading)
    val state: StateFlow<UiState<PodLogSnapshot>> = _state.asStateFlow()
    private var job: Job? = null

    /**
     * Shows [pod]'s log, of its previous run when [previous]; with several containers, the first
     * one until another is picked.
     */
    fun open(pod: KubePod, previous: Boolean = false) {
        job?.cancel()
        this.pod = pod
        _detail.value = pod
        if (pod.containerNames.isNotEmpty()) return start(pod, previous)
        _state.value = UiState.Loading
        job = viewModelScope.launch {
            val full = cancellableCatching { kube.pod(pod.namespace, pod.name) }.getOrNull() ?: pod
            this@PodLogViewModel.pod = full
            _detail.value = full
            start(full, previous)
        }
    }

    private fun start(pod: KubePod, previous: Boolean) {
        val names = pod.containerNames.takeIf { it.size > 1 }.orEmpty()
        _containers.value = names
        load(PodLogQuery(container = names.firstOrNull().orEmpty(), previous = previous))
    }

    /** Forgets the log (it can be large) once the sheet is gone. */
    fun close() {
        job?.cancel()
        pod = null
        _detail.value = null
        _state.value = UiState.Loading
        _containers.value = emptyList()
        _query.value = PodLogQuery()
    }

    fun load(query: PodLogQuery = _query.value) {
        val pod = pod ?: return
        job?.cancel()
        _query.value = query
        _state.value = UiState.Loading
        job = viewModelScope.launch {
            val outcome = cancellableCatching { kube.podLogs(pod, query.container, query.previous, POD_LOG_TAIL, query.filter) }
            val choices = outcome.exceptionOrNull()?.message?.let(::containersToChoose).orEmpty()
            // Several containers the pod list did not name (older core): the API names them.
            if (query.container.isEmpty() && choices.isNotEmpty()) {
                _containers.value = choices
                load(query.copy(container = choices.first()))
                return@launch
            }
            _state.value = outcome.fold(
                // Parsed off the main thread, in one core call: escapes out, colours kept as spans.
                onSuccess = { UiState.Loaded(PodLogSnapshot(it, kube.parseLogText(it).toEntries())) },
                onFailure = { UiState.Failed(it.uiText()) },
            )
        }
    }

    /** [text] without its ANSI escapes: what Copy and Share hand out. */
    suspend fun plainText(text: String): String = kube.stripLogEscapes(text)
}
