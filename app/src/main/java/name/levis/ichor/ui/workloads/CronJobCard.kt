package name.levis.ichor.ui.workloads

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material3.ButtonDefaults
import name.levis.ichor.ui.design.IchorCard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import name.levis.ichor.R
import name.levis.ichor.model.KubeAction
import name.levis.ichor.ui.components.KubeDenialNote
import name.levis.ichor.ui.components.rememberKubeActionAccess
import name.levis.ichor.model.JobRunState
import name.levis.ichor.model.KubeCronJob
import name.levis.ichor.model.KubeGreenNamespace
import name.levis.ichor.model.KubeJobRun
import name.levis.ichor.model.historyCounts
import name.levis.ichor.ui.components.RowAction
import name.levis.ichor.ui.components.RowActionsMenu
import name.levis.ichor.ui.design.IchorIconButton
import name.levis.ichor.ui.apps.AppIconTile
import name.levis.ichor.ui.components.StatusPill
import name.levis.ichor.ui.components.localizedDuration
import name.levis.ichor.ui.theme.LocalStatusColors
import name.levis.ichor.ui.components.rememberTimeAgo

/**
 * One CronJob: who it is, when it runs, how its last runs went, Run now and a More menu
 * (Suspend/Resume, Pin, Share, Add to home). Tap for the runs; swipe right to run it, left to
 * suspend or resume it, long press for every action ([CronJobQuickActions]).
 */
@Composable
internal fun CronJobCard(
    cronJob: KubeCronJob,
    /** What kube-green has done to the namespace, when the scope is one; null otherwise. */
    kubeGreen: KubeGreenNamespace?,
    showNamespace: Boolean,
    expanded: Boolean,
    triggering: Boolean,
    suspending: Boolean,
    onToggle: () -> Unit,
    onRun: () -> Unit,
    onSuspend: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val access = rememberKubeActionAccess(cronJob.namespace)
    val suspendDenial = access?.denial(KubeAction.SUSPEND_CRON_JOB)
    val runDenial = access?.denial(KubeAction.TRIGGER_CRON_JOB)
    // The home's card shape and colour, like SectionCard; the tap belongs to the quick-actions row.
    CronJobQuickActions(
        cronJob, triggering, suspending, runDenial, suspendDenial, expanded,
        onToggle = onToggle, onRun = onRun, onSuspend = onSuspend,
    ) { more ->
        IchorCard(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CronJobHeader(cronJob, showNamespace)
                if (cronJob.description.isNotBlank()) {
                    Text(cronJob.description, style = MaterialTheme.typography.bodySmall, color = muted)
                }
                CronJobTiming(cronJob)
                KubeGreenCronJobNote(kubeGreen, cronJob.suspended)
                // On its own line: beside five actions the text had about 40dp and broke after every word.
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    RunHistoryStrip(cronJob.runs)
                    LastRunText(cronJob.runs.firstOrNull())
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                    RunNowButton(cronJob, triggering, enabled = runDenial == null, onRun)
                    MoreButton(cronJob, suspending, more)
                }
                // Suspend's denial shows under its item in the menu.
                runDenial?.let { KubeDenialNote(it) }
                AnimatedVisibility(expanded) { RunList(cronJob.runs) }
            }
        }
    }
}

@Composable
private fun CronJobHeader(cronJob: KubeCronJob, showNamespace: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AppIconTile(cronJob.iconApp, size = 48.dp, fallback = { DefaultCronIcon() })
        Column(Modifier.weight(1f)) {
            Text(
                cronJob.displayName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(cronJob.name.takeIf { cronJob.title.isNotBlank() }, cronJob.namespace.takeIf { showNamespace })
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle.joinToString("  ·  "),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        StatusPill(stringResource(cronJob.runState.label), cronJob.runState.color())
    }
}

/** The clock drawn when the CronJob names no icon and its image says nothing. */
@Composable
private fun DefaultCronIcon() {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(26.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CronJobTiming(cronJob: KubeCronJob) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val schedule = listOf(cronJob.schedule, cronJob.timeZone).filter { it.isNotBlank() }.joinToString("  ·  ")
        MetaChip(Icons.Outlined.Schedule, schedule, mono = true)
        when {
            cronJob.suspended -> MetaChip(Icons.Outlined.PauseCircle, stringResource(R.string.cronjobs_suspended), LocalStatusColors.current.warn)
            // Not from cached data that has gone by.
            cronJob.nextRun > System.currentTimeMillis() -> {
                // Mid-sentence: "next in 3 minutes", not the "In 3 minutes" the platform gives.
                val next = rememberTimeAgo(cronJob.nextRun).replaceFirstChar { it.lowercase() }
                MetaChip(Icons.Outlined.Update, stringResource(R.string.cronjobs_next_run, next))
            }
        }
    }
}

@Composable
private fun MetaChip(icon: ImageVector, text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, mono: Boolean = false) {
    Row(
        Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = color, fontFamily = if (mono) FontFamily.Monospace else null)
    }
}

/**
 * The recent runs as small bars, oldest left; a manual run is drawn hollow. TalkBack reads one
 * summary in words ("Last 5 runs: 3 succeeded, 1 failed"): the colours are only a hint.
 */
@Composable
private fun RunHistoryStrip(runs: List<KubeJobRun>) {
    if (runs.isEmpty()) return
    val summary = runHistorySummary(runs)
    Row(Modifier.clearAndSetSemantics { contentDescription = summary }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        runs.reversed().forEach { run ->
            val color = run.runState.color()
            val shape = RoundedCornerShape(3.dp)
            val bar = Modifier.width(14.dp).height(8.dp)
            Box(if (run.manual) bar.border(1.5.dp, color, shape) else bar.background(color, shape))
        }
    }
}

@Composable
private fun runHistorySummary(runs: List<KubeJobRun>): String {
    val counts = runs.historyCounts()
    val parts = listOf(
        counts.succeeded to JobRunState.SUCCEEDED,
        counts.failed to JobRunState.FAILED,
        counts.running to JobRunState.RUNNING,
    ).filter { (n, _) -> n > 0 }.map { (n, state) -> "$n ${stringResource(state.label)}" }
    return pluralStringResource(R.plurals.cronjobs_history_summary, counts.total, counts.total, parts.joinToString(", "))
}

@Composable
private fun LastRunText(run: KubeJobRun?) {
    val text = run?.let { r ->
        val ago = rememberTimeAgo(r.started)
        val duration = r.durationMillis?.let { localizedDuration(it / 1000) }
        listOfNotNull(stringResource(R.string.cronjobs_last_run, ago), duration).joinToString("  ·  ")
    } ?: stringResource(R.string.cronjobs_no_runs)
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Suspend/Resume, Pin, Share and Add to home ([more]); a spinner while suspending or resuming. */
@Composable
private fun MoreButton(cronJob: KubeCronJob, suspending: Boolean, more: List<RowAction>) {
    if (suspending) {
        CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
        return
    }
    var open by remember { mutableStateOf(false) }
    Box {
        IchorIconButton(onClick = { open = true }) {
            Icon(Icons.Outlined.MoreVert, stringResource(R.string.cronjobs_row_actions, cronJob.displayName))
        }
        RowActionsMenu(open, more, onDismiss = { open = false }, header = cronJob.name)
    }
}

@Composable
private fun RunNowButton(cronJob: KubeCronJob, triggering: Boolean, enabled: Boolean, onRun: () -> Unit) {
    when {
        triggering -> CircularProgressIndicator(Modifier.padding(horizontal = 24.dp).size(24.dp), strokeWidth = 2.dp)
        cronJob.triggerable -> FilledTonalButton(onClick = onRun, enabled = enabled, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.size(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.cronjobs_run_now))
        }
        else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            Icon(Icons.Outlined.Lock, contentDescription = null, tint = muted, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.cronjobs_schedule_only), style = MaterialTheme.typography.labelMedium, color = muted)
        }
    }
}

@Composable
private fun RunList(runs: List<KubeJobRun>) {
    Column {
        HorizontalDivider(Modifier.padding(bottom = 6.dp))
        Text(stringResource(R.string.cronjobs_runs), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(bottom = 4.dp))
        if (runs.isEmpty()) {
            Text(stringResource(R.string.cronjobs_no_runs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        runs.forEach { RunRow(it) }
    }
}

@Composable
private fun RunRow(run: KubeJobRun) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // One TalkBack stop per run: its name, state, time, duration and "manual".
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(8.dp).background(run.runState.color(), CircleShape))
        Column(Modifier.weight(1f)) {
            Text(run.name, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val ago = rememberTimeAgo(run.started)
            val parts = listOfNotNull(stringResource(run.runState.label), ago.toString(), run.durationMillis?.let { localizedDuration(it / 1000) })
            Text(parts.joinToString("  ·  "), style = MaterialTheme.typography.labelSmall, color = muted)
        }
        if (run.manual) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(Icons.Outlined.TouchApp, contentDescription = null, tint = muted, modifier = Modifier.size(14.dp))
                Text(stringResource(R.string.cronjobs_manual), style = MaterialTheme.typography.labelSmall, color = muted)
            }
        }
    }
}

private val JobRunState.label: Int
    get() = when (this) {
        JobRunState.RUNNING -> R.string.cronjobs_state_running
        JobRunState.SUCCEEDED -> R.string.cronjobs_state_succeeded
        JobRunState.FAILED -> R.string.cronjobs_state_failed
        JobRunState.NEVER -> R.string.cronjobs_state_never
    }

@Composable
private fun JobRunState.color(): Color {
    val colors = LocalStatusColors.current
    return when (this) {
        JobRunState.RUNNING -> MaterialTheme.colorScheme.primary
        JobRunState.SUCCEEDED -> colors.ok
        JobRunState.FAILED -> colors.bad
        JobRunState.NEVER -> colors.muted
    }
}
