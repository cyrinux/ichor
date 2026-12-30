package name.levis.ichor.ui.talosvms

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.model.TalosVm
import name.levis.ichor.ui.UiText
import name.levis.ichor.ui.asString
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.SectionTitle
import name.levis.ichor.ui.design.IchorOutlinedButton
import name.levis.ichor.ui.theme.LocalStatusColors
import name.levis.ichor.ui.uiText
import java.text.DateFormat
import java.util.Date
import kotlin.coroutines.cancellation.CancellationException

/** The last screen image read, and when. */
private class TalosVmScreenShot(val image: ImageBitmap, val takenAt: Long)

/**
 * The screen of the running VM [vm] on [node] as one image (os:admin, Talos 1.15), fitted to the
 * sheet's width with the time it was taken and Refresh. Never loaded without a tap: it is an
 * os:admin call and a guest's screen can show secrets. The image lives in this composable's state
 * only and goes with the sheet. Called "screen" to keep it apart from the app's screenshot mode.
 */
@Composable
fun TalosVmScreenImage(node: String, vm: TalosVm) {
    if (!vm.showsScreen) return
    val talos = (LocalContext.current.applicationContext as TalosApp).talosRepository
    val scope = rememberCoroutineScope()
    var shot by remember(node, vm.name) { mutableStateOf<TalosVmScreenShot?>(null) }
    var loading by remember(node, vm.name) { mutableStateOf(false) }
    var error by remember(node, vm.name) { mutableStateOf<UiText?>(null) }
    val load: () -> Unit = {
        loading = true
        scope.launch {
            try {
                val bytes = talos.nodeVmScreen(node, vm.name)
                val image = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
                if (image == null) {
                    error = UiText.Res(R.string.talos_vm_screen_unreadable)
                } else {
                    shot = TalosVmScreenShot(image, System.currentTimeMillis())
                    error = null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.uiText()
            } finally {
                loading = false
            }
        }
    }
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle(stringResource(R.string.talos_vm_screen))
        shot?.let {
            Image(
                it.image,
                contentDescription = stringResource(R.string.talos_vm_screen_description, vm.name),
                modifier = Modifier.fillMaxWidth(),
                contentScale = ContentScale.FillWidth,
            )
            val time = remember(it.takenAt) { DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(it.takenAt)) }
            MutedText(stringResource(R.string.talos_vm_screen_taken, time))
        }
        error?.let { Text(it.asString(), style = MaterialTheme.typography.bodySmall, color = LocalStatusColors.current.bad) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IchorOutlinedButton(onClick = load, enabled = !loading) {
                Text(stringResource(if (shot == null) R.string.talos_vm_screen_show else R.string.common_refresh))
            }
            if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
}
