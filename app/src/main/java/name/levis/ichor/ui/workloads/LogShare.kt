package name.levis.ichor.ui.workloads

import android.content.Context
import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import java.io.File
import name.levis.ichor.R
import name.levis.ichor.ui.components.shareFile

/** The pod log's monospace text, snapshot and follow alike. */
@Composable
internal fun podLogTextStyle() = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)

private fun sharedLogs(context: Context) = File(context.cacheDir, "logs")

/** Removes the shared log file, once the sheet closes. */
internal fun deleteSharedLogs(context: Context) {
    sharedLogs(context).listFiles()?.forEach { it.delete() }
}

/** Shares the log as a file in the cache: it can be larger than an intent can carry as text. One file, replaced each time. */
internal fun shareLog(context: Context, name: String, text: String) {
    deleteSharedLogs(context)
    val dir = sharedLogs(context).apply { mkdirs() }
    val file = File(dir, "$name.log")
    try {
        file.writeText(text)
    } catch (e: java.io.IOException) {
        Toast.makeText(context, e.message.orEmpty(), Toast.LENGTH_LONG).show()
        return
    }
    shareFile(context, file, "text/plain", R.string.pod_logs_share_chooser)
}
