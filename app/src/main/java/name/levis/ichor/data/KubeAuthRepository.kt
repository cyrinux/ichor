package name.levis.ichor.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import name.levis.ichor.model.DiscoveryProgress
import name.levis.ichor.model.KubeSignInInfo
import name.levis.ichor.model.isKube
import name.levis.ichor.model.SignInDiscoveredResult
import name.levis.ichor.model.SignInFailure
import name.levis.ichor.model.SignInProgress
import name.levis.ichor.model.SignInRenewal
import name.levis.ichor.model.SignInPrompt
import name.levis.ichor.model.SsoRoleChoice
import name.levis.ichor.model.TeleportClusters
import name.levis.ichorgo.Ichorgo
import name.levis.ichorgo.SignInListener
import name.levis.ichorgo.SignInRun
import java.util.concurrent.atomic.AtomicReference
import name.levis.ichor.ui.goErrorText

/** What an interactive sign-in reports: a prompt to show, then its end ([error] null on success or cancel). */
sealed interface SignInEvent {
    data class Prompt(val prompt: SignInPrompt) : SignInEvent
    data class Done(val error: String?) : SignInEvent
}

/**
 * Signs the stored kubeconfig clusters in (OIDC, EKS, GKE, AKS, DigitalOcean, Rancher), and the
 * talosconfig clusters managed by Sidero Omni (browser or service account key), and
 * finds clusters in a cloud account, through the Go core. What a sign-in keeps goes to the
 * [KubeAuthStore] the app registered. Only screens the user opened call this: background
 * checks and widgets never start a sign-in, their calls just fail with "sign-in required"
 * (a silent [GoogleTokenRenewer] renewal asks nobody, so it is not one). [onSignInChanged] hears
 * of each cluster whose sign-in was replaced or dropped.
 */
class KubeAuthRepository(
    private val configs: ConfigRepository,
    private val onSignInChanged: (context: String) -> Unit = {},
) {

    /** How the stored cluster [context] signs in; null for static credentials (or a Talos certificate). */
    suspend fun info(context: String): KubeSignInInfo? = withContext(Dispatchers.IO) {
        val json = if (isTalos(context)) Ichorgo.talosSignInInfo(talosYaml(), context) else Ichorgo.kubeSignInInfo(kubeYaml(), context)
        json.takeIf { it.isNotBlank() }?.let { TalosJson.decodeFromString(KubeSignInInfo.serializer(), it) }
    }

    /**
     * Signs [context] in with the [secrets] the user entered (checked by getting a token).
     * Throws with the core's message, which starts with the sign-in-required code when the
     * method goes on in the browser (EKS with IAM Identity Center).
     */
    suspend fun setCredentials(context: String, secrets: Map<String, String>) = withContext(Dispatchers.IO) {
        if (isTalos(context)) {
            Ichorgo.talosSetCredentials(talosYaml(), context, encodeSecrets(secrets))
        } else {
            Ichorgo.kubeSetCredentials(kubeYaml(), context, encodeSecrets(secrets))
        }
        onSignInChanged(context)
    }

    /** The browser sign-in in progress, to hand it what the browser came back with. */
    private val activeSignIn = AtomicReference<SignInRun?>(null)

    /**
     * Hands [callback] to the browser sign-in in progress: the URL the browser came back to
     * the app with, or the sign-in code the redirect page shows, pasted. The sign-in checks
     * it against its own state. False when none is in progress.
     */
    fun completeSignIn(callback: String): Boolean {
        val run = activeSignIn.get() ?: return false
        run.complete(callback)
        return true
    }

    /** Signs [context] in in the browser or with a device code; cancelling the collector stops it. */
    fun signIn(context: String): Flow<SignInEvent> = callbackFlow {
        val listener = signInListener()
        onSignInChanged(context)
        val run = if (isTalos(context)) {
            Ichorgo.startTalosSignIn(talosYaml(), context, listener)
        } else {
            Ichorgo.startKubeSignIn(kubeYaml(), context, listener)
        }
        activeSignIn.set(run)
        awaitClose {
            activeSignIn.compareAndSet(run, null)
            run.cancel()
        }
    }

    /** Forgets [context]'s sign-in (its tokens and the secrets entered). */
    suspend fun signOut(context: String) = withContext(Dispatchers.IO) {
        if (isTalos(context)) Ichorgo.talosSignOut(talosYaml(), context) else Ichorgo.kubeSignOut(kubeYaml(), context)
        onSignInChanged(context)
    }

    /** The Kubernetes clusters of the Teleport proxy [context] signs in at, each with its stored context. */
    suspend fun teleportClusters(context: String): TeleportClusters = withContext(Dispatchers.IO) {
        TalosJson.decodeFromString(TeleportClusters.serializer(), Ichorgo.kubeTeleportClusters(kubeYaml(), context))
    }

    /** Adds the Kubernetes cluster [kubeCluster] through [context]'s Teleport proxy; returns its new context. */
    suspend fun teleportAddCluster(context: String, kubeCluster: String): String = configs.addTeleportCluster(context, kubeCluster)

    /** Signs out of [context]'s Teleport proxy: every certificate of it, and who signed in there. */
    suspend fun teleportSignOutAll(context: String) = withContext(Dispatchers.IO) {
        Ichorgo.kubeTeleportSignOutAll(kubeYaml(), context)
        onSignInChanged(context)
    }

    /** Signs the account [email] in to the Omni instance at [endpoint] in the browser; cancelling stops it. */
    fun omniSignIn(endpoint: String, email: String): Flow<SignInEvent> = callbackFlow {
        val run = Ichorgo.startOmniAccountSignIn(endpoint, email, signInListener())
        awaitClose { run.cancel() }
    }

    /**
     * Runs the browser sign-in the [provider] discovery credentials [secrets] need (GKE with
     * the organisation's OAuth client) before [discover]; ends at once for credentials that
     * need none. The browser's way back reaches it through [completeSignIn]; cancelling stops it.
     */
    fun discoverSignIn(provider: String, secrets: Map<String, String>): Flow<SignInEvent> = callbackFlow {
        val run = Ichorgo.startDiscoverSignIn(provider, encodeSecrets(secrets), signInListener())
        activeSignIn.set(run)
        awaitClose {
            activeSignIn.compareAndSet(run, null)
            run.cancel()
        }
    }

    /**
     * The accounts and roles the discovery's IAM Identity Center sign-in may assume, when the
     * user has several to pick from; empty otherwise.
     */
    suspend fun discoverSignInChoices(): List<SsoRoleChoice> = withContext(Dispatchers.IO) {
        Ichorgo.discoverSignInChoices().takeIf { it.isNotBlank() }
            ?.let { TalosJson.decodeFromString(ListSerializer(SsoRoleChoice.serializer()), it) }
            .orEmpty()
    }

    /** Drops the session a discovery's sign-in got (the import screen closed). */
    fun forgetDiscoverSignIn() = Ichorgo.forgetDiscoverSignIn()

    /** A Go sign-in listener that sends its prompts and its end to this flow. */
    private fun ProducerScope<SignInEvent>.signInListener() = object : SignInListener {
        override fun onPrompt(json: String) {
            runCatching { TalosJson.decodeFromString(SignInPrompt.serializer(), json) }
                .onSuccess { trySend(SignInEvent.Prompt(it)) }
        }

        override fun onDone(errMessage: String) {
            trySend(SignInEvent.Done(errMessage.ifEmpty { null }?.let(::goErrorText)))
            close()
        }
    }

    /** Checks and stores an Omni service account [key]; returns the identity it signs as. */
    suspend fun omniServiceAccount(endpoint: String, key: String): String = withContext(Dispatchers.IO) {
        Ichorgo.setOmniServiceAccount(endpoint, key)
    }

    /** A talosconfig of the clusters [identity] sees on the Omni instance at [endpoint], for the preview. */
    suspend fun discoverOmni(endpoint: String, identity: String): String = withContext(Dispatchers.IO) {
        Ichorgo.discoverOmniClusters(endpoint, identity)
    }

    /** The fields each cloud's discovery asks for, by provider id. */
    suspend fun discoveryFields(): Map<String, List<String>> = withContext(Dispatchers.IO) {
        TalosJson.decodeFromString(MapSerializer(String.serializer(), ListSerializer(String.serializer())), Ichorgo.kubeDiscoverFields())
    }

    /** The providers whose discovery takes one of several credentials, each a field set, by provider id. */
    suspend fun discoveryOptions(): Map<String, List<List<String>>> = withContext(Dispatchers.IO) {
        TalosJson.decodeFromString(
            MapSerializer(String.serializer(), ListSerializer(ListSerializer(String.serializer()))),
            Ichorgo.kubeDiscoverOptions(),
        )
    }

    /** A kubeconfig of the clusters the [provider] account reaches with [secrets], for the import preview. */
    suspend fun discover(provider: String, secrets: Map<String, String>): String = withContext(Dispatchers.IO) {
        Ichorgo.discoverClusters(provider, encodeSecrets(secrets))
    }

    /** The read-only IAM policy OVHcloud discovery needs, for [endpoint] (eu, ca, us) and [project] when known. */
    suspend fun ovhKubePolicy(endpoint: String, project: String): String = withContext(Dispatchers.IO) { Ichorgo.ovhKubePolicy(endpoint, project) }

    /** How far the running [discover] got. */
    fun discoverProgress(): DiscoveryProgress = TalosJson.decodeFromString(DiscoveryProgress.serializer(), Ichorgo.discoverProgress())

    /**
     * Signs the contexts [names] in with the [secrets] that found them (discovery), one after
     * the other, those that sign in with credentials; [signInProgress] says how far it got.
     * Those that cannot (keys refused) are returned and show "Sign in" on their home; those
     * that need the user (a device or browser sign-in) are left to them.
     */
    suspend fun signInDiscovered(names: List<String>, secrets: Map<String, String>): List<SignInFailure> = withContext(Dispatchers.IO) {
        val kube = configs.config.value?.kubeYaml?.takeIf { it.isNotBlank() } ?: return@withContext emptyList()
        val raw = Ichorgo.signInDiscovered(kube, TalosJson.encodeToString(ListSerializer(String.serializer()), names), encodeSecrets(secrets))
        TalosJson.decodeFromString(SignInDiscoveredResult.serializer(), raw).failed
    }

    /** How far the running [signInDiscovered] got. */
    fun signInProgress(): SignInProgress = TalosJson.decodeFromString(SignInProgress.serializer(), Ichorgo.signInProgress())

    /**
     * Renews every signed-in cluster's token ahead of need (on foreground and before a
     * background check): an identity provider with an idle timeout keeps the session, and one
     * that ended it is found now. Contexts never signed in are left out; Omni ones are only
     * reported. Empty without a stored config.
     */
    suspend fun renewAll(): List<SignInRenewal> = withContext(Dispatchers.IO) {
        val stored = configs.config.value ?: return@withContext emptyList()
        if (stored.kubeYaml.isBlank() && stored.talosYaml.isBlank()) return@withContext emptyList()
        TalosJson.decodeFromString(ListSerializer(SignInRenewal.serializer()), Ichorgo.kubeRenewSignIns(stored.kubeYaml, stored.talosYaml))
    }

    /** Whether [context] is a talosconfig context (Omni signs those in); names are unique across both configs. */
    private fun isTalos(context: String): Boolean =
        configs.config.value?.summary?.contexts?.any { it.name == context && !it.isKube } == true

    private fun talosYaml(): String = configs.config.value?.talosYaml?.takeIf { it.isNotBlank() } ?: throw NoConfigException()

    private fun kubeYaml(): String = configs.config.value?.kubeYaml?.takeIf { it.isNotBlank() } ?: throw NoConfigException()

    private fun encodeSecrets(secrets: Map<String, String>): String =
        TalosJson.encodeToString(MapSerializer(String.serializer(), String.serializer()), secrets)
}
