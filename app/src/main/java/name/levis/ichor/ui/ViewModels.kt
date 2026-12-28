package name.levis.ichor.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import name.levis.ichor.TalosApp
import name.levis.ichor.data.MaskScoped
import name.levis.ichor.data.NetStatus
import name.levis.ichor.data.TalosRepository
import name.levis.ichor.model.ReadProgress
import name.levis.ichor.model.pollReadProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

val CreationExtras.app: TalosApp get() = this[APPLICATION_KEY] as TalosApp

inline fun <reified VM : ViewModel> factory(crossinline create: CreationExtras.() -> VM) =
    viewModelFactory { initializer { create() } }

/** A ViewModel that loads one value and supports refresh while keeping stale data visible. */
abstract class LoadingViewModel<T> : ViewModel() {
    private val _state = MutableStateFlow<UiState<T>>(UiState.Loading)

    /**
     * Whether the first [fetch] starts by itself when a screen starts collecting [state]. False
     * for a read that waits on something (a tap, a permission): the screen calls [refresh] then.
     */
    protected open val loadsOnOpen: Boolean = true

    /** Whether [refresh] ran once: the first collection of [state] then starts nothing. */
    private var started = false

    /** Collecting it starts the first read (see [loadsOnOpen]), so no screen has to remember to. */
    val state: StateFlow<UiState<T>> = StartingStateFlow(_state.asStateFlow()) { if (loadsOnOpen && !started) refresh() }
    private var job: Job? = null

    private val _settled = MutableStateFlow(0)
    /** Bumped each time a [fetch] ended, well or not: what follows the data live starts over then. */
    protected val settled: StateFlow<Int> = _settled.asStateFlow()

    protected abstract suspend fun fetch(): T

    /** Last cached value to show instantly while [fetch] runs (stale-while-revalidate). */
    protected open fun cached(): TalosRepository.Timed<T>? = null

    /**
     * What the last background check saw, shown (marked as such) when [cached] has nothing,
     * instead of a skeleton: never kept as a result, replaced by the last known or fresh value.
     */
    protected open fun seed(): TalosRepository.Timed<T>? = null

    /**
     * Whether a failed refresh leaves the data on screen, marked with the error, instead of
     * an error box. Only where the screen shows [name.levis.ichor.ui.components.DataFreshness],
     * which tells the user the data could not be refreshed.
     */
    protected open val keepsDataOnFailure: Boolean = false

    /**
     * Emits when [cached] may have something new: the last known state was read from disk,
     * which can finish after a refresh started with nothing to show.
     */
    protected open val restores: Flow<*>? = null
    private var watch: Job? = null

    /** Whether the data on screen is a part [showPartial] put there, not a finished [fetch]. */
    private var partial = false

    /**
     * How far a slow [fetch] got (Go ReadProgress), for a screen that overrides it: polled
     * while nothing is on screen, so the user sees the steps instead of a bare skeleton.
     */
    protected open val progressReader: (suspend () -> ReadProgress)? = null
    private val _progress = MutableStateFlow<ReadProgress?>(null)
    /** The running read's progress while the screen waits on it, null otherwise. */
    val readProgress: StateFlow<ReadProgress?> = _progress.asStateFlow()
    private var progressPoll: Job? = null

    /** Follows the screenshot mode switches once something was loaded (see [forgetMasked]). */
    private var maskWatch: Job? = null
    private val mask = MaskScoped()

    /**
     * What was read under the previous screenshot mode setting never stays, even with the screen
     * in the back stack: dropped when a switch starts, read again once it is over.
     */
    private fun forgetMasked(switching: Boolean) {
        job?.cancel()
        watch?.cancel()
        progressPoll?.cancel()
        _progress.value = null
        partial = false
        _state.value = UiState.Loading
        if (!switching) refresh(reset = true)
    }

    /** The app's network since app start, null in a view model built without it (unit tests). */
    protected open val network: Flow<NetStatus>? = null

    /** Retries a read that failed while the phone had no network, once [network] is back. */
    protected fun retryWhenOnline(net: Flow<NetStatus>) =
        viewModelScope.launch {
            net.collect { status ->
                val state = _state.value
                val failed = state is UiState.Failed || (state is UiState.Loaded && state.error != null)
                if (status is NetStatus.Online && failed) refresh()
            }
        }

    /** [reset] drops the current data first, e.g. when the data source (context) changed. */
    fun refresh(reset: Boolean = false) {
        network?.let { if (job == null) retryWhenOnline(it) }
        started = true
        if (maskWatch == null) maskWatch = mask.watch(viewModelScope, ::forgetMasked)
        job?.cancel()
        watch?.cancel()
        partial = false
        val previous = _state.value
        _state.value = when {
            !reset && previous is UiState.Loaded -> previous.copy(refreshing = true)
            else -> cached()?.let { UiState.Loaded(it.value, refreshing = true, fetchedAt = it.at) }
                ?: seed()?.let { UiState.Loaded(it.value, refreshing = true, fetchedAt = it.at, fromMonitor = true) }
                ?: UiState.Loading
        }
        if ((_state.value as? UiState.Loaded)?.fromMonitor != false) watch = watchRestores()
        progressPoll?.cancel()
        _progress.value = null
        val reader = progressReader
        if (reader != null && _state.value is UiState.Loading) {
            progressPoll = viewModelScope.launch { pollReadProgress(reader, emit = { _progress.value = it }) }
        }
        job = viewModelScope.launch {
            _state.value = try {
                UiState.Loaded(fetch()).also { partial = false }
            } catch (e: CancellationException) {
                throw e // superseded by a newer refresh: don't report it as a failure
            } catch (e: Throwable) {
                if (keepsDataOnFailure) {
                    // Keep what is on screen; the last known value may have been restored meanwhile.
                    _state.value.refreshFailed(e.uiText(), cached()?.let { it.value to it.at })
                } else {
                    UiState.Failed(e.uiText())
                }
            }
            progressPoll?.cancel()
            _progress.value = null
            _settled.value++
        }
    }

    /**
     * For a [fetch] that arrives in parts (a list loaded page by page): shows [value] while
     * nothing else is on screen. Data already there (the previous load, the last known one)
     * stays until [fetch] returns (L12: a refresh keeps the old rows).
     */
    protected fun showPartial(value: T) {
        val current = _state.value
        if (current is UiState.Loading || partial && current is UiState.Loaded) {
            _state.value = UiState.Loaded(value, refreshing = true)
            partial = true
        }
    }

    /**
     * Replaces the data on screen with [transform] of it (a change seen live), fresh as of now;
     * nothing while none is on screen. A refresh in flight replaces it when it completes.
     */
    protected fun updateLoaded(transform: (T) -> T) {
        // A seed is not the cluster's data: a live change on it would pass it off as fresh.
        val current = (_state.value as? UiState.Loaded)?.takeUnless { it.fromMonitor } ?: return
        _state.value = current.copy(data = transform(current.data), fetchedAt = System.currentTimeMillis(), error = null)
    }

    /**
     * Replaces the data on screen, [expected], with [value] (a page loaded on scroll), or
     * marks it with [error]; nothing, and false, when a refresh replaced it meanwhile.
     */
    protected fun replaceLoaded(expected: T, value: T, error: UiText? = null): Boolean {
        val current = _state.value
        if (current !is UiState.Loaded || current.data !== expected || current.refreshing) return false
        _state.value = current.copy(data = value, error = error)
        return true
    }

    /** Until something is on screen, shows the last known value as soon as it was read from disk. */
    private fun watchRestores(): Job? = restores?.let { flow ->
        viewModelScope.launch {
            flow.collect {
                val restored = cached() ?: return@collect
                _state.value = _state.value.orRestored(restored.value to restored.at, keepsDataOnFailure)
            }
        }
    }
}

/** [flow], which runs [start] each time it is collected (reading its value runs nothing). */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class StartingStateFlow<T>(private val flow: StateFlow<T>, private val start: () -> Unit) : StateFlow<T> by flow {
    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        start()
        flow.collect(collector)
    }
}
