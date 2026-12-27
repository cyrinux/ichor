package name.levis.ichor.data

import android.content.SharedPreferences

/**
 * When the Play build stopped being a paid download: 2026-12-28T00:00:00Z. Any install made
 * before it was a purchase. The Play Console's Monetize → App pricing → Free was done on
 * 2026-12-27; the cutoff is the next midnight UTC, so buyers caught while Play spread the new
 * price keep Pro (a few free installs that day get it too). See fastlane/PLAY_CONSOLE.md.
 * Never read without the paywall.
 */
const val FREE_SWITCH_AT: Long = 1_798_416_000_000L

/**
 * Early buyers of the paid Play download keep Pro for good, with no server: an install from
 * before [switchAt] was paid for (Play keeps `firstInstallTime` across updates). Once seen, a
 * flag in [FILE] remembers it; the Play build backs up that one file, so a new phone keeps it.
 * Without a [paywall] (the open-source builds) there is nothing to detect, nor to write.
 */
class LegacyAccess(
    private val prefs: SharedPreferences,
    private val paywall: Boolean,
    private val switchAt: Long = FREE_SWITCH_AT,
    private val firstInstallTime: () -> Long,
) {
    fun isLegacy(): Boolean {
        if (!paywall) return false
        if (prefs.getBoolean(KEY_LEGACY, false)) return true
        if (firstInstallTime() >= switchAt) return false
        prefs.edit().putBoolean(KEY_LEGACY, true).apply()
        return true
    }

    companion object {
        /** Backed up in the Play build: see src/play/res/xml. */
        const val FILE = "ichor-legacy"
        private const val KEY_LEGACY = "legacy"
    }
}
