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
    fun withoutPlusEveryIconFallsBackToTheDefault() {
        AppIcon.entries.forEach { assertEquals(AppIcon.DEFAULT, iconAfter(entitled = false, chosen = it)) }
    }

    @Test
    fun onlyTheDefaultIsFreeToPick() {
        assertEquals(listOf(AppIcon.DEFAULT), AppIcon.entries.filterNot { it.needsPlus })
        assertEquals(3, AppIcon.entries.count { it.needsPlus })
    }

    @Test
    fun everyIconHasItsOwnAliasNextToMainActivity() {
        val names = AppIcon.entries.map { it.aliasClass }
        assertEquals(names.distinct(), names)
        assertEquals("name.levis.ichor.LauncherDefault", AppIcon.DEFAULT.aliasClass)
        assertTrue(names.all { it.startsWith("name.levis.ichor.Launcher") })
    }
}
