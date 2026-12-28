package name.levis.ichor.ui.dataservices

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import name.levis.ichor.data.DataServicesRepository
import name.levis.ichor.model.GarageInstance
import name.levis.ichor.model.GarageNode
import name.levis.ichor.model.GarageWorkerNode
import name.levis.ichor.ui.UiText
import name.levis.ichor.ui.uiText

/** How often the open sheet reads the node's workers again, to draw how its queues move. */
private const val WORKERS_REFRESH_MS = 15_000L

/** Queue reads kept per worker: ten minutes at [WORKERS_REFRESH_MS]. */
private const val WORKERS_SAMPLES = 40

/** The workers sheet of one Garage [node]. */
data class GarageWorkersState(
    val instance: GarageInstance,
    val node: GarageNode,
    val workers: GarageWorkerNode? = null,
    /** By worker ID: (epoch ms, queue length) since the sheet opened, oldest first. */
    val queues: Map<Long, List<Pair<Long, Long>>> = emptyMap(),
    /** The last read failed (the workers, if any, are the previous ones). */
    val error: UiText? = null,
    val loading: Boolean = true,
)

/**
 * The workers of the Garage node the user opened, read in [scope] (a ViewModel's) when the
 * sheet opens and every [WORKERS_REFRESH_MS] while it stays open: never on a refresh.
 */
class GarageWorkersActions(
    private val scope: CoroutineScope,
    private val dataServices: DataServicesRepository,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _sheet = MutableStateFlow<GarageWorkersState?>(null)
    /** The open sheet, null when closed. */
    val sheet: StateFlow<GarageWorkersState?> = _sheet.asStateFlow()
    private var job: Job? = null

    fun open(instance: GarageInstance, node: GarageNode) {
        _sheet.value = GarageWorkersState(instance, node)
        start()
    }

    fun close() {
        job?.cancel()
        _sheet.value = null
    }

    /** Reads again now, keeping the samples. */
    fun reload() {
        if (_sheet.value != null) start()
    }

    private fun start() {
        job?.cancel()
        job = scope.launch {
            while (isActive) {
                read()
                delay(WORKERS_REFRESH_MS)
            }
        }
    }

    private suspend fun read() {
        val current = _sheet.value ?: return
        _sheet.update { it?.copy(loading = true, error = null) }
        try {
            val workers = dataServices.garageWorkers(current.instance, current.node.id)
            val at = now()
            _sheet.update { it?.copy(workers = workers, queues = sampled(it.queues, workers, at), loading = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _sheet.update { it?.copy(error = e.uiText(), loading = false) }
        }
    }
}

/** [queues] with the queue of every worker of [workers] read at [at]; a worker gone drops out. */
internal fun sampled(queues: Map<Long, List<Pair<Long, Long>>>, workers: GarageWorkerNode, at: Long): Map<Long, List<Pair<Long, Long>>> =
    workers.workers.filter { it.queue >= 0 }.associate { w ->
        w.id to ((queues[w.id].orEmpty()) + (at to w.queue)).takeLast(WORKERS_SAMPLES)
    }
