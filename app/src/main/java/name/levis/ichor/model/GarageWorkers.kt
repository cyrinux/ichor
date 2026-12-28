package name.levis.ichor.model

import kotlinx.serialization.Serializable

// Mirrors go/ichorgo/kube_garage_workers.go: one Garage node's background workers, read when
// the node is opened.

@Serializable
data class GarageWorkerNode(
    val id: String = "",
    /** The node did not answer. */
    val error: String = "",
    /** Failing first, then busy, then by ID. */
    val workers: List<GarageWorker> = emptyList(),
)

@Serializable
data class GarageWorker(
    val id: Long = 0,
    val name: String = "",
    /** The metadata table of a table worker, "" otherwise. */
    val table: String = "",
    /** merkle, sync, gc, queue, resync, scrub, lifecycle, repair or other. */
    val kind: String = "",
    /** busy, throttled, idle, done or unknown. */
    val state: String = "",
    val throttleSecs: Double = 0.0,
    val errors: Long = 0,
    val consecutiveErrors: Long = 0,
    val lastError: String = "",
    /** -1 when there was none. */
    val lastErrorSecs: Long = -1,
    /** -1 when Garage does not tell. */
    val tranquility: Long = -1,
    val queue: Long = -1,
    val persistentErrors: Long = -1,
    val progress: String = "",
    val freeform: List<String> = emptyList(),
) {
    val failing: Boolean get() = consecutiveErrors > 0
    val active: Boolean get() = state == "busy" || state == "throttled"

    /** Nothing to show beyond its name: idle, empty queue, no error ever. */
    val quiet: Boolean get() = !failing && !active && queue <= 0 && errors == 0L && progress.isEmpty()
}

/** One queue's change between two reads, per minute; null with a single read or none. */
fun queueRatePerMinute(samples: List<Pair<Long, Long>>): Double? {
    val first = samples.firstOrNull() ?: return null
    val last = samples.last()
    val minutes = (last.first - first.first) / 60_000.0
    return if (minutes > 0) (last.second - first.second) / minutes else null
}
