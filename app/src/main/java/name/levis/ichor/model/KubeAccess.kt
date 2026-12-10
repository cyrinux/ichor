package name.levis.ichor.model

import kotlinx.serialization.Serializable

// Mirrors go/ichorgo/kube_access.go

/** The app's Kubernetes actions whose permissions the core asks before the tap ([wire]: its name there). */
enum class KubeAction(val wire: String) {
    CREATE_VOLUME_SNAPSHOT("createVolumeSnapshot"),
    RESTART_WORKLOAD("restartWorkload"),
    RESTART_STATEFUL_SET("restartStatefulSet"),
    RESTART_DAEMON_SET("restartDaemonSet"),
    SCALE("scale"),
    SCALE_STATEFUL_SET("scaleStatefulSet"),
    /** A StatefulSet's or DaemonSet's rollback: patch it, list its ControllerRevisions. */
    ROLLBACK_STATEFUL_SET("rollbackStatefulSet"),
    ROLLBACK_DAEMON_SET("rollbackDaemonSet"),
    /** Pause or resume a Deployment's rollout. */
    PAUSE_ROLLOUT("pauseRollout"),
    DELETE_POD("deletePod"),
    /** List and delete a namespace's dead pods at once (k9s sanitize). */
    SANITIZE_PODS("sanitizePods"),
    EXEC_POD("execPod"),
    DEBUG_POD("debugPod"),
    /** A pod's log and its previous run's (get pods/log). */
    POD_LOGS("podLogs"),
    /** A pod's events (list events). */
    POD_EVENTS("podEvents"),
    /** A port-forward to a pod (create pods/portforward). */
    PORT_FORWARD_POD("portForwardPod"),
    /** A pod's YAML (get pods). */
    GET_POD("getPod"),
    DEBUG_NODE("debugNode"),
    SUSPEND_CRON_JOB("suspendCronJob"),
    TRIGGER_CRON_JOB("triggerCronJob"),
    HELM_ROLLBACK("helmRollback"),
    ARGO_SYNC("argoSync"),
    FLUX_RECONCILE("fluxReconcile"),
    FLUX_RECONCILE_HELM_RELEASE("fluxReconcileHelmRelease"),
    FLUX_RECONCILE_GIT_REPOSITORY("fluxReconcileGitRepository"),
    FLUX_RECONCILE_OCI_REPOSITORY("fluxReconcileOCIRepository"),
    FLUX_RECONCILE_HELM_REPOSITORY("fluxReconcileHelmRepository"),
    FLUX_RECONCILE_BUCKET("fluxReconcileBucket"),
    CORDON_NODE("cordonNode"),
    DRAIN_NODE("drainNode"),
    /** A node's taints and labels. */
    EDIT_NODE_META("editNodeMeta"),
    CNPG_PROMOTE("cnpgPromote"),
    /** Remove one instance: its PVCs, then its pod. */
    CNPG_DESTROY("cnpgDestroy"),
    CNPG_RESTART_PRIMARY("cnpgRestartPrimary"),
    CNPG_HIBERNATE("cnpgHibernate"),
    LONGHORN_SALVAGE("longhornSalvage"),
    LONGHORN_ATTACHMENT("longhornAttachment"),
    /** Upgrade a Longhorn volume's engine image. */
    LONGHORN_ENGINE_UPGRADE("longhornEngineUpgrade"),
    /** Take, back up or delete a Longhorn snapshot. */
    LONGHORN_SNAPSHOT("longhornSnapshot"),
    /** A Longhorn volume's replica count. */
    LONGHORN_REPLICAS("longhornReplicas"),
    /** A Longhorn node's scheduling and eviction. */
    LONGHORN_NODE("longhornNode"),
    VELERO_BACKUP_NOW("veleroBackupNow"),
    VELERO_DELETE_BACKUP("veleroDeleteBackup"),
    VELERO_RESTORE("veleroRestore"),

    /** A KubeVirt virtual machine: start, stop, restart, migrate, pause and unpause. */
    VM_START("vmStart"),
    VM_STOP("vmStop"),
    VM_RESTART("vmRestart"),
    VM_MIGRATE("vmMigrate"),
    VM_PAUSE("vmPause"),
    VM_UNPAUSE("vmUnpause"),

    /** Its serial console, like `virtctl console`. */
    VM_CONSOLE("vmConsole"),

    /** An HPA's min and max. */
    AUTOSCALE("autoscale"),

    /** Pause or resume a KEDA ScaledObject. */
    AUTOSCALE_KEDA("autoscaleKeda"),

    /** An Argo Rollout: promote, promote fully, abort, retry or pause (the object and its status). */
    ARGO_ROLLOUT("argoRollout"),
    ;

    /** The action asked for an object of a kind, on that kind's own resource; null for a kind the core does not ask about (offered). */
    companion object {
        /** A rollout restart (and a Deployment's rollback) of a [kind] workload. */
        fun restart(kind: String): KubeAction? = when (kind) {
            "Deployment" -> RESTART_WORKLOAD
            "StatefulSet" -> RESTART_STATEFUL_SET
            "DaemonSet" -> RESTART_DAEMON_SET
            else -> null
        }

        /** A rollback of a [kind] workload: a Deployment's is its restart's patch. */
        fun rollback(kind: String): KubeAction? = when (kind) {
            "Deployment" -> RESTART_WORKLOAD
            "StatefulSet" -> ROLLBACK_STATEFUL_SET
            "DaemonSet" -> ROLLBACK_DAEMON_SET
            else -> null
        }

        /** Setting the replicas of a [kind] workload. */
        fun scale(kind: String): KubeAction? = when (kind) {
            "Deployment" -> SCALE
            "StatefulSet" -> SCALE_STATEFUL_SET
            else -> null
        }

        /** Reconciling, suspending or resuming a Flux object of [kind]. */
        fun fluxReconcile(kind: String): KubeAction? = when (kind) {
            "Kustomization" -> FLUX_RECONCILE
            "HelmRelease" -> FLUX_RECONCILE_HELM_RELEASE
            "GitRepository" -> FLUX_RECONCILE_GIT_REPOSITORY
            "OCIRepository" -> FLUX_RECONCILE_OCI_REPOSITORY
            "HelmRepository" -> FLUX_RECONCILE_HELM_REPOSITORY
            "Bucket" -> FLUX_RECONCILE_BUCKET
            else -> null
        }
    }
}

/**
 * Whether the credentials may run one action. When refused: the [verb] on [resource]
 * ("resource" or "resource/subresource") of [group] in [namespace] ("" for every namespace or a
 * cluster-scoped resource), and the API server's [reason]. [unknown]: the review could not be
 * asked, so the action stays offered and the API server still decides.
 */
@Serializable
data class KubePermission(
    // Always sent; true when missing so a short answer never blocks an action.
    val allowed: Boolean = true,
    val unknown: Boolean = false,
    val verb: String = "",
    val group: String = "",
    val resource: String = "",
    val namespace: String = "",
    val reason: String = "",
) {
    /** Refused for sure: not allowed, and the review was answered. */
    val denied: Boolean get() = !allowed && !unknown
}

/** The access to each of the app's actions ([KubeAction.wire] → answer) in [namespace] ("" cluster-wide). */
@Serializable
data class KubeActionAccess(
    val namespace: String = "",
    val actions: Map<String, KubePermission> = emptyMap(),
) {
    /** What refuses [action], or null when it is allowed, unknown, not asked or null (none). */
    fun denial(action: KubeAction?): KubePermission? = action?.let { actions[it.wire] }?.takeIf { it.denied }

    /** Whether some action is refused here. */
    val anyDenied: Boolean get() = actions.values.any { it.denied }
}

/**
 * The access to use for a namespace, given the cluster-wide answer [wide] and the namespace's
 * own [local]: what is allowed in every namespace is allowed in each, so [local] is only needed
 * (and only asked) when [wide] refuses something. A [local] that could not be read (null) never
 * blocks: nothing is refused.
 */
fun effectiveAccess(wide: KubeActionAccess, local: KubeActionAccess?): KubeActionAccess = when {
    !wide.anyDenied -> wide
    else -> local ?: KubeActionAccess(namespace = wide.namespace)
}

/**
 * What refuses an action over several objects ([checks]: each one's action and namespace), given
 * each namespace's access ([accessOf], null while unknown): the first refused, null when none is
 * for sure. A bulk action runs only where each of its objects may.
 */
fun firstDenial(checks: List<Pair<KubeAction?, String>>, accessOf: (String) -> KubeActionAccess?): KubePermission? =
    checks.distinct().firstNotNullOfOrNull { (action, namespace) -> accessOf(namespace)?.denial(action) }

/** Who the API server takes the credentials for; [unknown] when it cannot say (before Kubernetes 1.28). */
@Serializable
data class KubeWhoAmI(
    val user: String = "",
    val groups: List<String> = emptyList(),
    val unknown: Boolean = false,
) {
    /** Worth showing: answered, with a user. */
    val known: Boolean get() = !unknown && user.isNotBlank()
}
