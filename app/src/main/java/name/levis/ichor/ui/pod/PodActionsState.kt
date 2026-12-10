package name.levis.ichor.ui.pod

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import name.levis.ichor.data.KubeRepository
import name.levis.ichor.model.KubePod
import name.levis.ichor.ui.UiText
import name.levis.ichor.ui.cancellableCatching
import name.levis.ichor.ui.uiText

/** Outcome of a pod deletion, shown once. */
data class DeleteResult(val pod: KubePod, val error: UiText?)

/**
 * Pod deletions in [scope] (a ViewModel's): those in flight ([deleting]) and their outcome,
 * shown once ([results]). [onDeleted] runs after a success.
 */
class PodDeletions(private val scope: CoroutineScope, private val kube: KubeRepository, private val onDeleted: (KubePod) -> Unit) {
    private val _deleting = MutableStateFlow<Set<String>>(emptySet())
    /** Keys of the pods whose deletion is in flight. */
    val deleting: StateFlow<Set<String>> = _deleting.asStateFlow()

    private val _results = Channel<DeleteResult>(Channel.BUFFERED)
    val results: Flow<DeleteResult> = _results.receiveAsFlow()

    fun delete(pod: KubePod) {
        if (pod.key in _deleting.value) return
        _deleting.update { it + pod.key }
        scope.launch {
            val outcome = cancellableCatching { kube.deletePod(pod) }
            _deleting.update { it - pod.key }
            _results.send(DeleteResult(pod, outcome.exceptionOrNull()?.uiText()))
            if (outcome.isSuccess) onDeleted(pod)
        }
    }
}

/** A pod a surface asks about; [pod] when the list has it (the core then does not read it again), null to read it. */
data class PodRef(val namespace: String, val name: String, val pod: KubePod? = null) {
    val key: String get() = "$namespace/$name"

    /** The pod as known so far: [pod], else only its name. */
    val known: KubePod get() = pod ?: KubePod(namespace, name)
}

/** The pod sheet that is open: [ref], on [mode]. */
data class PodSheetOpen(val ref: PodRef, val mode: PodSheetMode)

/** The deletions of every pod surface, kept above the screens: a list refreshes on [deleted]. */
class PodActionsViewModel(kube: KubeRepository) : ViewModel() {
    private val _deleted = MutableSharedFlow<KubePod>(extraBufferCapacity = DELETED_BUFFER)
    /** Each pod deleted, once: the lists showing it read again. */
    val deleted: SharedFlow<KubePod> = _deleted.asSharedFlow()

    val deletions = PodDeletions(viewModelScope, kube) { _deleted.tryEmit(it) }

    private companion object {
        const val DELETED_BUFFER = 8
    }
}

/**
 * The one pod component's state ([PodActionsHost]): the pod whose sheet is open, whose actions
 * menu is open, whose deletion awaits its confirmation. Every pod surface goes through it
 * ([LocalPodActions]) rather than building its own sheet or menu.
 */
@Stable
class PodActions internal constructor(private val vm: PodActionsViewModel) {
    var sheet by mutableStateOf<PodSheetOpen?>(null)
        private set
    var menu by mutableStateOf<PodRef?>(null)
        private set
    var confirm by mutableStateOf<KubePod?>(null)
        private set

    // Sheets of the screens (a workload's pods) to close before navigating away.
    private var closers: List<() -> Unit> = emptyList()

    /** Keys of the pods whose deletion is in flight. */
    val deleting: StateFlow<Set<String>> get() = vm.deletions.deleting

    /** Each pod deleted, once. */
    val deleted: SharedFlow<KubePod> get() = vm.deleted

    internal val results: Flow<DeleteResult> get() = vm.deletions.results

    /** Opens the pod sheet of [name] in [namespace] on [mode] (its log by default); [pod] when the list has it. */
    fun open(namespace: String, name: String, pod: KubePod? = null, mode: PodSheetMode = PodSheetMode.LOGS) {
        menu = null
        sheet = PodSheetOpen(PodRef(namespace, name, pod), mode)
    }

    /** Opens the pod's actions menu (the whole catalogue). */
    fun menu(namespace: String, name: String, pod: KubePod? = null) {
        menu = PodRef(namespace, name, pod)
    }

    /** Opens the pod sheet on its log. */
    fun logs(namespace: String, name: String, pod: KubePod? = null) = open(namespace, name, pod)

    /** Asks to delete [pod]: its confirmation first. */
    fun delete(pod: KubePod) {
        confirm = pod
    }

    /** Closes [close] (a sheet listing pods) whenever a pod action navigates away; the returned function stops it. */
    fun closeOnNavigate(close: () -> Unit): () -> Unit {
        closers = closers + close
        return { closers = closers - close }
    }

    internal fun closeSheet() {
        sheet = null
    }

    internal fun closeMenu() {
        menu = null
    }

    internal fun cancelDelete() {
        confirm = null
    }

    internal fun confirmDelete(pod: KubePod) {
        confirm = null
        vm.deletions.delete(pod)
    }

    /** A pod is gone: its sheet and menu close. */
    internal fun forget(pod: KubePod) {
        if (sheet?.ref?.key == pod.key) sheet = null
        if (menu?.key == pod.key) menu = null
    }

    /** Before a navigation: every sheet that would stay above the next screen closes. */
    internal fun closeAll() {
        menu = null
        sheet = null
        closers.forEach { it() }
    }
}

/** The pod component of the screen; null where none is composed (a preview). */
val LocalPodActions = staticCompositionLocalOf<PodActions?> { null }
