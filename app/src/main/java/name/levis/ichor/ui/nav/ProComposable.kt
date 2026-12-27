package name.levis.ichor.ui.nav

import androidx.compose.runtime.Composable
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import name.levis.ichor.ui.pro.ProGate
import name.levis.ichor.ui.pro.proFeatureOf

/**
 * A screen whose [route] belongs to a Pro feature ([proFeatureOf]): wrapped in [ProGate], so a
 * deep link, a shortcut or a search result reaches the same lock as its menu entry.
 */
internal fun NavGraphBuilder.proComposable(
    nav: NavHostController,
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit,
) {
    val feature = requireNotNull(proFeatureOf(route)) { "$route is not a Pro screen" }
    composable(route, arguments = arguments) { entry ->
        ProGate(feature, onBack = { nav.popBackStack() }, onUnlock = { nav.navigate(Routes.pro()) }) { content(entry) }
    }
}
