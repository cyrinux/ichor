package name.levis.ichor.review

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPolicyTest {
    private val day = TimeUnit.DAYS.toMillis(1)
    private val start = 1_800_000_000_000L

    /** Opened on [days] different days from [start], one a day. */
    private fun usedOn(days: Int): ReviewState = (0 until days).fold(ReviewState()) { s, i -> s.opened(start + i * day) }

    /** Used enough, long enough ago, and a run just succeeded. */
    private val ready = usedOn(REVIEW_MIN_ACTIVE_DAYS).succeeded()
    private val readyAt = start + REVIEW_MIN_INSTALL_DAYS * day

    @Test
    fun `the first launch is noted and a day counts once`() {
        val s = ReviewState().opened(start).opened(start + 1000).opened(start + day)
        assertEquals(start, s.firstSeenAt)
        assertEquals(2, s.activeDays)
    }

    @Test
    fun `asks after a success once used on a few days of a few days old install`() {
        assertTrue(ready.shouldAsk(readyAt))
    }

    @Test
    fun `never without a success`() {
        assertFalse(usedOn(10).shouldAsk(start + 30 * day))
    }

    @Test
    fun `not on a fresh install`() {
        assertFalse(ready.shouldAsk(readyAt - 1))
    }

    @Test
    fun `not before enough active days`() {
        assertFalse(usedOn(REVIEW_MIN_ACTIVE_DAYS - 1).succeeded().shouldAsk(readyAt))
    }

    @Test
    fun `asking clears the moment and waits before the next ask`() {
        val asked = ready.asked(readyAt)
        assertFalse(asked.goodMoment)
        assertEquals(1, asked.asks)
        assertFalse(asked.succeeded().shouldAsk(readyAt + (REVIEW_REASK_DAYS - 1) * day))
        assertTrue(asked.succeeded().shouldAsk(readyAt + REVIEW_REASK_DAYS * day))
    }

    @Test
    fun `stops for good after the last ask`() {
        val done = (1..REVIEW_MAX_ASKS).fold(ready) { s, i -> s.asked(readyAt + i * REVIEW_REASK_DAYS * day).succeeded() }
        assertFalse(done.shouldAsk(readyAt + 10 * REVIEW_REASK_DAYS * day))
    }
}
