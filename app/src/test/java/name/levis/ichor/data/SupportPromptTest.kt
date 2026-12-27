package name.levis.ichor.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportPromptTest {

    private val day = 86_400_000L
    private val start = 1_000_000_000_000L

    private fun state(launches: Int = 20, firstSeen: Long = start, lastAsked: Long = 0, never: Boolean = false) =
        SupportState(firstSeen = firstSeen, launches = launches, lastAsked = lastAsked, never = never)

    @Test
    fun waitsForRealUse() {
        assertFalse("too new", state().shouldAsk(start + 13 * day))
        assertFalse("too few launches", state(launches = 9).shouldAsk(start + 30 * day))
        assertTrue(state().shouldAsk(start + 14 * day))
    }

    @Test
    fun atMostEveryNinetyDays() {
        val asked = state(lastAsked = start + 20 * day)
        assertFalse(asked.shouldAsk(start + 100 * day))
        assertTrue(asked.shouldAsk(start + 110 * day))
    }

    @Test
    fun neverMeansNever() {
        assertFalse(state(never = true).shouldAsk(start + 1_000 * day))
    }

    private fun play(launches: Int = 1, askedAtLaunch: Int = 0, pro: Boolean = false) =
        PlaySupportState(firstSeen = start, launches = launches, askedAtLaunch = askedAtLaunch, pro = pro)

    @Test
    fun playNeverAsksInTheFirstThreeDays() {
        assertFalse(play(launches = 50).shouldAsk(start + 3 * day - 1))
        assertTrue(play(launches = 2).shouldAsk(start + 3 * day))
    }

    @Test
    fun playAsksAgainEveryTenLaunches() {
        val now = start + 30 * day
        assertFalse(play(launches = 19, askedAtLaunch = 10).shouldAsk(now))
        assertTrue(play(launches = 20, askedAtLaunch = 10).shouldAsk(now))
    }

    @Test
    fun playStopsOnceTheUserHasPro() {
        assertFalse(play(launches = 100, pro = true).shouldAsk(start + 100 * day))
    }

    @Test
    fun playShowsOnceThenWaitsTenLaunches() {
        var now = start
        var pro = false
        val prompt = SupportPrompt(MemoryPrefs(), clock = { now }, policy = SupportPolicy.PLAY, pro = { pro })
        prompt.onLaunch()
        assertFalse("first days", prompt.visible.value)
        now += 3 * day
        prompt.onLaunch()
        assertTrue(prompt.visible.value)
        repeat(9) {
            prompt.onLaunch()
            assertFalse("shown at most once in ten launches", prompt.visible.value)
        }
        prompt.onLaunch()
        assertTrue(prompt.visible.value)
        pro = true
        repeat(10) { prompt.onLaunch() }
        assertFalse(prompt.visible.value)
    }

    @Test
    fun playLaterSnoozesTenLaunches() {
        var now = start
        val prompt = SupportPrompt(MemoryPrefs(), clock = { now }, policy = SupportPolicy.PLAY, pro = { false })
        prompt.onLaunch()
        now += 10 * day
        prompt.onLaunch()
        assertTrue(prompt.visible.value)
        prompt.later()
        assertFalse(prompt.visible.value)
        repeat(9) { prompt.onLaunch() }
        assertFalse(prompt.visible.value)
        prompt.onLaunch()
        assertTrue(prompt.visible.value)
    }

    @Test
    fun fossKeepsItsRules() {
        val now = start + 20 * day
        val prompt = SupportPrompt(MemoryPrefs(), clock = { now })
        repeat(9) { prompt.onLaunch() }
        assertFalse(prompt.visible.value)
    }
}
