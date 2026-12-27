package name.levis.ichor.ui.importconfig

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import name.levis.ichor.R
import name.levis.ichor.data.Access
import name.levis.ichor.data.ConfigRepository
import name.levis.ichor.model.ContextSummary
import name.levis.ichor.model.fittingChoices
import name.levis.ichor.model.lockedAdditions
import name.levis.ichor.model.lockedChoices
import name.levis.ichor.data.KubeAuthRepository
import name.levis.ichor.data.SignInEvent
import name.levis.ichor.model.ImportTextRoute
import name.levis.ichor.model.OMNI_SERVICE_ACCOUNT_KEY
import name.levis.ichor.data.TalosJson
import name.levis.ichor.model.SignInFailure
import name.levis.ichor.model.SignInProgress
import name.levis.ichor.model.SignInPrompt
import name.levis.ichor.model.SsoRoleChoice
import name.levis.ichor.model.TalosForm
import name.levis.ichor.model.DiscoveryProgress
import name.levis.ichor.model.DiscoveryProvider
import name.levis.ichor.model.signInNeeded
import name.levis.ichor.model.discoveryFields
import name.levis.ichor.model.discoveryOptions
import name.levis.ichor.model.importedContextNames
import name.levis.ichor.model.isKube
import name.levis.ichor.model.ConfigSummary
import name.levis.ichor.model.ImportChoice
import name.levis.ichor.model.ImportConflict
import name.levis.ichor.model.initialKubeChoices
import name.levis.ichor.model.takenNameChoices
import name.levis.ichor.ui.userMessage
import name.levis.ichorgo.Ichorgo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How often a running cloud discovery's (or its sign-ins') progress is read. */
private const val DISCOVER_PROGRESS_POLL_MS = 250L

sealed interface ImportState {
    data object Idle : ImportState

    /**
     * Adding the clusters of a Sidero Omni account: [running] while signing in or listing,
     * [prompt] the page to open while Omni waits for the user's confirmation. [initialValues]
     * prefill the fields from a scanned omnictl config or account talosconfig, and
     * [serviceAccount] opens on the service account key.
     */
    data class Omni(
        val running: Boolean = false,
        val prompt: SignInPrompt? = null,
        val error: String? = null,
        val initialValues: Map<String, String> = emptyMap(),
        val serviceAccount: Boolean = false,
    ) : ImportState

    /** Checking or saving; [signIn] while the clusters found in a cloud account are signed in. */
    data class Validating(val signIn: SignInProgress? = null) : ImportState

    /** The clusters found in a cloud account are added, but [failed] could not be signed in. */
    data class Added(val failed: List<SignInFailure>) : ImportState

    /**
     * A valid talosconfig, with its contexts named like stored ones ([conflicts]) and what the
     * user picked for each ([choices], one per conflict). [error] is a failed save, kept on
     * the preview so the choices can be fixed.
     */
    data class Preview(
        val yaml: String,
        val summary: ConfigSummary,
        val conflicts: List<ImportConflict> = emptyList(),
        val choices: List<ImportChoice> = conflicts.map { ImportChoice(it.index) },
        val takenNames: Set<Int> = emptySet(),
        val error: String? = null,
        /** The contexts over the user's cluster allowance (Play build): added, but locked until unlocked. */
        val locked: Set<Int> = emptySet(),
    ) : ImportState {
        val canImport: Boolean get() = takenNames.isEmpty()
    }

    /**
     * A kubeconfig: one row per context, each checked when it can be added ([choices], one per
     * context, by position; an unchecked one is skipped), with its conflicts as for a talosconfig.
     */
    data class KubePreview(
        val yaml: String,
        val summary: ConfigSummary,
        val conflicts: List<ImportConflict> = emptyList(),
        val choices: List<ImportChoice> = initialKubeChoices(summary),
        val takenNames: Set<Int> = emptySet(),
        val error: String? = null,
        /** The cloud credentials that found these clusters (discovery): the added ones sign in with them. */
        val discovery: Map<String, String>? = null,
        /** The AWS regions the discovery could not read: clusters there, if any, are not listed. */
        val refused: List<String> = emptyList(),
        /** Rows that cannot be checked next to the checked ones: over the cluster allowance (Play build). */
        val locked: Set<Int> = emptySet(),
    ) : ImportState {
        val canImport: Boolean get() = takenNames.isEmpty() && choices.any { !it.skip }

        // Holds credentials: never in a log line.
        override fun toString() = "KubePreview(${summary.contexts.size} contexts)"
    }

    /**
     * Adding clusters from a cloud account (K7): the credentials each provider takes, as
     * field sets (GKE: a service account key, gcloud user credentials, the organisation's
     * OAuth client or Sign in with Google), starting on the [initial] provider; [running]
     * while the account's clusters are listed, [error] when that failed.
     */
    data class Discover(
        val options: Map<DiscoveryProvider, List<List<String>>>,
        val initial: DiscoveryProvider? = null,
        val initialValues: Map<String, String> = emptyMap(),
        val running: Boolean = false,
        val error: String? = null,
        /** How far the running discovery got; null before the first reading. */
        val progress: DiscoveryProgress? = null,
        /** Waiting for the browser sign-in the credentials need, [prompt] once it has a page to open. */
        val signingIn: Boolean = false,
        val prompt: SignInPrompt? = null,
        /** The account needs a sign-in first (the discovery said so): the card says to sign in. */
        val needsSignIn: Boolean = false,
        /** After an IAM Identity Center sign-in, the accounts and roles to pick the ones to look in from. */
        val choices: List<SsoRoleChoice> = emptyList(),
    ) : ImportState {
        override fun toString() = "Discover($initial, running=$running)"
    }

    /** [messageRes], when set, is shown instead of [message]. */
    data class Invalid(val message: String, @StringRes val messageRes: Int? = null) : ImportState
    data object Saved : ImportState
}

class ImportViewModel(
    private val configs: ConfigRepository,
    private val auth: KubeAuthRepository,
    /** The Omni sign-in worked: the user is still in the browser, bring the app back. */
    private val onBrowserDone: () -> Unit = {},
    /** A demo was added ([kube]: the Kubernetes one); the Talos one offers its tour once. */
    private val onDemoSaved: (kube: Boolean) -> Unit = {},
    /** What the user may use: how many clusters the previews let through (unlimited without the paywall). */
    private val access: () -> Access = { Access.UNLIMITED },
) : ViewModel() {
    /** The browser sign-in in progress (Omni account, cloud discovery); cancelled on reset. */
    private var browserRun: Job? = null

    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)
    val state: StateFlow<ImportState> = _state.asStateFlow()

    /**
     * Validates text from any source (file, paste, QR, a file opened with the app) and shows a
     * preview. A compressed "ichor-config:" payload is expanded first; the app then tells a
     * kubeconfig from a talosconfig, the user does not pick.
     */
    fun submit(text: String) {
        _state.value = ImportState.Validating()
        viewModelScope.launch {
            _state.value = runCatching { preview(text) }.getOrElse { ImportState.Invalid(it.userMessage()) }
        }
    }

    /** Builds a talosconfig from the "Enter details" [form] and previews it like any other. */
    fun submitForm(form: TalosForm) {
        _state.value = ImportState.Validating()
        viewModelScope.launch {
            _state.value = runCatching {
                preview(withContext(Dispatchers.IO) { Ichorgo.buildTalosconfig(form.toJson()) })
            }.getOrElse { ImportState.Invalid(it.userMessage()) }
        }
    }

    private suspend fun preview(text: String): ImportState {
        val (yaml, kube) = withContext(Dispatchers.IO) {
            val decoded = Ichorgo.decodeImportText(text)
            decoded to Ichorgo.isKubeconfig(decoded)
        }
        val route = withContext(Dispatchers.IO) { TalosJson.decodeFromString(ImportTextRoute.serializer(), Ichorgo.classifyImportText(yaml)) }
        if (route.isGkeCredential) {
            return ImportState.Discover(
                discoveryOptions(auth.discoveryOptions(), discoveryFields(auth.discoveryFields())),
                initial = DiscoveryProvider.GKE, initialValues = mapOf(route.field to yaml),
            )
        }
        if (route.isEksIdentityCenter) {
            return ImportState.Discover(
                discoveryOptions(auth.discoveryOptions(), discoveryFields(auth.discoveryFields())),
                initial = DiscoveryProvider.EKS, initialValues = route.values,
            )
        }
        if (route.isOmni) return ImportState.Omni(initialValues = route.values, serviceAccount = route.field == OMNI_SERVICE_ACCOUNT_KEY)
        if (route.isAwsAccessKeys) return ImportState.Invalid("", R.string.kube_import_aws_keys_refused)
        return if (kube) {
            withAllowance(ImportState.KubePreview(yaml, configs.validateKube(yaml), configs.kubeImportConflicts(yaml)))
        } else {
            withAllowance(ImportState.Preview(yaml, configs.validate(yaml), configs.importConflicts(yaml)))
        }
    }

    private fun storedContexts(): List<ContextSummary> = configs.config.value?.summary?.contexts.orEmpty()

    /** [preview] with the contexts the allowance would lock marked (a talosconfig adds them all, locked). */
    private fun withAllowance(preview: ImportState.Preview): ImportState.Preview =
        preview.copy(locked = lockedAdditions(storedContexts(), preview.summary.contexts, access()))

    /** [preview] with only the checked rows that fit the allowance kept checked, and the rows that cannot be checked marked. */
    private fun withAllowance(preview: ImportState.KubePreview): ImportState.KubePreview {
        val stored = storedContexts()
        val adding = preview.summary.contexts
        val wanted = preview.choices.filter { !it.skip }.map { it.index }.toSet()
        val kept = fittingChoices(stored, adding, wanted, access())
        val choices = preview.choices.map { if (it.index in wanted && it.index !in kept) it.copy(skip = true) else it }
        return preview.copy(choices = choices, locked = lockedChoices(stored, adding, kept, access()))
    }

    /** Stores the conflict at [index] under [name] (blank: the suggested name). */
    fun rename(index: Int, name: String) = updateChoice(index) { it.copy(name = name) }

    /** Replaces the stored context of the same cluster with the conflict at [index], or not. */
    fun setReplace(index: Int, replace: Boolean) = updateChoice(index) { it.copy(replace = replace) }

    /** Adds the kubeconfig context at [index], or leaves it out; one over the allowance cannot be checked. */
    fun setIncluded(index: Int, included: Boolean) {
        val preview = _state.value as? ImportState.KubePreview
        if (included && preview != null && index in preview.locked) return
        updateChoice(index) { it.copy(skip = !included) }
    }

    private fun updateChoice(index: Int, change: (ImportChoice) -> ImportChoice) {
        when (val preview = _state.value) {
            is ImportState.Preview -> {
                val choices = preview.choices.map { if (it.index == index) change(it) else it }
                _state.value = preview.copy(choices = choices, takenNames = takenNames(preview.conflicts, choices, preview.summary), error = null)
            }
            is ImportState.KubePreview -> {
                val choices = preview.choices.map { if (it.index == index) change(it) else it }
                val next = withAllowance(preview.copy(choices = choices))
                _state.value = next.copy(takenNames = takenNames(preview.conflicts, next.choices, preview.summary), error = null)
            }
            else -> Unit
        }
    }

    private fun takenNames(conflicts: List<ImportConflict>, choices: List<ImportChoice>, summary: ConfigSummary): Set<Int> {
        val stored = configs.config.value?.summary?.contexts.orEmpty().map { it.name }.toSet()
        return takenNameChoices(conflicts, choices, stored, summary.contexts.map { it.name })
    }

    /** Shows the cloud providers whose clusters can be added from an account. */
    fun startDiscovery(provider: DiscoveryProvider? = null) {
        if (provider == DiscoveryProvider.OMNI) {
            _state.value = ImportState.Omni()
            return
        }
        _state.value = ImportState.Validating()
        viewModelScope.launch {
            _state.value = runCatching {
                ImportState.Discover(discoveryOptions(auth.discoveryOptions(), discoveryFields(auth.discoveryFields())), initial = provider)
            }
                .getOrElse { ImportState.Invalid(it.userMessage()) }
        }
    }

    /**
     * Lists the clusters the [provider] account reaches with [secrets] and shows them in the
     * kubeconfig preview; the clusters added then sign in with the same [secrets].
     */
    fun discover(provider: DiscoveryProvider, secrets: Map<String, String>) {
        val discover = _state.value as? ImportState.Discover ?: return
        if (discover.running) return
        _state.value = discover.copy(running = true, error = null, progress = null, needsSignIn = false)
        viewModelScope.launch {
            val poll = launch { pollDiscoverProgress() }
            val next = runCatching {
                val yaml = auth.discover(provider.id, secrets)
                val refused = runCatching { auth.discoverProgress().refused }.getOrDefault(emptyList())
                withAllowance(
                    ImportState.KubePreview(yaml, configs.validateKube(yaml), configs.kubeImportConflicts(yaml), discovery = secrets, refused = refused),
                )
            }.getOrElse {
                if (signInNeeded(it.message) != null) {
                    // The roles were offered by a session that ended: sign in again first.
                    discover.copy(running = false, needsSignIn = true, choices = emptyList())
                } else {
                    discover.copy(running = false, error = it.userMessage())
                }
            }
            poll.cancel()
            _state.value = next
        }
    }

    /**
     * Runs the browser sign-in the [provider] credentials [secrets] need (the organisation's
     * OAuth client, IAM Identity Center), then lists the account's clusters as [discover]
     * does; with several AWS accounts and roles, the card shows them to pick from first.
     */
    fun discoverWithSignIn(provider: DiscoveryProvider, secrets: Map<String, String>) {
        val discover = _state.value as? ImportState.Discover ?: return
        if (discover.running) return
        val idle = discover.copy(running = false, signingIn = false, prompt = null, error = null, needsSignIn = false, progress = null, choices = emptyList())
        _state.value = idle.copy(running = true, signingIn = true)
        browserRun = viewModelScope.launch {
            try {
                var failure: String? = null
                auth.discoverSignIn(provider.id, secrets).collect { event ->
                    when (event) {
                        is SignInEvent.Prompt -> _state.value = idle.copy(running = true, signingIn = true, prompt = event.prompt)
                        is SignInEvent.Done -> failure = event.error
                    }
                }
                val error = failure
                if (error != null) {
                    _state.value = idle.copy(error = error)
                    return@launch
                }
                onBrowserDone()
                val choices = auth.discoverSignInChoices()
                _state.value = idle.copy(choices = choices)
                if (choices.isEmpty()) discover(provider, secrets)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = idle.copy(error = e.userMessage())
            }
        }
    }

    /** Stops waiting for the discovery's browser sign-in; the credentials show again. */
    fun cancelDiscoverSignIn() {
        browserRun?.cancel()
        browserRun = null
        val discover = _state.value as? ImportState.Discover ?: return
        _state.value = discover.copy(running = false, signingIn = false, prompt = null)
    }

    /** The sign-in code a web redirect page showed, pasted when the browser did not come back. */
    fun completeSignInWithCode(code: String) {
        if (code.isNotBlank()) auth.completeSignIn(code.trim())
    }

    /** Google's sign-in gave no token: [message] on the card. */
    fun discoverFailed(message: String) {
        val discover = _state.value as? ImportState.Discover ?: return
        _state.value = discover.copy(running = false, error = message)
    }

    /** Shows how far the running discovery got until it is cancelled. */
    private suspend fun pollDiscoverProgress() {
        while (true) {
            delay(DISCOVER_PROGRESS_POLL_MS)
            val progress = runCatching { auth.discoverProgress() }.getOrNull() ?: continue
            val current = _state.value as? ImportState.Discover ?: return
            if (current.running && progress.running) _state.value = current.copy(progress = progress)
        }
    }

    /** Signs [email] in to Omni at [endpoint] in the browser, then previews the account's clusters. */
    fun omniAccount(endpoint: String, email: String) {
        val omni = _state.value as? ImportState.Omni ?: return
        if (omni.running) return
        _state.value = omni.copy(running = true, error = null)
        browserRun = viewModelScope.launch {
            try {
                var failure: String? = null
                auth.omniSignIn(endpoint, email).collect { event ->
                    when (event) {
                        is SignInEvent.Prompt -> _state.value = ImportState.Omni(running = true, prompt = event.prompt)
                        is SignInEvent.Done -> failure = event.error
                    }
                }
                val error = failure
                if (error != null) {
                    _state.value = ImportState.Omni(error = error)
                    return@launch
                }
                onBrowserDone()
                _state.value = ImportState.Omni(running = true)
                omniPreview(endpoint, email)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ImportState.Omni(error = e.userMessage())
            }
        }
    }

    /** Checks the service account [key] against Omni at [endpoint], then previews its clusters. */
    fun omniServiceAccount(endpoint: String, key: String) {
        val omni = _state.value as? ImportState.Omni ?: return
        if (omni.running) return
        _state.value = omni.copy(running = true, error = null)
        browserRun = viewModelScope.launch {
            try {
                omniPreview(endpoint, auth.omniServiceAccount(endpoint, key))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = ImportState.Omni(error = e.userMessage())
            }
        }
    }

    private suspend fun omniPreview(endpoint: String, identity: String) {
        val yaml = auth.discoverOmni(endpoint, identity)
        _state.value = withAllowance(ImportState.Preview(yaml, configs.validate(yaml), configs.importConflicts(yaml)))
    }

    fun confirm() {
        /** Saves, and returns the clusters that could not be signed in. */
        val save: suspend () -> List<SignInFailure> = when (val preview = _state.value) {
            is ImportState.Preview -> if (preview.canImport) ({ configs.save(preview.yaml, preview.choices); emptyList() }) else return
            is ImportState.KubePreview -> if (preview.canImport) ({ saveKube(preview) }) else return
            else -> return
        }
        val preview = _state.value
        _state.value = ImportState.Validating()
        viewModelScope.launch {
            _state.value = runCatching { save() }.fold(
                onSuccess = { failed -> if (failed.isEmpty()) ImportState.Saved else ImportState.Added(failed) },
                onFailure = { failed(preview, it.userMessage()) },
            )
        }
    }

    /**
     * Stores the kept contexts of [preview]; those found in a cloud account sign in with its
     * credentials, one after the other, the screen naming each. Returns those that could not.
     */
    private suspend fun saveKube(preview: ImportState.KubePreview): List<SignInFailure> = coroutineScope {
        val before = configs.config.value?.summary?.contexts.orEmpty().map { it.name }.toSet()
        configs.saveKube(preview.yaml, preview.choices)
        val secrets = preview.discovery ?: return@coroutineScope emptyList()
        val after = configs.config.value?.summary?.contexts.orEmpty().filter { it.isKube }.map { it.name }
        val poll = launch { pollSignInProgress() }
        try {
            auth.signInDiscovered(importedContextNames(before, after, preview.conflicts, preview.choices), secrets)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The clusters are stored: those not signed in say so on their home.
            emptyList()
        } finally {
            poll.cancel()
        }
    }

    /** Shows which cluster the import is signing in until it is cancelled. */
    private suspend fun pollSignInProgress() {
        while (true) {
            delay(DISCOVER_PROGRESS_POLL_MS)
            val progress = runCatching { auth.signInProgress() }.getOrNull() ?: continue
            if (progress.running && _state.value is ImportState.Validating) _state.value = ImportState.Validating(progress)
        }
    }

    /** The import with sign-in failures was seen: leave the import screen. */
    fun finishAdded() {
        if (_state.value is ImportState.Added) _state.value = ImportState.Saved
    }

    /** [preview] again, with the save's [error]. */
    private fun failed(preview: ImportState, error: String): ImportState = when (preview) {
        is ImportState.Preview -> preview.copy(error = error)
        is ImportState.KubePreview -> preview.copy(error = error)
        else -> ImportState.Invalid(error)
    }

    fun reset() {
        browserRun?.cancel()
        browserRun = null
        auth.forgetDiscoverSignIn()
        _state.value = ImportState.Idle
    }

    override fun onCleared() {
        auth.forgetDiscoverSignIn()
    }

    /** Adds the Talos demo, or with [kube] the Kubernetes one (a kubeconfig cluster). */
    fun startDemo(kube: Boolean) {
        if (_state.value is ImportState.Validating || _state.value is ImportState.Saved) return
        _state.value = ImportState.Validating()
        viewModelScope.launch {
            _state.value = runCatching { if (kube) configs.saveKubeDemo() else configs.saveDemo() }.fold(
                onSuccess = {
                    onDemoSaved(kube)
                    ImportState.Saved
                },
                onFailure = { ImportState.Invalid(it.userMessage()) },
            )
        }
    }
}
