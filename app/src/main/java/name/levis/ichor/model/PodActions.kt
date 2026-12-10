package name.levis.ichor.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Mirrors go/ichorgo/kube_pod_actions.go: the pod action catalogue. The core decides which
// actions a pod has, in which order and whether each may run; every pod surface renders this
// list and nothing else. The app owns the labels and icons, keyed by [PodActionId].

/** A pod action of the catalogue ([wire]: its id in the core), in the core's order. */
enum class PodActionId(val wire: String) {
    LOGS("logs"),
    PREVIOUS_LOGS("previousLogs"),
    EVENTS("events"),
    EXPLAIN("explain"),
    LOG_SEARCH("logSearch"),
    LIVE_FLOWS("liveFlows"),
    SHELL("shell"),
    PORT_FORWARD("portForward"),
    YAML("yaml"),
    OPEN_OWNER("openOwner"),
    OPEN_NODE("openNode"),
    PIN("pin"),
    SHARE("share"),
    COPY_NAME("copyName"),
    ADD_TO_HOME("addToHome"),
    DELETE("delete"),
    ;

    companion object {
        private val byWire = entries.associateBy { it.wire }

        /** The action of a core id; null for one a newer core added. */
        fun fromWire(wire: String): PodActionId? = byWire[wire]
    }
}

/** Where [PodActionId.OPEN_OWNER] (a workload) and [PodActionId.OPEN_NODE] ([kind] "Node", no namespace) lead. */
@Serializable
data class PodActionTarget(
    val kind: String = "",
    val namespace: String = "",
    val name: String = "",
)

/**
 * One action of a pod. [denied]: the permission RBAC refused, null when allowed; [why]: a reason
 * that is not RBAC's ("terminating" on Delete); [unknown]: the review could not be asked, the
 * action stays enabled and the API server decides.
 */
@Serializable
data class PodActionItem(
    val id: String,
    val group: String = "",
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val unknown: Boolean = false,
    val denied: KubePermission? = null,
    val why: String = "",
    val target: PodActionTarget? = null,
) {
    /** The action this app knows by [id], null for one a newer core added. */
    val action: PodActionId? get() = PodActionId.fromWire(id)
}

/**
 * A pod's actions (KubePodActions). [found] false: the pod is gone, [pod] is null and only the
 * actions that make sense without it are listed.
 */
@Serializable
data class PodActionList(
    val namespace: String = "",
    val name: String = "",
    val found: Boolean = true,
    val pod: KubePod? = null,
    @SerialName("actions") private val all: List<PodActionItem> = emptyList(),
) {
    /** The actions in the core's order; an id from a newer core is dropped. */
    val actions: List<PodActionItem> get() = all.filter { it.action != null }

    /** The action [id], null when it is not listed for this pod. */
    fun action(id: PodActionId): PodActionItem? = all.firstOrNull { it.id == id.wire }
}

/** What the app tells the core about itself: its platform, whether AI diagnosis is on and whether the cluster has a logs backend. */
@Serializable
data class PodActionsClient(
    val platform: String,
    val ai: Boolean,
    val logsBackend: Boolean,
) {
    companion object {
        /** The Android app with neither AI diagnosis nor a logs backend. */
        val ANDROID = PodActionsClient(platform = "android", ai = false, logsBackend = false)
    }
}
