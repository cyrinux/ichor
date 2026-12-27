package name.levis.ichor.data

import android.content.Context
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope

/**
 * The app's [Entitlements]. The stores are passed as lambdas so that a build without a
 * [paywall] never creates them, nor reads the install time.
 */
fun createEntitlements(context: Context, paywall: Boolean, plus: () -> PlusStore, access: () -> AccessStore): Entitlements =
    Entitlements(
        paywall = paywall,
        legacy = {
            val prefs = context.getSharedPreferences(LegacyAccess.FILE, Context.MODE_PRIVATE)
            LegacyAccess(prefs, paywall) { firstInstallTime(context) }.isLegacy()
        },
        plus = { plus().entitled },
        owned = { access().owned },
        scope = ProcessLifecycleOwner.get().lifecycleScope,
        preview = { FreePreview(context.getSharedPreferences(FreePreview.FILE, Context.MODE_PRIVATE)) },
        onboarding = { ProOnboarding(context.getSharedPreferences(ProOnboarding.FILE, Context.MODE_PRIVATE)) },
    )

/**
 * When this install began (Play keeps it across updates). Unreadable (never seen for the app's
 * own package): treated as a new install.
 */
@Suppress("DEPRECATION") // getPackageInfo(String, PackageInfoFlags) is API 33+.
private fun firstInstallTime(context: Context): Long =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime }.getOrDefault(Long.MAX_VALUE)
