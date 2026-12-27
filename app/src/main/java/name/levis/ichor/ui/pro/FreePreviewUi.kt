package name.levis.ichor.ui.pro

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import name.levis.ichor.ui.design.IchorSwitch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import name.levis.ichor.BuildConfig
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.data.FreePreview
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.design.IchorTextButton

/** The hidden switch, behind the paywall only; null in every other build. */
@Composable
private fun rememberFreePreview(): FreePreview? {
    if (!BuildConfig.PAYWALL) return null
    val app = LocalContext.current.applicationContext as TalosApp
    return app.entitlements.freePreview
}

/** Whether to thank the user as an early buyer: not while they preview the free tier. */
@Composable
fun rememberEarlyBuyerShown(): Boolean {
    if (!BuildConfig.PAYWALL) return false
    val app = LocalContext.current.applicationContext as TalosApp
    val previewing by (rememberFreePreview()?.on ?: remember { MutableStateFlow(false) }).collectAsState()
    return app.entitlements.earlyBuyer && !previewing
}

/**
 * Settings → About's version tap: after [FreePreview.TAPS_TO_REVEAL] taps the "Preview as free
 * user" switch shows on the Pro screen, with a toast. Null (not clickable) without the paywall.
 */
@Composable
fun rememberVersionTap(): (() -> Unit)? {
    val preview = rememberFreePreview() ?: return null
    val context = LocalContext.current
    val revealed = stringResource(R.string.pro_preview_revealed)
    var taps by remember { mutableIntStateOf(0) }
    return {
        taps++
        if (taps == FreePreview.TAPS_TO_REVEAL) {
            preview.reveal()
            Toast.makeText(context, revealed, Toast.LENGTH_SHORT).show()
        }
    }
}

/** The "Preview as free user" switch in the Pro screen's status, once revealed. */
@Composable
internal fun FreePreviewSwitch() {
    val preview = rememberFreePreview() ?: return
    val revealed by preview.revealed.collectAsState()
    if (!revealed) return
    val on by preview.on.collectAsState()
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.pro_preview_free), style = MaterialTheme.typography.bodyLarge)
            MutedText(stringResource(R.string.pro_preview_free_desc))
        }
        IchorSwitch(checked = on, onCheckedChange = preview::set)
    }
    // Arms the one-time "Free vs Pro" page again: it shows at once (the free variant while previewing).
    val onboarding = (LocalContext.current.applicationContext as TalosApp).entitlements.proOnboarding ?: return
    IchorTextButton(onClick = onboarding::arm) { Text(stringResource(R.string.pro_onboarding_show_again)) }
}
