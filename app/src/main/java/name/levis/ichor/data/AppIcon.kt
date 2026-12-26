package name.levis.ichor.data

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import name.levis.ichor.R

/**
 * The launcher icons, one `activity-alias` of MainActivity each in AndroidManifest.xml (the
 * aliases are named after the manifest namespace, not the applicationId). [DEFAULT] is enabled
 * in the manifest: black in the Play build, green in the open-source ones. [MIDNIGHT] and [GOLD]
 * are an Ichor Plus perk ([ProFeature.ALTERNATE_ICONS]), so only the Play build offers them; the
 * others are free in every build. [background] and [foreground] draw the preview in Settings →
 * Appearance: an adaptive icon cannot be painted by Compose, its layers can.
 */
enum class AppIcon(
    private val alias: String,
    @param:StringRes val label: Int,
    @param:ColorRes val background: Int,
    val needsPlus: Boolean = false,
    @param:DrawableRes val foreground: Int = R.drawable.ic_launcher_foreground,
) {
    DEFAULT("LauncherDefault", R.string.plus_icon_default, R.color.ic_launcher_default_background),
    MIDNIGHT("LauncherMidnight", R.string.plus_icon_midnight, R.color.ic_launcher_midnight_background, needsPlus = true),
    EMBER("LauncherEmber", R.string.plus_icon_ember, R.color.ic_launcher_ember_background),
    PAPER("LauncherPaper", R.string.plus_icon_paper, R.color.ic_launcher_paper_background),
    OCEAN("LauncherOcean", R.string.plus_icon_ocean, R.color.ic_launcher_ocean_background),
    SKY("LauncherSky", R.string.plus_icon_sky, R.color.ic_launcher_sky_background),
    TEAL("LauncherTeal", R.string.plus_icon_teal, R.color.ic_launcher_teal_background),
    FOREST("LauncherForest", R.string.plus_icon_forest, R.color.ic_launcher_forest_background),
    VIOLET("LauncherViolet", R.string.plus_icon_violet, R.color.ic_launcher_violet_background),
    PLUM("LauncherPlum", R.string.plus_icon_plum, R.color.ic_launcher_plum_background),
    SLATE("LauncherSlate", R.string.plus_icon_slate, R.color.ic_launcher_slate_background),
    GOLD("LauncherGold", R.string.plus_icon_gold, R.color.ic_launcher_gold_background, needsPlus = true),
    ;

    val aliasClass: String get() = "$NAMESPACE.$alias"

    fun componentName(packageName: String) = ComponentName(packageName, aliasClass)

    companion object {
        private const val NAMESPACE = "name.levis.ichor"

        /** The icons Settings shows: without the Plus ones in a build that cannot sell Plus. */
        fun offered(plusBuild: Boolean): List<AppIcon> = entries.filter { plusBuild || !it.needsPlus }
    }
}

/** The icon to show: the chosen one while subscribed, the default otherwise (Plus ended). */
fun iconAfter(entitled: Boolean, chosen: AppIcon): AppIcon = if (entitled || !chosen.needsPlus) chosen else AppIcon.DEFAULT

/**
 * The launcher icon. Settings only records the choice ([choose]); the aliases are switched
 * ([applyChosen]) once the app is in the background: disabling the alias the task was started
 * from closes that task, and disables the launcher shortcuts tied to it ([changes] tells the
 * shortcut publisher to publish them again on the new alias).
 */
class AppIconSwitcher(private val context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences(PlusEntitlement.FILE, Context.MODE_PRIVATE)
    private val packageManager: PackageManager get() = context.packageManager

    fun chosen(): AppIcon = prefs.getString(KEY_CHOSEN, null)?.let { name -> AppIcon.entries.firstOrNull { it.name == name } } ?: AppIcon.DEFAULT

    fun choose(icon: AppIcon) {
        prefs.edit().putString(KEY_CHOSEN, icon.name).apply()
    }

    /** Shows the chosen icon, or the default once Plus has ended. True when the icon changed. */
    fun applyChosen(entitled: Boolean): Boolean {
        val next = iconAfter(entitled, chosen())
        if (next == current()) return false
        // The chosen alias first, so the app is never without a launcher entry.
        setEnabled(next, true)
        AppIcon.entries.filter { it != next }.forEach { setEnabled(it, false) }
        return true
    }

    private fun current(): AppIcon = AppIcon.entries.firstOrNull { isEnabled(it) } ?: AppIcon.DEFAULT

    private fun isEnabled(icon: AppIcon): Boolean =
        when (packageManager.getComponentEnabledSetting(icon.componentName(context.packageName))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> icon == AppIcon.DEFAULT // as the manifest says
            else -> false
        }

    private fun setEnabled(icon: AppIcon, enabled: Boolean) {
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        packageManager.setComponentEnabledSetting(icon.componentName(context.packageName), state, PackageManager.DONT_KILL_APP)
    }

    companion object {
        private const val KEY_CHOSEN = "app_icon"
        private val _changes = MutableStateFlow(0)

        /** Counts icon switches: each one means the launcher shortcuts must be published again. */
        val changes: StateFlow<Int> = _changes.asStateFlow()

        /**
         * Applies the chosen icon each time the whole app goes to the background.
         * [entitled] is read then, so an ended subscription reverts the icon before the next start.
         */
        fun applyWhenLeaving(context: Context, entitled: () -> Boolean) {
            val switcher = AppIconSwitcher(context)
            ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) {
                    owner.lifecycleScope.launch(Dispatchers.IO) {
                        if (switcher.applyChosen(entitled())) _changes.update { it + 1 }
                    }
                }
            })
        }
    }
}
