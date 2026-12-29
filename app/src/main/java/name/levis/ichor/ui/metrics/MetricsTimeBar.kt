package name.levis.ichor.ui.metrics

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import name.levis.ichor.ui.design.IchorTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import name.levis.ichor.R
import name.levis.ichor.ui.components.TooltipIconButton
import name.levis.ichor.util.formatDate
import name.levis.ichor.util.formatDateTime
import name.levis.ichor.util.formatTime
import java.text.DateFormat

/**
 * The bar above the panels, outside their list so it stays on screen: earlier, the range menu,
 * the window shown, later, and "Now" while the window is in the past.
 */
@Composable
internal fun MetricsTimeBar(
    window: MetricsWindow,
    onRange: (MetricsRange) -> Unit,
    onStep: (Int) -> Unit,
    onNow: () -> Unit,
) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TooltipIconButton(Icons.Outlined.ChevronLeft, stringResource(R.string.metrics_time_earlier), onClick = { onStep(-1) })
            RangeMenu(window.range, onRange)
            Text(
                windowText(window),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            )
            TooltipIconButton(
                Icons.Outlined.ChevronRight,
                stringResource(R.string.metrics_time_later),
                onClick = { onStep(1) },
                enabled = !window.isLive,
            )
            if (!window.isLive) {
                IchorTextButton(onClick = onNow, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.metrics_time_now), softWrap = false) }
            }
        }
    }
}

@Composable
private fun RangeMenu(range: MetricsRange, onRange: (MetricsRange) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(range.label)
    val description = stringResource(R.string.metrics_time_range)
    Box {
        IchorTextButton(
            onClick = { open = true },
            modifier = Modifier.heightIn(min = 48.dp).semantics {
                contentDescription = description
                stateDescription = label
            },
        ) {
            Text(label, softWrap = false)
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MetricsRange.entries.forEach { r ->
                DropdownMenuItem(
                    text = { Text(stringResource(r.label)) },
                    leadingIcon = if (r == range) ({ Icon(Icons.Outlined.Check, contentDescription = null) }) else null,
                    onClick = { open = false; onRange(r) },
                )
            }
        }
    }
}

/** "Last 1h" while live, else "start – end", with the date when the window is not today. */
@Composable
private fun windowText(window: MetricsWindow): String {
    if (window.isLive) return stringResource(R.string.metrics_time_last, stringResource(window.range.label))
    val now = System.currentTimeMillis()
    val (start, end) = window.bounds(now / 1000).let { (s, e) -> s * 1000 to e * 1000 }
    val today = formatDate(now)
    val withDate = formatDate(start) != today || formatDate(end) != today
    val format = { millis: Long ->
        if (withDate) formatDateTime(millis, DateFormat.SHORT, DateFormat.SHORT) else formatTime(millis, DateFormat.SHORT)
    }
    return stringResource(R.string.metrics_time_span, format(start), format(end))
}
