package name.levis.ichor.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsPageTest {

    @Test
    fun pagesKeepTheSettingsOrder() {
        assertEquals(
            listOf("appearance", "security", "privacy", "alerts", "ai", "git-hosts", "plugins", "kubernetes", "clusters", "support", "about"),
            SettingsPage.entries.map { it.route },
        )
    }

    @Test
    fun routesAreDistinctAndRoundTrip() {
        assertEquals(SettingsPage.entries.size, SettingsPage.entries.map { it.route }.toSet().size)
        SettingsPage.entries.forEach { assertEquals(it, SettingsPage.fromRoute(it.route)) }
        assertEquals(null, SettingsPage.fromRoute("nope"))
    }
}
