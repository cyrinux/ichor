package name.levis.ichor.data

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where the one-time "Free vs Pro" page of the Play build is at. [UNSET] until the app first
 * looks (no file yet: a new install, or an update from before the page); [ARMED] once it saw no
 * real cluster, so the first one added shows the page; [SEEN] for good after that.
 */
enum class ProOnboardingMark { UNSET, ARMED, SEEN }

/** Which page shows: the free tier and Pro's prices, or the early buyer's thanks. */
enum class ProOnboardingVariant { FREE, THANKS }

/** What the app does about the page now. */
sealed interface ProOnboardingStep {
    /** Nothing: not this build, already seen, or no real cluster yet once armed. */
    data object Idle : ProOnboardingStep

    /** No real cluster yet: the first one added shows the page. */
    data object Arm : ProOnboardingStep

    /** Never to show (clusters there at an update, or Pro already): remember it as seen. */
    data object MarkSeen : ProOnboardingStep

    /** Show [variant]; dismissing it, either way, marks it seen. */
    data class Show(val variant: ProOnboardingVariant) : ProOnboardingStep
}

/**
 * The page's decision. Without the [paywall] (the open-source builds) never anything, nor a
 * write. At the first look ([ProOnboardingMark.UNSET]) a user who already has a real cluster
 * (an update) is never shown it; one without is armed. Armed, the first real cluster shows it:
 * the thanks to an [earlyBuyer] (not while previewing the free tier, see [FreePreview]), nothing
 * to someone with [pro] already (bought or Plus), the free tier and the offers otherwise.
 */
fun proOnboardingStep(
    paywall: Boolean,
    mark: ProOnboardingMark,
    hasRealCluster: Boolean,
    pro: Boolean,
    earlyBuyer: Boolean,
): ProOnboardingStep = when {
    !paywall || mark == ProOnboardingMark.SEEN -> ProOnboardingStep.Idle
    mark == ProOnboardingMark.UNSET -> if (hasRealCluster) ProOnboardingStep.MarkSeen else ProOnboardingStep.Arm
    !hasRealCluster -> ProOnboardingStep.Idle
    earlyBuyer -> ProOnboardingStep.Show(ProOnboardingVariant.THANKS)
    pro -> ProOnboardingStep.MarkSeen
    else -> ProOnboardingStep.Show(ProOnboardingVariant.FREE)
}

/**
 * The page's [mark], kept in [FILE], which no backup rule includes (the Play build backs up
 * only ichor-legacy.xml): a new phone is a new install. Never created without the paywall.
 */
class ProOnboarding(private val prefs: SharedPreferences) {
    private val _mark = MutableStateFlow(read())
    val mark: StateFlow<ProOnboardingMark> = _mark.asStateFlow()

    fun arm() = save(ProOnboardingMark.ARMED)

    fun seen() = save(ProOnboardingMark.SEEN)

    /** Applies [step]'s write, if any. */
    fun record(step: ProOnboardingStep) {
        when (step) {
            ProOnboardingStep.Arm -> arm()
            ProOnboardingStep.MarkSeen -> seen()
            ProOnboardingStep.Idle, is ProOnboardingStep.Show -> Unit
        }
    }

    private fun read(): ProOnboardingMark =
        ProOnboardingMark.entries.firstOrNull { it.name == prefs.getString(KEY_MARK, null) } ?: ProOnboardingMark.UNSET

    private fun save(mark: ProOnboardingMark) {
        prefs.edit().putString(KEY_MARK, mark.name).apply()
        _mark.value = mark
    }

    companion object {
        /** Not backed up: absent from src/play/res/xml's include lists. */
        const val FILE = "ichor-pro-onboarding"
        private const val KEY_MARK = "mark"
    }
}
