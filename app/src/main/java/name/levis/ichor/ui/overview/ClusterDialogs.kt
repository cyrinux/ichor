package name.levis.ichor.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import name.levis.ichor.R
import name.levis.ichor.model.CLUSTER_NAME_MAX
import name.levis.ichor.model.CLUSTER_SEEDS
import name.levis.ichor.model.ContextSummary
import name.levis.ichor.model.hueOf
import name.levis.ichor.model.parseCloudContext
import name.levis.ichor.model.seedFromHue
import name.levis.ichor.ui.design.IchorAlertDialog
import name.levis.ichor.ui.design.IchorTextButton

private const val SWATCHES_PER_ROW = 4

@Composable
private fun Swatch(color: Color, selected: Boolean) {
    val outline = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier
            .size(24.dp)
            .background(color, CircleShape)
            .then(if (selected) Modifier.border(2.dp, outline, CircleShape) else Modifier),
    )
}

/**
 * The name to show for [context] instead of its talosconfig one, [given] so far. Left
 * empty, the context name comes back. Only on this device: the talosconfig is unchanged.
 */
@Composable
internal fun ClusterNameDialog(context: ContextSummary, given: String, onRename: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(given) }
    IchorAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.clusters_rename, given.ifEmpty { parseCloudContext(context.name)?.cluster ?: context.name })) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(CLUSTER_NAME_MAX) },
                    label = { Text(stringResource(R.string.clusters_rename_label)) },
                    placeholder = { Text(context.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(R.string.clusters_rename_hint, context.name), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { IchorTextButton(onClick = { onRename(name) }) { Text(stringResource(R.string.common_ok)) } },
        dismissButton = { IchorTextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** A cluster's main color: one of the preset ones, or any hue. The app's palette derives from it. */
@Composable
internal fun ClusterColorDialog(name: String, color: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    var picked by remember { mutableIntStateOf(color) }
    IchorAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.clusters_color, name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.clusters_color_hint), style = MaterialTheme.typography.bodySmall)
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CLUSTER_SEEDS.chunked(SWATCHES_PER_ROW).forEachIndexed { row, seeds ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            seeds.forEachIndexed { i, seed ->
                                val swatchName = stringResource(R.string.clusters_color_swatch, row * SWATCHES_PER_ROW + i + 1)
                                Box(
                                    Modifier
                                        .minimumInteractiveComponentSize()
                                        .selectable(selected = seed == picked, role = Role.RadioButton) { picked = seed }
                                        .semantics { contentDescription = swatchName },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Swatch(Color(seed), selected = seed == picked)
                                }
                            }
                        }
                    }
                }
                // Any other hue: the bar shows what the slider under it picks.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .background(Brush.horizontalGradient(HUE_BAR), MaterialTheme.shapes.small),
                )
                val hueLabel = stringResource(R.string.clusters_color_hue)
                Slider(
                    value = hueOf(picked),
                    onValueChange = { picked = seedFromHue(it) },
                    valueRange = 0f..MAX_HUE,
                    modifier = Modifier.semantics { contentDescription = hueLabel },
                )
                Box(Modifier.fillMaxWidth().height(28.dp).background(Color(picked), MaterialTheme.shapes.small))
            }
        },
        confirmButton = { IchorTextButton(onClick = { onPick(picked) }) { Text(stringResource(R.string.common_ok)) } },
        dismissButton = { IchorTextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

private const val MAX_HUE = 359f
private const val HUE_BAR_STEP = 30

private val HUE_BAR: List<Color> = (0..MAX_HUE.toInt() step HUE_BAR_STEP).map { Color(seedFromHue(it.toFloat())) } +
    Color(seedFromHue(MAX_HUE))
