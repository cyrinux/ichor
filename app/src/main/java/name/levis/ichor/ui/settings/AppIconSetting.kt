package name.levis.ichor.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import name.levis.ichor.BuildConfig
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.data.AppIcon
import name.levis.ichor.data.AppIconSwitcher
import name.levis.ichor.data.iconAfter
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.design.IchorCard

/**
 * Settings → Appearance → App icon: the launcher icons this build offers. Not subscribed, the
 * Ichor Plus ones (Play build only) show a lock and open the Plus screen ([onPlus]).
 */
@Composable
fun AppIconSetting(onPlus: () -> Unit) {
    val app = LocalContext.current.applicationContext as TalosApp
    val entitled by app.plusStore.entitled.collectAsStateWithLifecycle()
    val switcher = remember { AppIconSwitcher(app) }
    var chosen by remember { mutableStateOf(switcher.chosen()) }
    // The icon the launcher will show: the choice, or the default once Plus has ended. The switch
    // itself happens when the app goes to the background (AppIconSwitcher.applyWhenLeaving).
    val shown = iconAfter(entitled, chosen)
    IchorCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.plus_icon_title), style = MaterialTheme.typography.titleMedium)
            FlowRow(
                Modifier.fillMaxWidth().padding(vertical = 12.dp).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppIcon.offered(BuildConfig.PLUS).forEach { icon ->
                    val locked = icon.needsPlus && !entitled
                    IconChoice(icon, selected = icon == shown, locked = locked) {
                        if (locked) {
                            onPlus()
                        } else {
                            chosen = icon
                            switcher.choose(icon)
                        }
                    }
                }
            }
            MutedText(stringResource(R.string.plus_icon_desc))
        }
    }
}

@Composable
private fun IconChoice(icon: AppIcon, selected: Boolean, locked: Boolean, onClick: () -> Unit) {
    val lockedText = stringResource(R.string.plus_icon_locked)
    val ring = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    Column(
        Modifier
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { if (locked) stateDescription = lockedText }
            // One width for every label, so that the rows line up.
            .width(88.dp)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(56.dp).border(2.dp, ring, CircleShape).padding(4.dp), contentAlignment = Alignment.Center) {
            Image(
                painter = painterResource(icon.foreground),
                contentDescription = null,
                modifier = Modifier.size(48.dp).clip(CircleShape).background(colorResource(icon.background)),
            )
            if (locked) {
                Icon(
                    Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape).padding(3.dp),
                )
            }
        }
        Text(stringResource(icon.label), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
    }
}
