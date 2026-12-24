package name.levis.ichor.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconTest {

    @Test
    fun aSubscriberKeepsTheIconTheyChose() {
        AppIcon.entries.forEach { assertEquals(it, iconAfter(entitled = true, chosen = it)) }
    }

    @Test
    fun withoutPlusOnlyThePlusIconsFallBackToTheDefault() {
        AppIcon.entries.forEach { assertEquals(if (it.needsPlus) AppIcon.DEFAULT else it, iconAfter(entitled = false, chosen = it)) }
    }

    @Test
    fun onlyThePlayBuildOffersMidnightAndGold() {
        assertEquals(AppIcon.entries.toList(), AppIcon.offered(plusBuild = true))
        assertEquals(setOf(AppIcon.MIDNIGHT, AppIcon.GOLD), AppIcon.entries.toSet() - AppIcon.offered(plusBuild = false).toSet())
    }

    @Test
    fun everyIconHasItsOwnAliasNextToMainActivity() {
        val names = AppIcon.entries.map { it.aliasClass }
        assertEquals(names.distinct(), names)
        assertEquals("name.levis.ichor.LauncherDefault", AppIcon.DEFAULT.aliasClass)
        assertTrue(names.all { it.startsWith("name.levis.ichor.Launcher") })
    }
}
