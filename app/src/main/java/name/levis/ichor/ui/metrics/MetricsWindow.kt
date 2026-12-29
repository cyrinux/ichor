package name.levis.ichor.ui.metrics

import androidx.annotation.StringRes
import name.levis.ichor.R
import kotlin.math.abs
import kotlin.math.roundToLong

/** The time ranges offered in the time bar above the panels (the Go core refuses more than 31 days). */
enum class MetricsRange(val seconds: Long, @StringRes val label: Int) {
    MINUTES_15(15 * 60, R.string.metrics_range_15m),
    HOUR_1(60 * 60, R.string.metrics_range_1h),
    HOURS_3(3 * 60 * 60, R.string.metrics_range_3h),
    HOURS_6(6 * 60 * 60, R.string.metrics_range_6h),
    HOURS_12(12 * 60 * 60, R.string.metrics_range_12h),
    DAY_1(24 * 60 * 60, R.string.metrics_range_1d),
    DAYS_2(2 * 24 * 60 * 60, R.string.metrics_range_2d),
    DAYS_7(7 * 24 * 60 * 60, R.string.metrics_range_7d),
    DAYS_30(30 * 24 * 60 * 60, R.string.metrics_range_30d),
}

/**
 * The window the panels show: [range] long, ending at [end] (unix seconds), or live when [end]
 * is null (it ends now and follows the clock). Every function takes `now` (unix seconds).
 */
data class MetricsWindow(val range: MetricsRange = MetricsRange.HOUR_1, val end: Long? = null) {
    val isLive: Boolean get() = end == null

    /** (start, end) in unix seconds. */
    fun bounds(now: Long): Pair<Long, Long> {
        val last = end ?: now
        return (last - range.seconds) to last
    }

    /** Moved by [bySeconds]: an end at or after [now] is live again; the start never reaches 0. */
    fun shifted(bySeconds: Long, now: Long): MetricsWindow {
        val target = (end ?: now) + bySeconds
        return if (target >= now) copy(end = null) else copy(end = floored(target, range))
    }

    /** Half a window earlier ([direction] −1) or later (+1). */
    fun stepped(direction: Int, now: Long): MetricsWindow = shifted(direction * range.seconds / 2, now)

    /**
     * Dragged sideways by [byFraction] of the chart width (positive = towards the right): the
     * window moves the other way in time, so a right drag shows earlier data and a left drag
     * comes back, ending live at [now]. A drag under [MIN_PAN] of the width changes nothing.
     */
    fun panned(byFraction: Float, now: Long): MetricsWindow {
        val fraction = byFraction.coerceIn(-1f, 1f)
        if (abs(fraction) < MIN_PAN) return this
        return shifted(-(fraction.toDouble() * range.seconds).roundToLong(), now)
    }

    /** Another length, same right edge: a past window stays where it ends, a live one stays live. */
    fun withRange(range: MetricsRange): MetricsWindow = MetricsWindow(range, end?.let { floored(it, range) })

    companion object {
        /** A drag shorter than this fraction of the chart width is a shaky tap, not a pan. */
        const val MIN_PAN = 0.05f

        /** The Go core refuses a start at or under 0. */
        private fun floored(end: Long, range: MetricsRange) = maxOf(end, range.seconds + 1)
    }
}
