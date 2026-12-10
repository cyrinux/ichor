package name.levis.ichor.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlusEntitlementTest {
    private val hour = 60L * 60 * 1000
    private var now = 1_000_000_000L
    private val prefs = MemoryPrefs()

    private fun entitlement() = PlusEntitlement(prefs, clock = { now })

    @Test
    fun startsNotEntitled() {
        assertFalse(entitlement().entitled.value)
    }

    @Test
    fun playSaysYes() {
        val plus = entitlement()
        plus.playAnswered(subscribed = true)
        assertTrue(plus.entitled.value)
        assertTrue(entitlement().entitled.value)
    }

    @Test
    fun playSaysNoClearsAtOnce() {
        val plus = entitlement()
        plus.playAnswered(subscribed = true)
        now += hour
        plus.playAnswered(subscribed = false)
        assertFalse(plus.entitled.value)
        assertFalse(entitlement().entitled.value)
    }

    @Test
    fun unreachableWithinThreeDaysKeepsTheLastYes() {
        val plus = entitlement()
        plus.playAnswered(subscribed = true)
        now += PlusEntitlement.GRACE_MS - hour
        plus.playUnreachable()
        assertTrue(plus.entitled.value)
        assertTrue(entitlement().entitled.value)
    }

    @Test
    fun unreachableAfterThreeDaysEndsIt() {
        val plus = entitlement()
        plus.playAnswered(subscribed = true)
        now += PlusEntitlement.GRACE_MS + hour
        plus.playUnreachable()
        assertFalse(plus.entitled.value)
        assertFalse(entitlement().entitled.value)
    }

    @Test
    fun unreachableWithNoAnswerYetIsNotEntitled() {
        val plus = entitlement()
        plus.playUnreachable()
        assertFalse(plus.entitled.value)
    }

    @Test
    fun clockSetBackDoesNotExtendIt() {
        val plus = entitlement()
        plus.playAnswered(subscribed = true)
        now -= hour
        plus.playUnreachable()
        assertFalse(plus.entitled.value)
    }
}
