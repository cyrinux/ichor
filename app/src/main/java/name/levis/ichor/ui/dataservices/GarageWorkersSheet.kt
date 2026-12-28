package name.levis.ichor.ui.dataservices

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import name.levis.ichor.R
import name.levis.ichor.model.GarageWorker
import name.levis.ichor.model.ServiceHealth
import name.levis.ichor.model.queueRatePerMinute
import name.levis.ichor.ui.asString
import name.levis.ichor.ui.components.InlineError
import name.levis.ichor.ui.components.ResourceRow
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.ui.components.Tag
import name.levis.ichor.ui.components.localizedDuration
import name.levis.ichor.ui.design.IchorIconButton
import name.levis.ichor.ui.design.IchorTextButton
import name.levis.ichor.ui.theme.LocalStatusColors

/**
 * One Garage node's background workers, like `garage worker list`: the failing ones with their
 * last error, the running ones, those with work queued, the idle ones folded away. Each queue
 * draws how it moved since the sheet opened.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GarageWorkersSheet(state: GarageWorkersState, onReload: () -> Unit, onDismiss: () -> Unit) {
    var showIdle by rememberSaveable(state.node.id) { mutableStateOf(false) }
    val workers = state.workers?.workers.orEmpty()
    val failing = workers.filter { it.failing }
    val running = workers.filter { !it.failing && it.active }
    val queued = workers.filter { !it.failing && !it.active && !it.quiet }.sortedByDescending { it.queue }
    val idle = workers.filter { it.quiet }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            item { Header(state, onReload) }
            if (state.loading && state.workers == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            state.error?.let { item { InlineError(it.asString()) } }
            state.workers?.error?.takeIf { it.isNotEmpty() }?.let { item { InlineError(stringResource(R.string.garage_workers_unanswered, it)) } }
            if (state.workers != null && state.workers.error.isEmpty() && workers.isEmpty()) {
                item { Text(stringResource(R.string.garage_workers_none), style = MaterialTheme.typography.bodyMedium) }
            }
            section(R.string.garage_workers_failing, failing, state.queues)
            section(R.string.garage_workers_running, running, state.queues)
            section(R.string.garage_workers_queued, queued, state.queues)
            if (idle.isNotEmpty()) {
                item(key = "idle-toggle") {
                    IchorTextButton(onClick = { showIdle = !showIdle }) {
                        Text(
                            if (showIdle) stringResource(R.string.garage_workers_hide_idle)
                            else stringResource(R.string.garage_workers_show_idle, idle.size.toString()),
                        )
                    }
                }
                if (showIdle) items(idle, key = { "idle|${it.id}" }) { WorkerRow(it, emptyList()) }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(
    title: Int,
    workers: List<GarageWorker>,
    queues: Map<Long, List<Pair<Long, Long>>>,
) {
    if (workers.isEmpty()) return
    item(key = "title|$title") { SectionTitle(stringResource(title), Modifier.padding(top = 8.dp)) }
    workers.forEachIndexed { i, w ->
        item(key = "worker|$title|${w.id}") {
            if (i > 0) HorizontalDivider()
            WorkerRow(w, queues[w.id].orEmpty())
        }
    }
}

@Composable
private fun Header(state: GarageWorkersState, onReload: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.garage_workers_title, state.node.label), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.garage_workers_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IchorIconButton(onClick = onReload, enabled = !state.loading) { Icon(Icons.Outlined.Refresh, stringResource(R.string.data_services_refresh)) }
    }
    if (state.loading && state.workers != null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
}

/** A worker: its state, queue (with its trend), errors and last error. */
@Composable
private fun WorkerRow(worker: GarageWorker, samples: List<Pair<Long, Long>>) {
    val colors = LocalStatusColors.current
    val health = when {
        worker.consecutiveErrors >= WORKER_FAILING_RUNS -> ServiceHealth.CRITICAL
        worker.failing -> ServiceHealth.WARNING
        worker.active -> ServiceHealth.OK
        else -> ServiceHealth.IDLE
    }
    val rate = queueRatePerMinute(samples)
    val subtitle = listOfNotNull(
        stateLabel(worker),
        worker.takeIf { it.queue > 0 }?.let { stringResource(R.string.garage_workers_queue, count(it.queue)) },
        rate?.takeIf { kotlin.math.round(it) != 0.0 }?.let { stringResource(R.string.garage_workers_rate, signed(it)) },
        worker.takeIf { it.tranquility >= 0 }?.let { stringResource(R.string.garage_workers_tranquility, it.tranquility.toString()) },
        worker.takeIf { it.errors > 0 }?.let { stringResource(R.string.garage_workers_errors, count(it.errors), count(it.consecutiveErrors)) },
        worker.progress.ifEmpty { null },
    ).joinToString(" · ")
    ResourceRow(
        health,
        worker.name,
        subtitle = subtitle,
        trailing = { if (worker.state == "throttled") Tag(stringResource(R.string.garage_workers_state_throttled), colors.muted) },
    ) {
        if (worker.lastError.isNotEmpty() && worker.lastErrorSecs >= 0) {
            Text(
                stringResource(R.string.garage_workers_last_error, localizedDuration(worker.lastErrorSecs), worker.lastError),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = if (worker.failing) colors.bad else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (samples.size >= 2) QueueSparkline(samples.map { it.second }, if (rate != null && rate > 0) colors.warn else colors.ok)
    }
}

@Composable
private fun stateLabel(worker: GarageWorker): String? = when (worker.state) {
    "busy" -> stringResource(R.string.garage_workers_state_busy)
    "throttled" -> null // a tag says it
    "idle" -> stringResource(R.string.garage_workers_state_idle)
    "done" -> stringResource(R.string.garage_workers_state_done)
    else -> null
}

/** A queue's reads since the sheet opened, scaled to their own range: the shape, not the size. */
@Composable
private fun QueueSparkline(values: List<Long>, color: Color) {
    Canvas(Modifier.fillMaxWidth().height(18.dp).padding(top = 4.dp)) {
        val lo = values.min()
        val span = (values.max() - lo).coerceAtLeast(1)
        val step = size.width / (values.size - 1)
        val path = Path()
        values.forEachIndexed { i, v ->
            val p = Offset(i * step, size.height - size.height * (v - lo) / span)
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, color, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Errors in a row from which a worker is stuck rather than retrying: red, not amber. */
private const val WORKER_FAILING_RUNS = 3

private fun count(value: Long): String = "%,d".format(value)

/** "+1,234" or "−56": a queue growing or draining. */
private fun signed(perMinute: Double): String {
    val n = kotlin.math.round(perMinute).toLong()
    return if (n > 0) "+" + count(n) else "−" + count(-n)
}
