package name.levis.ichor.ui.pod

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import name.levis.ichor.R
import name.levis.ichor.model.PodActionId
import name.levis.ichor.model.PodActionItem
import name.levis.ichor.model.PodActionList
import name.levis.ichor.ui.UiState
import name.levis.ichor.ui.design.IchorAssistChip
import name.levis.ichor.ui.design.IchorFilterChip
import name.levis.ichor.ui.theme.LocalStatusColors

/** What the pod sheet shows now: its [events] in place of the log, the [previous] run, the log [follow]ed live. */
data class PodSheetModes(val events: Boolean, val previous: Boolean, val follow: Boolean)

/**
 * The pod sheet's chips: the log tools (a container to read, Follow), then the catalogue's
 * actions in its order, but those in [hidden] (the header's). The observe actions are filter
 * chips showing what the sheet shows; a refused action is a dimmed chip, its reason below
 * ([PodActionNotes]). While the catalogue loads only the log tools show; if it fails, Retry.
 */
@Composable
internal fun PodSheetChips(
    catalogue: UiState<PodActionList>,
    containers: List<String>,
    query: PodLogQuery,
    modes: PodSheetModes,
    followReady: Boolean,
    onContainer: (String) -> Unit,
    onFollow: () -> Unit,
    onRun: (PodActionItem) -> Unit,
    onRetry: () -> Unit,
    hidden: Set<PodActionId>,
) {
    val shown = (catalogue as? UiState.Loaded)?.data?.actions.orEmpty().filter { it.action != null && it.action !in hidden }
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(containers, key = { "c-$it" }) { c ->
            IchorFilterChip(
                selected = query.container == c,
                onClick = { onContainer(c) },
                label = { Text(c, fontFamily = FontFamily.Monospace) },
            )
        }
        if (!query.previous) {
            item(key = "follow") {
                IchorFilterChip(
                    selected = modes.follow,
                    enabled = followReady,
                    onClick = onFollow,
                    label = { Text(stringResource(R.string.logs_follow)) },
                )
            }
        }
        items(shown, key = { "a-${it.id}" }) { item -> PodActionChip(item, modes, onRun) }
        if (catalogue is UiState.Failed) {
            item(key = "retry") { IchorAssistChip(onClick = onRetry, label = { Text(stringResource(R.string.common_retry)) }) }
        }
    }
}

@Composable
private fun PodActionChip(item: PodActionItem, modes: PodSheetModes, onRun: (PodActionItem) -> Unit) {
    // Pin is a header button, never a chip: no pinned state to show here.
    val id = item.action ?: return
    val label: @Composable () -> Unit = {
        Text(
            podActionText(id, pinned = false),
            color = if (item.destructive && item.enabled) MaterialTheme.colorScheme.error else Color.Unspecified,
        )
    }
    val selected = when (id) {
        PodActionId.LOGS -> !modes.events && !modes.previous
        PodActionId.PREVIOUS_LOGS -> !modes.events && modes.previous
        PodActionId.EVENTS -> modes.events
        else -> null
    }
    if (selected != null) {
        IchorFilterChip(selected = selected, onClick = { onRun(item) }, enabled = item.enabled, label = label)
    } else {
        IchorAssistChip(onClick = { onRun(item) }, enabled = item.enabled, label = label)
    }
}

/** Why the catalogue's dimmed actions are dimmed, one line per distinct reason; nothing when every action is allowed. */
@Composable
internal fun PodActionNotes(items: List<PodActionItem>, modifier: Modifier = Modifier) {
    val reasons = items.mapNotNull { podActionReason(it) }.distinct()
    if (reasons.isEmpty()) return
    Column(modifier) {
        reasons.forEach {
            Text(it, style = MaterialTheme.typography.labelSmall, color = LocalStatusColors.current.warn, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
