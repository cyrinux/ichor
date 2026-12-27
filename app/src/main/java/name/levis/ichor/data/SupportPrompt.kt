package name.levis.ichor.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val REPO_URL_BASE = "https://github.com/"
const val ICHOR_WEBSITE_URL = "https://cyrinux.github.io/ichor/"
const val TALOS_URL = "https://www.talos.dev"
const val SPONSOR_URL = "https://github.com/sponsors/cyrinux"
const val BTC_ADDRESS = "bc1qc0dhqrgw6z08du94rkfequk8n5r3lgcr5lnxtl"
const val ETH_ADDRESS = "0xb32676301F9c4abD35Eb2e4c7C8cdA754BA29804"

data class SupportState(val firstSeen: Long, val launches: Int, val lastAsked: Long, val never: Boolean) {
    /** Only after real use (2 weeks, 10 launches), at most every 90 days, never if declined for good. */
    fun shouldAsk(now: Long): Boolean =
        !never && launches >= MIN_LAUNCHES && now - firstSeen >= MIN_AGE && now - lastAsked >= INTERVAL

    private companion object {
        const val DAY = 86_400_000L
        const val MIN_LAUNCHES = 10
        const val MIN_AGE = 14 * DAY
        const val INTERVAL = 90 * DAY
    }
}

/** Which rules time the prompt: [FOSS] asks for support rarely, [PLAY] offers Pro in the Play build with a paywall. */
enum class SupportPolicy { FOSS, PLAY }

/** The policy of a build: [SupportPolicy.PLAY] only where the paywall is on. */
fun supportPolicy(paywall: Boolean): SupportPolicy = if (paywall) SupportPolicy.PLAY else SupportPolicy.FOSS

/**
 * The Play build's Pro offer: never in the first 3 days, then once every 10 launches
 * ([askedAtLaunch]: the launch it was last shown or put off at, 0 before the first), and
 * never once the user has [pro]. No "never": it stops with Pro.
 */
data class PlaySupportState(val firstSeen: Long, val launches: Int, val askedAtLaunch: Int, val pro: Boolean) {
    fun shouldAsk(now: Long): Boolean =
        !pro && now - firstSeen >= MIN_AGE && (askedAtLaunch == 0 || launches - askedAtLaunch >= EVERY_LAUNCHES)

    companion object {
        private const val MIN_AGE = 3 * 86_400_000L
        const val EVERY_LAUNCHES = 10
    }
}

/**
 * Occasional, dismissable card on the overview: "support the project" ([SupportPolicy.FOSS]),
 * or the Pro offer ([SupportPolicy.PLAY], hidden while [pro]).
 */
class SupportPrompt(
    private val prefs: SharedPreferences,
    private val clock: () -> Long = System::currentTimeMillis,
    val policy: SupportPolicy = SupportPolicy.FOSS,
    private val pro: () -> Boolean = { false },
) {
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    /** Call once per app launch. */
    fun onLaunch() {
        val now = clock()
        val firstSeen = prefs.getLong(KEY_FIRST, 0).takeIf { it > 0 } ?: now.also { prefs.edit().putLong(KEY_FIRST, it).apply() }
        val launches = prefs.getInt(KEY_LAUNCHES, 0) + 1
        prefs.edit().putInt(KEY_LAUNCHES, launches).apply()
        _visible.value = when (policy) {
            SupportPolicy.FOSS -> SupportState(firstSeen, launches, prefs.getLong(KEY_ASKED, 0), prefs.getBoolean(KEY_NEVER, false))
                .shouldAsk(now)
            SupportPolicy.PLAY -> playAsk(firstSeen, launches, now)
        }
    }

    /** Shown at most once in [PlaySupportState.EVERY_LAUNCHES] launches: the launch is remembered. */
    private fun playAsk(firstSeen: Long, launches: Int, now: Long): Boolean {
        val ask = PlaySupportState(firstSeen, launches, prefs.getInt(KEY_ASKED_AT_LAUNCH, 0), pro()).shouldAsk(now)
        if (ask) prefs.edit().putInt(KEY_ASKED_AT_LAUNCH, launches).apply()
        return ask
    }

    fun later() {
        when (policy) {
            SupportPolicy.FOSS -> prefs.edit().putLong(KEY_ASKED, clock()).apply()
            SupportPolicy.PLAY -> prefs.edit().putInt(KEY_ASKED_AT_LAUNCH, prefs.getInt(KEY_LAUNCHES, 0)).apply()
        }
        _visible.value = false
    }

    fun never() {
        prefs.edit().putBoolean(KEY_NEVER, true).apply()
        _visible.value = false
    }

    private companion object {
        const val KEY_FIRST = "first_seen"
        const val KEY_LAUNCHES = "launches"
        const val KEY_ASKED = "last_asked"
        const val KEY_NEVER = "never"
        const val KEY_ASKED_AT_LAUNCH = "asked_at_launch"
    }
}
