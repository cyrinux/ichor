package name.levis.ichor.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The hidden "Preview as free user" switch of the Play build: an early buyer (the owner's own
 * install) sees the free tier, the locks, the reminder, and can buy as a license tester. While
 * [on], [Entitlements] ignores ONLY the early-buyer source ([accessOf]'s `previewFree`); the
 * purchases and Plus still count. It can only take access away, never give it.
 *
 * Revealed by tapping the version in Settings → About [TAPS_TO_REVEAL] times. Kept in [FILE],
 * which no backup rule includes (the Play build backs up only ichor-legacy.xml), so it never
 * follows the user to a new phone.
 */
class FreePreview(private val prefs: SharedPreferences) {
    private val _revealed = MutableStateFlow(prefs.getBoolean(KEY_REVEALED, false))
    private val _on = MutableStateFlow(prefs.getBoolean(KEY_ON, false))

    /** Whether the switch shows on the Pro screen. */
    val revealed: StateFlow<Boolean> = _revealed.asStateFlow()

    /** Whether the early-buyer source is ignored now. */
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun reveal() {
        prefs.edit().putBoolean(KEY_REVEALED, true).apply()
        _revealed.value = true
    }

    fun set(on: Boolean) {
        prefs.edit().putBoolean(KEY_ON, on).apply()
        _on.value = on
    }

    companion object {
        /** Not backed up: absent from src/play/res/xml's include lists. */
        const val FILE = "ichor-free-preview"
        const val TAPS_TO_REVEAL = 7
        private const val KEY_REVEALED = "revealed"
        private const val KEY_ON = "on"
    }
}
