package name.levis.ichor.ui.changelog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import name.levis.ichor.ui.design.IchorScaffold
import androidx.compose.material3.Text
import name.levis.ichor.ui.design.IchorTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import name.levis.ichor.security.findFragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import name.levis.ichor.BuildConfig
import name.levis.ichor.R
import name.levis.ichor.data.ChangelogRepository
import name.levis.ichor.model.Changelog
import name.levis.ichor.model.ChangelogRelease
import name.levis.ichor.ui.LoadingViewModel
import name.levis.ichor.ui.UiState
import name.levis.ichor.ui.app
import name.levis.ichor.ui.components.BackButton
import name.levis.ichor.ui.components.InfoBox
import name.levis.ichor.ui.components.LoadingBox
import name.levis.ichor.ui.factory
import name.levis.ichor.ui.components.pageContent

class ChangelogViewModel(private val changelog: ChangelogRepository) : LoadingViewModel<Changelog>() {
    override suspend fun fetch() = changelog.bundled()
}

/** The full release history bundled with the app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangelogScreen(
    onBack: () -> Unit,
    vm: ChangelogViewModel = viewModel(factory = factory { ChangelogViewModel(app.changelogRepository) }),
) {
    val state by vm.state.collectAsStateWithLifecycle()

    IchorScaffold(
        topBar = {
            IchorTopAppBar(
                title = { Text(stringResource(R.string.changelog_title)) },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { padding ->
        val releases = (state as? UiState.Loaded)?.data?.releases
        when {
            state == UiState.Loading -> LoadingBox(Modifier.pageContent(padding))
            // Missing or corrupt asset: nothing to show, and nothing the user can do about it.
            releases.isNullOrEmpty() -> InfoBox(stringResource(R.string.changelog_empty), Modifier.pageContent(padding))
            else -> LazyColumn(
                Modifier.pageContent(padding).fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(releases, key = { "${it.buildNumber}|${it.version}" }) { release ->
                    ReleaseNotes(release)
                    HorizontalDivider(Modifier.padding(top = 12.dp))
                }
            }
        }
    }
}

/** Decides once per launch whether "What's new" is due; survives rotation. */
class WhatsNewViewModel(private val changelog: ChangelogRepository) : ViewModel() {
    private val _releases = MutableStateFlow<List<ChangelogRelease>?>(null)
    val releases: StateFlow<List<ChangelogRelease>?> = _releases.asStateFlow()
    private val _settled = MutableStateFlow(false)

    /** Whether nothing is or will be shown this launch: asked and empty, or dismissed. What may show next waits for it. */
    val settled: StateFlow<Boolean> = _settled.asStateFlow()

    init {
        viewModelScope.launch {
            val pending = changelog.pendingWhatsNew()
            _releases.value = pending
            _settled.value = pending == null
        }
    }

    /** Closes the dialog for good: this build is recorded as seen. */
    fun dismiss() {
        changelog.markSeen()
        _releases.value = null
        _settled.value = true
    }
}

/** The activity's [WhatsNewViewModel]: asked once per launch, not each time the overview is re-entered. */
@Composable
fun rememberWhatsNew(): WhatsNewViewModel = viewModel(
    viewModelStoreOwner = LocalContext.current.findFragmentActivity() ?: checkNotNull(LocalViewModelStoreOwner.current),
    factory = factory { WhatsNewViewModel(app.changelogRepository) },
)

/**
 * Shows "What's new" once after an update. Placed on the overview, so it comes after the
 * app lock and never over the import screen.
 */
@Composable
fun WhatsNewHost(
    onFullChangelog: () -> Unit,
    vm: WhatsNewViewModel = rememberWhatsNew(),
) {
    val releases by vm.releases.collectAsStateWithLifecycle()
    releases?.let {
        WhatsNewDialog(
            versionName = BuildConfig.VERSION_NAME,
            releases = it,
            onFullChangelog = {
                vm.dismiss()
                onFullChangelog()
            },
            onDismiss = vm::dismiss,
        )
    }
}
