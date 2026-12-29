package name.levis.ichor.ui.metrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricsWindowTest {
    private val now = 1_800_000_000L

    @Test
    fun aLiveWindowEndsNow() {
        val window = MetricsWindow()
        assertTrue(window.isLive)
        assertEquals((now - 3600) to now, window.bounds(now))
    }

    @Test
    fun earlierThenLaterReturnsToLive() {
        val earlier = MetricsWindow().stepped(-1, now)
        assertFalse(earlier.isLive)
        assertEquals(now - 1800, earlier.end)
        assertEquals((now - 5400) to (now - 1800), earlier.bounds(now))
        assertEquals(MetricsWindow(), earlier.stepped(1, now))
    }

    @Test
    fun laterFromLiveStaysLive() {
        assertEquals(MetricsWindow(), MetricsWindow().stepped(1, now))
    }

    @Test
    fun aStepLaterPastNowIsLive() {
        val window = MetricsWindow(MetricsRange.HOUR_1, end = now - 600)
        assertTrue(window.stepped(1, now).isLive)
    }

    @Test
    fun withRangeKeepsThePastEnd() {
        val past = MetricsWindow(MetricsRange.HOUR_1, end = now - 7200)
        val wider = past.withRange(MetricsRange.DAY_1)
        assertEquals(MetricsRange.DAY_1, wider.range)
        assertEquals(now - 7200, wider.end)
        assertTrue(MetricsWindow().withRange(MetricsRange.DAYS_7).isLive)
    }

    @Test
    fun theStartNeverReachesTheEpoch() {
        val window = MetricsWindow(MetricsRange.HOUR_1, end = 4000)
        val earlier = window.stepped(-1, now)
        assertEquals(3601L, earlier.end)
        assertEquals(1L, earlier.bounds(now).first)
        assertEquals(86_401L, earlier.withRange(MetricsRange.DAY_1).end)
    }

    @Test
    fun thirtyDaysSpanTheirSeconds() {
        val (start, end) = MetricsWindow(MetricsRange.DAYS_30).bounds(now)
        assertEquals(2_592_000L, end - start)
    }

    @Test
    fun theRangesAreInOrder() {
        assertEquals(
            listOf(900L, 3600L, 10_800L, 21_600L, 43_200L, 86_400L, 172_800L, 604_800L, 2_592_000L),
            MetricsRange.entries.map { it.seconds },
        )
    }

    @Test
    fun aRightDragOfHalfTheWidthEndsHalfAWindowAgo() {
        val past = MetricsWindow().panned(0.5f, now)
        assertEquals(now - 1800, past.end)
    }

    @Test
    fun theSameDragBackToTheLeftReturnsToLive() {
        val past = MetricsWindow().panned(0.5f, now)
        assertEquals(MetricsWindow(), past.panned(-0.5f, now))
    }

    @Test
    fun aLeftDragOnALiveWindowStaysLive() {
        assertEquals(MetricsWindow(), MetricsWindow().panned(-0.8f, now))
    }

    @Test
    fun aShortDragIsIgnored() {
        val past = MetricsWindow(MetricsRange.HOUR_1, end = now - 7200)
        assertEquals(past, past.panned(0.03f, now))
        assertEquals(past, past.panned(-0.03f, now))
    }

    @Test
    fun theFractionIsClampedToOneWindow() {
        assertEquals(now - 3600, MetricsWindow().panned(3f, now).end)
    }
}
