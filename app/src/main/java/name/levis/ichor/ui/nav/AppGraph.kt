package name.levis.ichor.ui.nav

import name.levis.ichor.selectCluster
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import name.levis.ichor.TalosApp
import name.levis.ichor.model.ShareTarget
import name.levis.ichor.ui.activity.ActivityScreen
import name.levis.ichor.ui.diagnostics.DiagnosticsScreen
import name.levis.ichor.ui.imagescan.SavedScansScreen
import name.levis.ichor.ui.changelog.ChangelogScreen
import name.levis.ichor.ui.diagnosis.DiagnosisScreen
import name.levis.ichor.ui.fleet.FleetScreen
import name.levis.ichor.ui.funding.FundingScreen
import name.levis.ichor.ui.pro.ProAnchor
import name.levis.ichor.ui.pro.ProScreen
import name.levis.ichor.ui.integrations.IntegrationsScreen
import name.levis.ichor.ui.kubebrowser.KubeLinks
import name.levis.ichor.ui.runbooks.RunbookPlanScreen
import name.levis.ichor.ui.runbooks.RunbookRunScreen
import name.levis.ichor.ui.runbooks.RunbooksScreen
import name.levis.ichor.ui.search.SearchScreen
import name.levis.ichor.ui.settings.LicensesScreen
import name.levis.ichor.ui.settings.PluginIndexScreen
import name.levis.ichor.ui.settings.SettingsActions
import name.levis.ichor.ui.settings.SettingsPage
import name.levis.ichor.ui.settings.SettingsPageScreen
import name.levis.ichor.ui.settings.SettingsScreen
import name.levis.ichor.ui.settings.SettingsStores
import name.levis.ichor.ui.settings.SupportedIntegrationsScreen
import name.levis.ichor.ui.support.SupportBundleScreen
import name.levis.ichor.ui.tour.replayDemoTour

/**
 * The app's own screens: settings, diagnosis, changelog, licenses, funding, support, and the
 * search across clusters, whose results [openTarget] opens like share links, and the fleet view.
 */
internal fun NavGraphBuilder.appGraph(nav: NavHostController, app: TalosApp, kubeLinks: KubeLinks, openTarget: (ShareTarget) -> Unit) {
    proComposable(nav, Routes.SEARCH) {
        // A screen of the active cluster: opened over the search, so Back returns to it.
        SearchScreen(onBack = { nav.popBackStack() }, onOpen = openTarget, onOpenRoute = { nav.navigate(it) { launchSingleTop = true } })
    }
    proComposable(nav, Routes.FLEET) {
        FleetScreen(
            onBack = { nav.popBackStack() },
            // The cluster tapped is on screen by then: its home, with nothing over it.
            onHome = { if (!nav.popBackStack(Routes.OVERVIEW, inclusive = false)) nav.popBackStack() },
            onAlertsSettings = { nav.navigate(Routes.settingsPage(SettingsPage.ALERTS)) },
        )
    }
    proComposable(nav, Routes.INSIGHTS) {
        name.levis.ichor.ui.insights.InsightsScreen(
            onBack = { nav.popBackStack() },
            onFix = { addr, host, fix -> nav.navigate(Routes.machineConfig(addr, host, fix)) },
        )
    }
    composable(Routes.CHANGELOG) { ChangelogScreen(onBack = { nav.popBackStack() }) }
    composable(Routes.LICENSES) { LicensesScreen(onBack = { nav.popBackStack() }) }
    composable(Routes.SUPPORTED_INTEGRATIONS) {
        SupportedIntegrationsScreen(configs = app.configRepository, kube = app.kubeRepository, onBack = { nav.popBackStack() })
    }
    composable(Routes.FUNDING) { FundingScreen(onBack = { nav.popBackStack() }) }
    composable(Routes.PRO, arguments = listOf(navArgument("section") { type = NavType.StringType; defaultValue = "" })) { entry ->
        ProScreen(
            onBack = { nav.popBackStack() },
            onFunding = { nav.navigate(Routes.FUNDING) },
            anchor = ProAnchor.of(entry.arguments?.getString("section")),
        )
    }
    composable(Routes.PLUS) { ProScreen(onBack = { nav.popBackStack() }, onFunding = { nav.navigate(Routes.FUNDING) }) }
    composable(Routes.SUPPORT_BUNDLE) { SupportBundleScreen(onBack = { nav.popBackStack() }) }
    composable(Routes.DIAGNOSTICS) { DiagnosticsScreen(onBack = { nav.popBackStack() }) }
    composable(Routes.INTEGRATIONS) { IntegrationsScreen(onBack = { nav.popBackStack() }) }
    proComposable(
        nav,
        Routes.DIAGNOSIS,
        arguments = listOf(navArgument("note") { type = NavType.StringType; defaultValue = "" }),
    ) { entry ->
        DiagnosisScreen(
            initialNote = entry.arguments?.getString("note").orEmpty(),
            onBack = { nav.popBackStack() },
            onSettings = { nav.navigate(Routes.SETTINGS) },
            onRunbookRunning = { nav.navigate(Routes.RUNBOOK_RUN) },
        )
    }
    composable(Routes.ACTIVITY, arguments = listOf(navArgument("cluster") { type = NavType.StringType; defaultValue = "" })) { entry ->
        val cluster = entry.arguments?.getString("cluster").orEmpty()
        ActivityScreen(cluster = cluster, onBack = { nav.popBackStack() }, onScanReports = { nav.navigate(Routes.scanReports(cluster)) })
    }
    proComposable(nav, Routes.RUNBOOKS) {
        RunbooksScreen(onBack = { nav.popBackStack() }, onOpen = { nav.navigate(Routes.runbookPlan(it)) })
    }
    proComposable(nav, Routes.RUNBOOK_PLAN, arguments = listOf(navArgument("id") { type = NavType.StringType; defaultValue = "" })) { entry ->
        RunbookPlanScreen(
            id = entry.arguments?.getString("id").orEmpty(),
            onBack = { nav.popBackStack() },
            onRunning = { nav.navigate(Routes.RUNBOOK_RUN) { popUpTo(Routes.RUNBOOK_PLAN) { inclusive = true } } },
        )
    }
    proComposable(nav, Routes.RUNBOOK_RUN) {
        RunbookRunScreen(onBack = { nav.popBackStack() }, onActivity = { nav.navigate(Routes.activity(it)) })
    }
    composable(Routes.SCAN_REPORTS, arguments = listOf(navArgument("cluster") { type = NavType.StringType; defaultValue = "" })) { entry ->
        SavedScansScreen(cluster = entry.arguments?.getString("cluster").orEmpty(), onBack = { nav.popBackStack() })
    }
    composable(Routes.SETTINGS) {
        SettingsScreen(
            onBack = { nav.popBackStack() },
            onOpen = { page -> nav.navigate(Routes.settingsPage(page)) },
            onPro = { nav.navigate(Routes.pro()) },
            onFunding = { nav.navigate(Routes.FUNDING) },
        )
    }
    composable(Routes.SETTINGS_PAGE, arguments = listOf(navArgument("page") { type = NavType.StringType })) { entry ->
        val page = SettingsPage.fromRoute(entry.arguments?.getString("page")) ?: SettingsPage.APPEARANCE
        SettingsPageScreen(
            page = page,
            stores = SettingsStores(app.configRepository, app.uiPreferences, app.appLock),
            actions = settingsActions(nav, app),
            onBack = { nav.popBackStack() },
        )
    }
    composable(Routes.PLUGIN_INDEX) {
        PluginIndexScreen(app.pluginRepository, app.uiPreferences, onBack = { nav.popBackStack() })
    }
}

private fun settingsActions(nav: NavHostController, app: TalosApp) = SettingsActions(
    onReimport = { nav.navigate(Routes.IMPORT) },
    onSupportBundle = { nav.navigate(Routes.SUPPORT_BUNDLE) },
    onCaptures = { nav.navigate(Routes.CAPTURES) },
    onActivity = { nav.navigate(Routes.activity()) },
    onDiagnostics = { nav.navigate(Routes.DIAGNOSTICS) },
    onIntegrations = { nav.navigate(Routes.INTEGRATIONS) },
    onChangelog = { nav.navigate(Routes.CHANGELOG) },
    onLicenses = { nav.navigate(Routes.LICENSES) },
    onSupportedIntegrations = { nav.navigate(Routes.SUPPORTED_INTEGRATIONS) },
    onPluginIndex = { nav.navigate(Routes.PLUGIN_INDEX) },
    onFunding = { nav.navigate(Routes.FUNDING) },
    onPlus = { nav.navigate(Routes.PLUS) },
    onCleared = {
        app.launchSync(runNow = true)
        nav.resetTo(Routes.IMPORT)
    },
    onReplayTour = {
        replayDemoTour(app.configRepository, app.uiPreferences, app::selectCluster)
        nav.resetTo(Routes.OVERVIEW)
    },
)
