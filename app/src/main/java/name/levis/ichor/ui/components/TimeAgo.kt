package name.levis.ichor.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import name.levis.ichor.util.timeAgo

/**
 * A clock for the "x ago" strings a screen draws, ticking every [everyMillis]. One tick for the
 * whole screen rather than one per row: a list of 200 rows formats 200 relative times per
 * recomposition otherwise.
 */
@Composable
fun rememberNow(everyMillis: Long = 15_000L): State<Long> =
    produceState(System.currentTimeMillis()) {
        while (true) {
            delay(everyMillis)
            value = System.currentTimeMillis()
        }
    }

/**
 * "2 hours ago" for [millis], recomputed only when [millis] or [now] changes rather than on every
 * recomposition of the row that shows it (DateUtils formats through java.text each call).
 */
@Composable
fun rememberTimeAgo(millis: Long, now: Long = System.currentTimeMillis()): String =
    remember(millis, now) { timeAgo(millis, now) }
