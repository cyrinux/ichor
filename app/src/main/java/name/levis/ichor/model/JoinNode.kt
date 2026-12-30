package name.levis.ichor.model

import kotlinx.serialization.Serializable

// Mirrors go/ichorgo/join_inspect.go.

/** What a node in maintenance mode (booted from the Talos ISO, not installed) says about itself. */
@Serializable
data class MaintenanceInspection(
    val address: String = "",
    val version: String = "",
    val arch: String = "",
    val platform: String = "",
    /** Null when unavailable. */
    val system: SystemInfo? = null,
    val disks: List<DiskInfo> = emptyList(),
    /** Physical links only. */
    val links: List<LinkInfo> = emptyList(),
    val addresses: List<AddressInfo> = emptyList(),
    /** False for a node already installed: it asks for a client certificate, and nothing was read. */
    val maintenance: Boolean = false,
    /** Section ("system", "disks", "links", "addresses") -> error. */
    val errors: Map<String, String> = emptyMap(),
) {
    /** The addresses of [link], as prefixes ("192.168.1.20/24"). */
    fun addressesOn(link: String): List<String> = addresses.filter { it.link == link }.map { it.address }
}

/** The address as typed, ready to send: no blanks; empty when there is nothing to inspect. */
fun joinAddress(typed: String): String = typed.trim()

// Mirrors go/ichorgo/join_config.go.

/** Step 2: the new node's machine config, made from a member's, with its secrets hidden. */
@Serializable
data class JoinConfigPreview(
    val redactedYaml: String = "",
    val warnings: List<String> = emptyList(),
    val needsBootstrap: Boolean = false,
    /** Bytes of the full config the node will receive. */
    val size: Int = 0,
    val role: String = "",
    val hostname: String = "",
    val template: String = "",
)

/** What a member's role makes of the new node: "init" (an old bootstrap node) joins as a control plane. */
fun joinRole(role: String): String = if (role == "init") "controlplane" else role

/** The members a config can be taken from: those that answer and have a role, workers first. */
fun joinTemplates(nodes: List<NodeOverview>): List<NodeOverview> = nodes
    .filter { it.reachable && joinRole(it.role) in JOIN_ROLES }
    .sortedWith(compareBy({ joinRole(it.role) != "worker" }, { it.hostname }))

/** "<role>-<n>" with the lowest n that no member's host name takes yet, from 1. */
fun suggestedHostname(role: String, hostnames: Collection<String>): String {
    val taken = hostnames.toSet()
    return generateSequence(1) { it + 1 }.map { "${joinRole(role)}-$it" }.first { it !in taken }
}

/** The disks a config can install to: writable ones, by their device path. */
fun installDisks(disks: List<DiskInfo>): List<String> = disks.filter { !it.readonly && it.devPath.isNotBlank() }.map { it.devPath }

/** [disk] is one of [node]'s writable disks, or the node listed none (a typed path then). */
fun joinDiskFits(disk: String, node: MaintenanceInspection): Boolean =
    installDisks(node.disks).let { it.isEmpty() || disk in it }

// Mirrors go/ichorgo/join_apply.go.

/** One step of a node join, as StartNodeJoin reports it. [address]: where the node is followed. */
@Serializable
data class JoinProgress(
    val phase: String = "",
    val message: String = "",
    val at: Long = 0,
    val address: String = "",
    /** A new cluster's talosconfig, once, on its secrets step: stored, then dropped from the event. */
    val talosconfig: String = "",
) {
    // The talosconfig is a credential: never in a log line.
    override fun toString(): String = "JoinProgress($phase, $message)"
}

/** The phases of a join, in order. */
enum class JoinPhase(val wire: String) {
    KEY("key"),
    IP("ip"),
    SECRETS("secrets"),
    CREATING("creating"),
    STARTING("starting"),
    APPLYING("applying"),
    ALLOCATED("allocated"),
    INSTALLING("installing"),
    OMNI_BOOTING("booting"),
    REBOOTING("rebooting"),
    BOOTED("booted"),
    JOINING("joining"),
    BOOTSTRAPPING("bootstrapping"),
    READY("ready"),
    OMNI("omni"),
    REGISTERING("registering"),
    RESCUE("rescue"),
    WRITING("writing"),
    SNAPSHOT("snapshot"),
    REGISTER("register"),
    CLEANUP("cleanup"),
    DONE("done"),
    ;

    companion object {
        fun of(wire: String): JoinPhase? = entries.firstOrNull { it.wire.equals(wire, ignoreCase = true) }

        /** A node in maintenance mode that gets its config from the app. */
        val maintenanceRun = listOf(APPLYING, INSTALLING, REBOOTING, BOOTED, JOINING, REGISTERING, DONE)

        /** A new cluster: its talosconfig stored, its first control plane installed and bootstrapped. */
        val newClusterRun = listOf(SECRETS, APPLYING, INSTALLING, BOOTED, BOOTSTRAPPING, READY)

        /** A new cluster at Hetzner: its Primary IP, its talosconfig stored, its server created and bootstrapped. */
        val hetznerClusterRun = listOf(IP, SECRETS, CREATING, STARTING, BOOTED, BOOTSTRAPPING, READY)

        /** A server created with the config as its user data. */
        val cloudRun = listOf(CREATING, STARTING, REBOOTING, BOOTED, JOINING, REGISTERING, DONE)

        /** A server created with Omni's join config. */
        val cloudOmniRun = listOf(CREATING, STARTING, OMNI, DONE)

        /** A throwaway server that becomes a Talos snapshot. */
        val snapshotRun = listOf(KEY, CREATING, RESCUE, WRITING, SNAPSHOT, CLEANUP, DONE)

        /** A throwaway AWS instance whose volume becomes a Talos AMI. */
        val awsImageRun = listOf(CREATING, WRITING, SNAPSHOT, REGISTER, CLEANUP, DONE)

        /** A throwaway helper VM whose data disk becomes a Talos image (Azure's managed image). */
        val imageRun = listOf(CREATING, WRITING, SNAPSHOT, CLEANUP, DONE)

        /** A throwaway OVHcloud instance, written in rescue mode, whose snapshot is the Talos image. */
        val ovhImageRun = listOf(CREATING, RESCUE, WRITING, SNAPSHOT, CLEANUP, DONE)

        /** A throwaway Compute Engine VM whose data disk becomes a Talos image: no snapshot in between. */
        val gcpImageRun = listOf(CREATING, WRITING, REGISTER, CLEANUP, DONE)

        /** A machine put in a cluster through Omni. */
        val omniAllocateRun = listOf(ALLOCATED, INSTALLING, OMNI_BOOTING, DONE)
    }
}

/** What a run with no node makes: a Talos image at a cloud provider, with that run's steps. */
enum class ImageRunKind(val phases: List<JoinPhase>) {
    HETZNER_SNAPSHOT(JoinPhase.snapshotRun),
    AWS_AMI(JoinPhase.awsImageRun),
    AZURE_IMAGE(JoinPhase.imageRun),
    GCP_IMAGE(JoinPhase.gcpImageRun),

    /** A throwaway Scaleway Instance's Block Storage volume, snapshotted, becomes the image: AWS's steps. */
    SCALEWAY_IMAGE(JoinPhase.awsImageRun),

    /** A throwaway OVHcloud instance in rescue mode, then its snapshot: the image. */
    OVH_IMAGE(JoinPhase.ovhImageRun),
}

/** An image an image run made (an AMI, an Azure, a Compute Engine or a Scaleway image, an OVHcloud snapshot): its id to pick it, its name to say so. */
interface MadeImage {
    val imageId: String
    val name: String
}

data class JoinStep(val phase: JoinPhase, val status: StepStatus, val at: Long = 0, val message: String = "")

/**
 * The join's timeline over [phases] from the [events] so far, like [maintenanceTimeline]: phases
 * before the latest one are done, the latest is current (failed when [failed]), the rest
 * pending; all done once [finished] without failure.
 */
fun joinTimeline(
    events: List<JoinProgress>,
    finished: Boolean,
    failed: Boolean,
    phases: List<JoinPhase> = JoinPhase.maintenanceRun,
): List<JoinStep> {
    val known = events.mapNotNull { e -> JoinPhase.of(e.phase)?.takeIf { it in phases }?.let { it to e } }
    val reached = known.maxOfOrNull { phases.indexOf(it.first) } ?: if (failed) 0 else -1
    return phases.mapIndexed { index, phase ->
        val own = known.filter { it.first == phase }.map { it.second }
        val status = when {
            finished && !failed -> StepStatus.DONE
            index < reached -> StepStatus.DONE
            index == reached && failed -> StepStatus.FAILED
            index == reached -> StepStatus.CURRENT
            else -> StepStatus.PENDING
        }
        JoinStep(phase, status, own.firstOrNull()?.at ?: 0, own.lastOrNull()?.message.orEmpty())
    }
}

private val JOIN_ROLES = setOf("worker", "controlplane")
