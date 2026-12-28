package name.levis.ichor.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class BoundedFanoutTest {

    @Test
    fun keepsTheOrderAndDropsFailures() = runBlocking {
        val got = (1..6).toList().mapBounded { n ->
            if (n == 4) error("node 4 is down")
            n * 10
        }
        assertEquals(listOf(10, 20, 30, 50, 60), got)
    }

    @Test
    fun neverRunsMoreThanTheLimitAtATime() = runBlocking {
        val inFlight = AtomicInteger(0)
        val peak = AtomicInteger(0)
        (1..20).toList().mapBounded(limit = 4) {
            val now = inFlight.incrementAndGet()
            peak.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            delay(5)
            inFlight.decrementAndGet()
        }
        assertEquals(4, peak.get())
    }

    @Test
    fun anEmptyListAsksNothing() = runBlocking {
        val calls = AtomicInteger(0)
        val got = emptyList<Int>().mapBounded(limit = 4) { calls.incrementAndGet() }
        assertEquals(emptyList<Int>(), got)
        assertEquals(0, calls.get())
    }
}
