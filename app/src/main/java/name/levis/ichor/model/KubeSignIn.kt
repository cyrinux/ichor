package name.levis.ichor.model

import androidx.annotation.StringRes
import kotlinx.serialization.Serializable
import name.levis.ichor.R

// Mirrors go/ichorgo/kube_auth.go (KubeSignInInfo), kube_auth_oidc.go (signInPrompt) and
// kube_discover.go (KubeDiscoverFields): signing kubeconfig clusters in, and finding them in a
// cloud account.

/** How a stored kubeconfig cluster signs in (KubeSignInInfo); none for static credentials. */
@Serializable
data class KubeSignInInfo(
    val method: String = "",
    /** [KIND_BROWSER] (OIDC, device code included) or [KIND_CREDENTIALS] ([fields] to ask for). */
    val kind: String = KIND_BROWSER,
    val fields: List<String> = emptyList(),
    /** Alternative field sets: EKS asks for IAM Identity Center or access keys. */
    val options: List<List<String>> = emptyList(),
    /** The non-secret fields of the last sign-in, shown again so renewing it only needs confirming. */
    val values: Map<String, String> = emptyMap(),
    val signedIn: Boolean = false,
    val user: String = "",
    /** When a new sign-in will be needed, unix seconds; 0 when unknown. */
    val sessionExpires: Long = 0,
    /** The accounts and roles an IAM Identity Center sign-in may assume, when several: the user picks one. */
    val choices: List<SsoRoleChoice> = emptyList(),
) {
    /** The field sets to choose from: [options], else [fields] alone. */
    val fieldSets: List<List<String>> get() = options.ifEmpty { listOf(fields) }

    /** The field set to show first: the one the last sign-in filled, else the first. */
    val rememberedOption: Int get() = fieldSets.indexOfFirst { set -> set.any { values[it].orEmpty().isNotBlank() } }.coerceAtLeast(0)

    companion object {
        const val KIND_BROWSER = "browser"
        const val KIND_CREDENTIALS = "credentials"
    }
}

/** An AWS account and a role IAM Identity Center lets the signed-in user assume. */
@Serializable
data class SsoRoleChoice(val accountId: String = "", val accountName: String = "", val roleName: String = "") {
    /** "<account name> · <role>", the account ID when the account has no name. */
    val label: String get() = "${accountName.ifBlank { accountId }} · $roleName"

    /** This account and role are the ones [values] name (an imported ~/.aws/config profile). */
    fun matches(values: Map<String, String>): Boolean = accountId == values[AWS_ACCOUNT_ID] && roleName == values[AWS_ROLE_NAME]

    /** The fields that sign in with this role: the start URL and region of [values], this account and role. */
    fun credentials(values: Map<String, String>): Map<String, String> =
        values.filterKeys { it == AWS_SSO_START_URL || it == AWS_SSO_REGION } + mapOf(AWS_ACCOUNT_ID to accountId, AWS_ROLE_NAME to roleName)
}

/** EKS's IAM Identity Center fields (go/ichorgo/kube_auth_eks.go). */
const val AWS_SSO_START_URL = "awsSsoStartUrl"
const val AWS_SSO_REGION = "awsSsoRegion"
const val AWS_ACCOUNT_ID = "awsAccountId"
const val AWS_ROLE_NAME = "awsRoleName"

/** EKS discovery's optional regions to read with IAM Identity Center (go/ichorgo/kube_discover_eks.go). */
const val AWS_REGIONS = "awsRegions"

/** EKS discovery's roles to read clusters with: "<accountId>/<roleName>", space separated. */
const val AWS_ROLE_SELECTION = "awsRoleSelection"

/** The [AWS_ROLE_SELECTION] value for [choices]. */
fun roleSelection(choices: Collection<SsoRoleChoice>): String = choices.joinToString(" ") { "${it.accountId}/${it.roleName}" }

/** What an interactive sign-in asks the user to do: open a page, or enter a code on one. */
@Serializable
data class SignInPrompt(
    /** [KIND_BROWSER]: open [url], it comes back by itself; [KIND_DEVICE]: show [userCode], open [url]. */
    val kind: String = "",
    val url: String = "",
    val userCode: String = "",
    val verificationUrl: String = "",
    val redirectPrefix: String = "",
    /** Seconds the device code stays valid; 0 when unknown. */
    val expiresIn: Int = 0,
) {
    val isDevice: Boolean get() = kind == KIND_DEVICE

    companion object {
        const val KIND_BROWSER = "browser"
        const val KIND_DEVICE = "device"
    }
}

/** The code a Go core error starts with when the cluster needs a sign-in (Ichorgo.KubeSignInRequired). */
const val KUBE_SIGN_IN_REQUIRED = "kube-sign-in-required"

/** A call refused for want of a sign-in: the [method] (may be "") and why, as the core said (may be ""). */
data class SignInNeeded(val method: String, val reason: String)

private val SIGN_IN_REQUIRED = Regex("""^$KUBE_SIGN_IN_REQUIRED: sign in to this cluster \(([^)]*)\)(?:: (.*))?$""", RegexOption.DOT_MATCHES_ALL)

/**
 * The sign-in a failed call asks for, from its error [message], null when it failed for
 * another reason. The code may follow what wrapped it ("kube nodes: kube-sign-in-required: …").
 */
fun signInNeeded(message: String?): SignInNeeded? {
    val at = message?.indexOf(KUBE_SIGN_IN_REQUIRED) ?: -1
    if (at < 0) return null
    val text = message!!.substring(at).trim()
    SIGN_IN_REQUIRED.matchEntire(text)?.let { return SignInNeeded(it.groupValues[1], it.groupValues[2].trim()) }
    return SignInNeeded("", text.removePrefix(KUBE_SIGN_IN_REQUIRED).trimStart(':', ' '))
}

/** The sign-in method's short name, for "Sign in with …"; null for one the app does not know. */
@StringRes
fun signInMethodName(method: String): Int? = when (method) {
    "oidc" -> R.string.kube_signin_method_oidc
    "eks" -> R.string.kube_signin_method_eks
    "gke" -> R.string.kube_signin_method_gke
    "azure" -> R.string.kube_signin_method_azure
    "digitalocean" -> R.string.kube_signin_method_digitalocean
    "rancher" -> R.string.kube_signin_method_rancher
    "omni" -> R.string.kube_signin_method_omni
    "omni-service-account" -> R.string.kube_signin_method_omni_sa
    METHOD_TELEPORT -> R.string.kube_signin_method_teleport
    else -> null
}

/** The EKS sign-in method: IAM Identity Center or access keys (go/ichorgo/kube_auth_eks.go). */
const val METHOD_EKS = "eks"

/**
 * Retry on a cluster that cannot be reached signs in again instead: an EKS session (IAM
 * Identity Center) ends without the API server saying so in words the core can tell apart.
 */
fun retrySignsIn(method: String): Boolean = method == METHOD_EKS

/**
 * The fields to submit at once to renew the last IAM Identity Center sign-in, so the AWS page
 * opens without a form to confirm; null when there is a choice to make or a field to type.
 */
fun KubeSignInInfo.renewalFields(): List<String>? {
    if (choices.isNotEmpty()) return null
    val fields = fieldSets.getOrNull(rememberedOption) ?: return null
    return fields.takeIf { AWS_SSO_START_URL in it && credentialsComplete(it, values) }
}

/** The Teleport sign-in method (a kubeconfig written by tsh kube login). */
const val METHOD_TELEPORT = "teleport"

/** Who is signed in at the Teleport proxy, for a cluster with no certificate of its own yet. */
const val TELEPORT_USER = "teleportUser"

/** One Kubernetes cluster of a Teleport proxy the stored kubeconfig reaches (Go KubeTeleportClusters). */
@Serializable
data class TeleportCluster(
    val name: String = "",
    /** The stored context that reaches it. */
    val context: String = "",
    val signedIn: Boolean = false,
    /** The certificate's end, unix seconds; 0 when not signed in. */
    val expires: Long = 0,
)

/** The Kubernetes clusters of a Teleport proxy, and who is signed in there ("" when nobody). */
@Serializable
data class TeleportClusters(
    val proxy: String = "",
    val teleportCluster: String = "",
    val user: String = "",
    val clusters: List<TeleportCluster> = emptyList(),
)

/** A Kubernetes cluster added by name (Go KubeTeleportAddCluster): the kubeconfig to store and its new context. */
@Serializable
data class TeleportAdded(val kubeconfig: String = "", val context: String = "")

/** The values a Teleport sign-in shows, read-only, with their labels, in order. */
val TELEPORT_VALUES: List<Pair<String, Int>> = listOf(
    "teleportProxy" to R.string.kube_signin_teleport_proxy,
    "teleportCluster" to R.string.kube_signin_teleport_cluster,
    "kubeCluster" to R.string.kube_signin_teleport_kube_cluster,
    "teleportConnector" to R.string.kube_signin_teleport_connector,
)

/** How a sign-in or discovery field is entered. */
enum class FieldKind { TEXT, SECRET, JSON }

/** A credentials field: what it is called and how it is typed. */
data class CredentialField(val name: String, @StringRes val label: Int, val kind: FieldKind, val optional: Boolean = false)

/** The Go core's field names, with their label and kind; an unknown name shows as itself. */
private val FIELDS = listOf(
    CredentialField("awsAccessKeyId", R.string.kube_field_aws_access_key, FieldKind.TEXT),
    CredentialField("awsSecretAccessKey", R.string.kube_field_aws_secret_key, FieldKind.SECRET),
    CredentialField("awsSessionToken", R.string.kube_field_aws_session_token, FieldKind.SECRET, optional = true),
    CredentialField(AWS_SSO_START_URL, R.string.kube_field_aws_sso_start_url, FieldKind.TEXT),
    CredentialField(AWS_SSO_REGION, R.string.kube_field_aws_sso_region, FieldKind.TEXT),
    // Picked from a list after the IAM Identity Center sign-in, unless typed.
    CredentialField(AWS_ACCOUNT_ID, R.string.kube_field_aws_account_id, FieldKind.TEXT, optional = true),
    CredentialField(AWS_ROLE_NAME, R.string.kube_field_aws_role_name, FieldKind.TEXT, optional = true),
    CredentialField("awsRegion", R.string.kube_field_aws_region, FieldKind.TEXT),
    CredentialField(AWS_REGIONS, R.string.kube_field_aws_regions, FieldKind.TEXT, optional = true),
    CredentialField("gcpServiceAccountJson", R.string.kube_field_gcp_service_account, FieldKind.JSON),
    CredentialField(GCP_USER_CREDENTIALS, R.string.kube_field_gcp_user_credentials, FieldKind.JSON),
    CredentialField(GCP_PROJECTS, R.string.kube_field_gcp_projects, FieldKind.TEXT, optional = true),
    CredentialField(GCP_OAUTH_CLIENT_ID, R.string.kube_field_gcp_oauth_client_id, FieldKind.TEXT),
    CredentialField("gcpOAuthClientSecret", R.string.kube_field_gcp_oauth_client_secret, FieldKind.SECRET),
    CredentialField("gcpOAuthRedirectUrl", R.string.kube_field_gcp_oauth_redirect, FieldKind.TEXT, optional = true),
    CredentialField(GCP_LOGIN_CONFIG, R.string.kube_field_gcp_login_config, FieldKind.JSON),
    CredentialField("azureTenantId", R.string.kube_field_azure_tenant, FieldKind.TEXT),
    CredentialField("azureSubscriptionId", R.string.kube_field_azure_subscription, FieldKind.TEXT),
    CredentialField("azureClientId", R.string.kube_field_azure_client_id, FieldKind.TEXT),
    CredentialField("azureClientSecret", R.string.kube_field_azure_client_secret, FieldKind.SECRET),
    CredentialField("doApiToken", R.string.kube_field_do_token, FieldKind.SECRET),
    CredentialField("rancherServer", R.string.kube_field_rancher_server, FieldKind.TEXT),
    CredentialField("rancherApiKey", R.string.kube_field_rancher_key, FieldKind.SECRET),
    CredentialField(OVH_ENDPOINT, R.string.kube_field_ovh_endpoint, FieldKind.TEXT, optional = true),
    CredentialField(OVH_CLIENT_ID, R.string.kube_field_ovh_client_id, FieldKind.TEXT),
    CredentialField(OVH_CLIENT_SECRET, R.string.kube_field_ovh_client_secret, FieldKind.SECRET),
    CredentialField(OVH_PROJECTS, R.string.kube_field_ovh_projects, FieldKind.TEXT, optional = true),
    CredentialField("serviceAccountKey", R.string.kube_field_omni_service_account_key, FieldKind.SECRET),
    CredentialField("omniUrl", R.string.omni_field_url, FieldKind.TEXT),
    CredentialField("omniEmail", R.string.omni_field_email, FieldKind.TEXT),
).associateBy { it.name }

/** The field [name], or null when the core asks for one the app does not know (shown by name, as a secret). */
fun credentialField(name: String): CredentialField? = FIELDS[name]

/** Whether every required field of [fields] has a value in [values]; a marker needs none. */
fun credentialsComplete(fields: List<String>, values: Map<String, String>): Boolean =
    fields.all { it == GCP_GCLOUD_SIGN_IN || credentialField(it)?.optional == true || values[it].orEmpty().isNotBlank() }

/** The values of [fields] to send, trimmed, empty ones left out; gcloud's sign-in sends its marker. */
fun credentialsFor(fields: List<String>, values: Map<String, String>): Map<String, String> =
    fields.mapNotNull { name ->
        if (name == GCP_GCLOUD_SIGN_IN) name to "1" else values[name]?.trim()?.takeIf { it.isNotEmpty() }?.let { name to it }
    }.toMap()

/** GKE's field for the application_default_credentials.json gcloud writes for a Google account. */
const val GCP_USER_CREDENTIALS = "gcpUserCredentialsJson"

/** OVHcloud discovery's fields (DiscoverClusters "ovh"): endpoint eu, ca or us, a service account, optional project IDs. */
const val OVH_ENDPOINT = "ovhEndpoint"
const val OVH_CLIENT_ID = "ovhClientId"
const val OVH_CLIENT_SECRET = "ovhClientSecret"
const val OVH_PROJECTS = "ovhProjects"

/** GKE discovery's optional project IDs, for a Google account in a large organisation. */
const val GCP_PROJECTS = "gcpProjects"

/** GKE's "Sign in with Google" option (Play build): a marker, never a text field. */
const val GCP_GOOGLE_SIGN_IN = "gcpGoogleSignIn"

/**
 * GKE's "Your Google account (like gcloud)" option: the browser sign-in with gcloud's own
 * client, on every build. A marker drawn as a Sign in button, never a text field.
 */
const val GCP_GCLOUD_SIGN_IN = "gcpGcloudSignIn"

/** GKE's field for a workforce identity login config (browser sign-in at the organisation's identity provider). */
const val GCP_LOGIN_CONFIG = "gcpLoginConfigJson"

/** GKE's field for the client ID of the organisation's own OAuth client (browser sign-in). */
const val GCP_OAUTH_CLIENT_ID = "gcpOAuthClientId"

/**
 * The label of an alternative field set: EKS asks for IAM Identity Center or access keys, GKE
 * for a service account key or gcloud user credentials.
 */
@StringRes
fun fieldSetLabel(fields: List<String>): Int = when {
    AWS_SSO_START_URL in fields -> R.string.kube_signin_option_aws_sso
    "awsAccessKeyId" in fields -> R.string.kube_signin_option_aws_keys
    "gcpServiceAccountJson" in fields -> R.string.kube_signin_option_gcp_service_account
    GCP_USER_CREDENTIALS in fields -> R.string.kube_signin_option_gcp_user
    GCP_OAUTH_CLIENT_ID in fields -> R.string.kube_signin_option_gcp_oauth
    GCP_GCLOUD_SIGN_IN in fields -> R.string.kube_signin_option_gcp_gcloud
    GCP_LOGIN_CONFIG in fields -> R.string.kube_signin_option_gcp_workforce
    GCP_GOOGLE_SIGN_IN in fields -> R.string.kube_signin_option_google
    else -> R.string.kube_signin_option_other
}

/** A cloud whose clusters discovery lists (DiscoverClusters' provider). */
enum class DiscoveryProvider(val id: String, @StringRes val label: Int) {
    EKS("eks", R.string.kube_signin_method_eks),
    GKE("gke", R.string.kube_signin_method_gke),
    AKS("aks", R.string.kube_signin_method_azure),
    DIGITALOCEAN("digitalocean", R.string.kube_signin_method_digitalocean),
    RANCHER("rancher", R.string.kube_signin_method_rancher),
    OVH("ovh", R.string.kube_signin_method_ovh),
    /** Talos clusters of a Sidero Omni account (talosconfigs, not kubeconfigs): see OmniCard. */
    OMNI("omni", R.string.kube_signin_method_omni),
}

/**
 * How far a running cloud discovery got (DiscoverProgress): GKE with a Google account reads
 * many projects, EKS with IAM Identity Center many regions. [projects] is 0 while they are
 * still being listed; [refused] is the AWS regions that would not list clusters; [current] the
 * projects (regions) being read right now; [found] the first clusters found ([clusters] counts them all).
 */
@Serializable
data class DiscoveryProgress(
    val running: Boolean = false,
    val projects: Int = 0,
    val scanned: Int = 0,
    val clusters: Int = 0,
    val refused: List<String> = emptyList(),
    val current: List<String> = emptyList(),
    val found: List<String> = emptyList(),
) {
    /** The clusters counted but not named in [found]. */
    val foundMore: Int get() = (clusters - found.size).coerceAtLeast(0)
}

/**
 * How far the sign-ins after a cloud import got (SignInProgress): [done] of [total] clusters,
 * [current] the one being signed in, [failed] those that could not be.
 */
@Serializable
data class SignInProgress(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val current: String = "",
    val failed: List<String> = emptyList(),
)

/** A discovered cluster SignInDiscovered could not sign in, and why. */
@Serializable
data class SignInFailure(val name: String, val error: String)

@Serializable
data class SignInDiscoveredResult(val failed: List<SignInFailure> = emptyList())

/** The fields each provider asks for (KubeDiscoverFields), only for the providers the app shows. */
fun discoveryFields(byProvider: Map<String, List<String>>): Map<DiscoveryProvider, List<String>> =
    DiscoveryProvider.entries.mapNotNull { p -> byProvider[p.id]?.takeIf { it.isNotEmpty() }?.let { p to it } }.toMap()

/**
 * The credentials each provider of [fields] takes, as field sets: those KubeDiscoverOptions
 * lists ([byProvider]; GKE: a service account key or gcloud user credentials), else its one set.
 */
fun discoveryOptions(byProvider: Map<String, List<List<String>>>, fields: Map<DiscoveryProvider, List<String>>): Map<DiscoveryProvider, List<List<String>>> =
    fields.mapValues { (p, set) -> byProvider[p.id]?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() } ?: listOf(set) }

/**
 * A discovery credential set that signs in in the browser first (the organisation's OAuth
 * client, gcloud's, a workforce login config, or IAM Identity Center).
 */
fun discoveryNeedsSignIn(fields: List<String>): Boolean =
    GCP_OAUTH_CLIENT_ID in fields || GCP_GCLOUD_SIGN_IN in fields || GCP_LOGIN_CONFIG in fields || AWS_SSO_START_URL in fields

/** A discovery credential set that is Google's own sign-in (Play build): a button, nothing to type but the projects. */
fun discoveryUsesGoogle(fields: List<String>): Boolean = GCP_GOOGLE_SIGN_IN in fields

/**
 * The stored names of the contexts an import added: names that were not stored [before] and
 * are [after], plus the stored contexts the import replaced (see [ImportChoice.replace]).
 */
fun importedContextNames(
    before: Collection<String>,
    after: List<String>,
    conflicts: List<ImportConflict>,
    choices: List<ImportChoice>,
): List<String> {
    val replaced = choices.filter { it.replace && !it.skip }
        .mapNotNull { choice -> conflicts.firstOrNull { it.index == choice.index }?.sameAs }
        .toSet()
    return after.filter { it !in before || it in replaced }
}

/**
 * One cluster's proactive renewal (go/ichorgo/kube_auth_renew.go, KubeRenewSignIns): [kind]
 * "kube" or "talos" (an Omni context, reported only), [status] one of the STATUS_ constants.
 */
@Serializable
data class SignInRenewal(
    val context: String = "",
    val kind: String = "",
    val method: String = "",
    val status: String = "",
    /** The current token's end and when a new sign-in will be needed, unix seconds; 0 when unknown. */
    val expires: Long = 0,
    val sessionExpires: Long = 0,
    val reason: String = "",
) {
    /** The identity provider ended the session: only the user can sign in again. */
    val signInRequired: Boolean get() = status == STATUS_SIGN_IN_REQUIRED

    /**
     * [signInRequired], but not Sign in with Google's hour-long token, which the app renews
     * itself with Google's SDK ([REASON_GOOGLE_NATIVE], see GoogleTokenRenewer).
     */
    val needsUser: Boolean get() = signInRequired && reason != REASON_GOOGLE_NATIVE

    /** Signed in and usable; [STATUS_ERROR] (offline, provider down) says nothing either way. */
    val signedIn: Boolean get() = status == STATUS_VALID || status == STATUS_RENEWED

    companion object {
        const val STATUS_VALID = "valid"
        const val STATUS_RENEWED = "renewed"
        const val STATUS_SIGN_IN_REQUIRED = "signInRequired"
        const val STATUS_ERROR = "error"
        const val KIND_KUBE = "kube"
        const val KIND_TALOS = "talos"

        /** go/ichorgo/kube_auth_gke_native.go gcpNativeRenewReason. */
        const val REASON_GOOGLE_NATIVE = "google-native"
    }
}
