package name.levis.ichor.monitor

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadWithinTest {

    @Test
    fun returnsTheReading() = runBlocking {
        assertEquals("ok", readWithin("a") { "ok" })
    }

    @Test
    fun aReadPastItsTimeIsLeftoverAndTheNextOneSkipsIt() = runBlocking {
        val gate = CompletableDeferred<String>()
        // Like a gomobile call: not cancellable, so cancelling the timeout does not end it.
        val first = readWithin(key = "slow", timeoutMs = 40) { withContext(NonCancellable) { gate.await() } }
        assertNull(first)
        assertTrue(readingLeftover("slow"))

        var second = 0
        assertNull(readWithin(key = "slow", timeoutMs = 1_000) { second++; "x" })
        assertEquals(0, second)

        gate.complete("done")
        while (readingLeftover("slow")) delay(5)
    }

    @Test
    fun aFinishedReadIsNoLongerLeftover() = runBlocking {
        assertEquals("ok", readWithin("b") { "ok" })
        assertTrue(!readingLeftover("b"))
    }

    @Test
    fun aFailedReadSaysNothing() = runBlocking {
        assertNull(readWithin("c") { error("down") })
        assertTrue(!readingLeftover("c"))
    }

    @Test
    fun noKeyKeepsNoGuard() = runBlocking {
        assertEquals("ok", readWithin { "ok" })
    }
}
