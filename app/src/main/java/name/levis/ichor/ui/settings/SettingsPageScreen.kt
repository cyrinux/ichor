package name.levis.ichor.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import name.levis.ichor.ui.design.IchorScaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import name.levis.ichor.ui.design.IchorTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import name.levis.ichor.TalosApp
import name.levis.ichor.data.ConfigRepository
import name.levis.ichor.data.UiPreferences
import name.levis.ichor.data.activeSummary
import name.levis.ichor.security.AppLock
import name.levis.ichor.security.lockRequired
import name.levis.ichor.ui.components.BackButton
import name.levis.ichor.ui.components.pageContent

/** Where the settings pages lead: the screens they open, and what follows deleting every cluster. */
class SettingsActions(
    val onReimport: () -> Unit,
    val onSupportBundle: () -> Unit,
    /** The saved packet captures, from Settings → Privacy (any cluster, or none). */
    val onCaptures: () -> Unit,
    val onActivity: () -> Unit,
    val onDiagnostics: () -> Unit,
    val onIntegrations: () -> Unit,
    val onChangelog: () -> Unit,
    val onLicenses: () -> Unit,
    val onSupportedIntegrations: () -> Unit,
    val onPluginIndex: () -> Unit,
    val onFunding: () -> Unit,
    val onPlus: () -> Unit,
    val onCleared: () -> Unit,
    /** Shows the demo tour again on the Talos demo home (adding the demo if it was removed). */
    val onReplayTour: suspend () -> Unit,
)

/** What a settings page reads and writes: the same stores the single Settings screen used. */
class SettingsStores(
    val configs: ConfigRepository,
    val uiPreferences: UiPreferences,
    val appLock: AppLock,
)

/** One group of Settings on its own page, titled like its row in the list. */
@Composable
fun SettingsPageScreen(page: SettingsPage, stores: SettingsStores, actions: SettingsActions, onBack: () -> Unit) {
    val config by stores.configs.config.collectAsStateWithLifecycle()
    val summary = config?.activeSummary
    val app = LocalContext.current.applicationContext as TalosApp
    val snackbar = remember { SnackbarHostState() }
    SettingsPageScaffold(page, snackbar, onBack) {
        when (page) {
            SettingsPage.APPEARANCE -> AppearanceSection(stores.uiPreferences, actions.onPlus)
            SettingsPage.SECURITY -> {
                KeyFallbackNotice(stores.configs, snackbar)
                SecuritySection(stores.appLock, stores.uiPreferences, required = lockRequired(config?.summary?.contexts.orEmpty()))
            }
            SettingsPage.PRIVACY -> PrivacySection(app, actions.onCaptures, actions.onSupportBundle)
            SettingsPage.ALERTS -> MonitoringSection(app)
            SettingsPage.AI -> AiSection(app)
            SettingsPage.GIT_HOSTS -> GitHostsSection(app)
            SettingsPage.PLUGINS -> PluginsSection(
                app.pluginRepository, stores.uiPreferences, actions.onPluginIndex,
                summary, actions.onSupportedIntegrations, actions.onIntegrations,
            )
            SettingsPage.KUBERNETES -> KubernetesSection(stores.appLock)
            SettingsPage.CLUSTERS ->
                ClustersSection(stores.configs, actions.onReimport, actions.onCleared)
            SettingsPage.SUPPORT ->
                SupportSection(summary, actions.onSupportBundle, actions.onActivity, actions.onDiagnostics)
            SettingsPage.ABOUT -> {
                AboutSection(actions.onChangelog, actions.onLicenses, actions.onFunding, actions.onPlus, actions.onReplayTour)
                UpdatesSection { app.updateManager }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPageScaffold(page: SettingsPage, snackbar: SnackbarHostState, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    IchorScaffold(
        topBar = {
            IchorTopAppBar(
                title = { Text(stringResource(page.title)) },
                navigationIcon = { BackButton(onBack) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.pageContent(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}
