import Foundation

/// What a node in maintenance mode (booted from the Talos ISO, not installed) says about itself,
/// from the Go core (MaintenanceNodeInspect); each section is best-effort and a failed one is
/// named in `errors` (system, disks, links, addresses).
public struct MaintenanceInspection: Decodable, Equatable, Sendable {
    public let address: String
    public let version: String
    public let arch: String
    public let platform: String
    /// nil when unavailable.
    public let system: SystemInfo?
    public let disks: [DiskInfo]
    /// Physical links only.
    public let links: [NetLink]
    public let addresses: [NetAddress]
    /// False for a node already installed: it asks for a client certificate, and nothing was read.
    public let maintenance: Bool
    public let errors: [String: String]

    private enum CodingKeys: String, CodingKey {
        case address, version, arch, platform, system, disks, links, addresses, maintenance, errors
    }

    // Go encodes empty (nil) slices and maps as null.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        address = try c.field(.address, "")
        version = try c.field(.version, "")
        arch = try c.field(.arch, "")
        platform = try c.field(.platform, "")
        system = try c.decodeIfPresent(SystemInfo.self, forKey: .system)
        disks = try c.field(.disks, [])
        links = try c.field(.links, [])
        addresses = try c.field(.addresses, [])
        maintenance = try c.field(.maintenance, false)
        errors = try c.field(.errors, [:])
    }

    /// The addresses of `link`, as prefixes ("192.168.1.20/24").
    public func addresses(on link: String) -> [String] {
        addresses.filter { $0.link == link }.map(\.address)
    }
}

/// The address as typed, ready to send: no blanks; empty when there is nothing to inspect.
public func joinAddress(_ typed: String) -> String {
    typed.trimmingCharacters(in: .whitespacesAndNewlines)
}

/// Step 2: the new node's machine config, made from a member's (JoinNodeConfigPreview), with
/// its secrets hidden. The full config only goes to the node.
public struct JoinConfigPreview: Decodable, Equatable, Sendable {
    public let redactedYaml: String
    public let warnings: [String]
    public let needsBootstrap: Bool
    /// Bytes of the full config the node will receive.
    public let size: Int
    public let role: String
    public let hostname: String
    public let template: String

    private enum CodingKeys: String, CodingKey {
        case redactedYaml, warnings, needsBootstrap, size, role, hostname, template
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        redactedYaml = try c.field(.redactedYaml, "")
        warnings = try c.field(.warnings, [])
        needsBootstrap = try c.field(.needsBootstrap, false)
        size = try c.field(.size, 0)
        role = try c.field(.role, "")
        hostname = try c.field(.hostname, "")
        template = try c.field(.template, "")
    }
}

/// What a member's role makes of the new node: "init" (an old bootstrap node) joins as a control plane.
public func joinRole(_ role: String) -> String {
    role == "init" ? "controlplane" : role
}

/// The members a config can be taken from: those that answer and have a role, workers first.
public func joinTemplates(_ nodes: [NodeOverview]) -> [NodeOverview] {
    nodes
        .filter { $0.reachable && ["worker", "controlplane"].contains(joinRole($0.role)) }
        .sorted { a, b in
            let (aWorker, bWorker) = (joinRole(a.role) == "worker", joinRole(b.role) == "worker")
            return aWorker != bWorker ? aWorker : a.hostname < b.hostname
        }
}

/// "<role>-<n>" with the lowest n that no member's host name takes yet, from 1.
public func suggestedHostname(role: String, hostnames: [String]) -> String {
    let taken = Set(hostnames)
    var n = 1
    while taken.contains("\(joinRole(role))-\(n)") { n += 1 }
    return "\(joinRole(role))-\(n)"
}

/// Add a node opened from Replace a control plane: the healthy control plane whose config the new
/// node copies (`template`, its address), the failed member's host name, and Replacing on.
public struct JoinPreset: Hashable, Sendable {
    public let template: String
    public let hostname: String
    public let replacing: Bool

    public init(template: String, hostname: String, replacing: Bool) {
        self.template = template
        self.hostname = hostname
        self.replacing = replacing
    }

    /// The template member among `members` (by its address) and the host name to start with: the
    /// preset's, else the one typed. Nil when the template is not listed (the person picks one).
    public func start(
        members: [NodeOverview], typedHostname: String
    ) -> (template: NodeOverview, hostname: String)? {
        guard !template.isEmpty, let node = members.first(where: { $0.node == template }) else { return nil }
        let name = hostname.trimmingCharacters(in: .whitespaces)
        return (node, name.isEmpty ? typedHostname : name)
    }
}

/// The disks a config can install to: writable ones, by their device path.
public func installDisks(_ disks: [DiskInfo]) -> [String] {
    disks.filter { !$0.readonly && !$0.devPath.isEmpty }.map(\.devPath)
}

/// `disk` is one of `node`'s writable disks, or the node listed none (a typed path then).
public func joinDiskFits(_ disk: String, node: MaintenanceInspection) -> Bool {
    let disks = installDisks(node.disks)
    return disks.isEmpty || disks.contains(disk)
}

/// What the user confirmed for the new node: the maintenance `address` and step 2's choices.
public struct JoinRequest: Equatable, Sendable {
    public let address: String
    public let template: String
    public let role: String
    public let hostname: String
    public let disk: String
    /// A prefix, or "" for DHCP.
    public let staticAddress: String
    /// The new node replaces a member discovery still lists under `hostname` (a dead node).
    public let replacing: Bool
    /// A server to create at Hetzner for the node, with the config as its user data (`address` unused).
    public let hetzner: HetznerCreateSpec?
    /// An instance to create at OVHcloud for the node, likewise.
    public let ovh: OVHCreateSpec?
    /// An instance to create at AWS EC2 for the node, likewise.
    public let aws: AWSCreateSpec?
    /// A VM to create at Azure for the node, likewise.
    public let azure: AzureCreateSpec?
    /// A Compute Engine VM to create at Google Cloud for the node, likewise.
    public let gcp: GCPCreateSpec?
    /// An Instance to create at Scaleway for the node, likewise.
    public let scaleway: ScalewayCreateSpec?
    /// The cloud machine joins Omni, not the cluster directly.
    public let omni: Bool
    /// No node at all: a throwaway server becomes a Talos snapshot (`hostname` only labels the run).
    public let snapshot: HetznerSnapshotSpec?
    /// No node either: a throwaway AWS instance becomes a Talos AMI (`hostname` only labels the run).
    public let awsImage: AWSImageSpec?
    /// No node either: a throwaway Azure VM's data disk becomes a Talos managed image.
    public let azureImage: AzureImageSpec?
    /// No node either: a throwaway Compute Engine VM's data disk becomes a Talos image.
    public let gcpImage: GCPImageSpec?
    /// No node either: a throwaway Scaleway Instance's volume, snapshotted, becomes a Talos image.
    public let scalewayImage: ScalewayImageSpec?
    /// No node either: a throwaway OVHcloud instance, written in rescue mode, becomes a Talos snapshot.
    public let ovhImage: OVHImageSpec?
    /// A machine of Omni to put in the cluster (`hostname` and `role` are the machine's and the set's).
    public let omniAllocate: OmniAllocateSpec?
    /// No cluster yet: the machine at `address` becomes the first control plane of this one.
    public let newCluster: NewClusterStart?
    /// No cluster yet: a server and a Primary IP at Hetzner become a one-node cluster (`hostname` is its name).
    public let hetznerCluster: HetznerNewClusterSpec?

    public init(
        address: String, template: String, role: String, hostname: String, disk: String, staticAddress: String,
        replacing: Bool = false, hetzner: HetznerCreateSpec? = nil, ovh: OVHCreateSpec? = nil,
        aws: AWSCreateSpec? = nil, azure: AzureCreateSpec? = nil,
        gcp: GCPCreateSpec? = nil, scaleway: ScalewayCreateSpec? = nil, omni: Bool = false,
        snapshot: HetznerSnapshotSpec? = nil, awsImage: AWSImageSpec? = nil, azureImage: AzureImageSpec? = nil,
        gcpImage: GCPImageSpec? = nil, scalewayImage: ScalewayImageSpec? = nil, ovhImage: OVHImageSpec? = nil,
        omniAllocate: OmniAllocateSpec? = nil, newCluster: NewClusterStart? = nil,
        hetznerCluster: HetznerNewClusterSpec? = nil
    ) {
        self.newCluster = newCluster
        self.hetznerCluster = hetznerCluster
        self.omniAllocate = omniAllocate
        self.awsImage = awsImage
        self.azureImage = azureImage
        self.gcpImage = gcpImage
        self.scalewayImage = scalewayImage
        self.ovhImage = ovhImage
        self.snapshot = snapshot
        self.address = address
        self.template = template
        self.role = role
        self.hostname = hostname
        self.disk = disk
        self.staticAddress = staticAddress
        self.replacing = replacing
        self.hetzner = hetzner
        self.ovh = ovh
        self.aws = aws
        self.azure = azure
        self.gcp = gcp
        self.scaleway = scaleway
        self.omni = omni
    }

    /// The steps of this run's timeline.
    public var phases: [JoinPhase] {
        if omniAllocate != nil { return JoinPhase.omniAllocateRun }
        if newCluster != nil { return JoinPhase.newClusterRun }
        if hetznerCluster != nil { return JoinPhase.hetznerClusterRun }
        if let imageKind { return imageKind.phases }
        guard cloud else { return JoinPhase.maintenanceRun }
        return omni ? JoinPhase.cloudOmniRun : JoinPhase.cloudRun
    }

    /// A machine to create at a cloud provider.
    public var cloud: Bool {
        hetzner != nil || ovh != nil || aws != nil || azure != nil || gcp != nil || scaleway != nil
            || hetznerCluster != nil
    }

    /// The cluster this run makes, when it makes one (from a machine, or at Hetzner).
    public var newClusterName: String? { newCluster?.name ?? hetznerCluster?.name }

    /// What the run makes when it makes a Talos image instead of a node; nil for a node.
    public var imageKind: ImageRunKind? {
        if snapshot != nil { return .hetznerSnapshot }
        if awsImage != nil { return .awsAMI }
        if azureImage != nil { return .azureImage }
        if gcpImage != nil { return .gcpImage }
        if scalewayImage != nil { return .scalewayImage }
        if ovhImage != nil { return .ovhImage }
        return nil
    }

    /// No node at all: the run makes a Talos image (a Hetzner or OVHcloud snapshot, an AWS AMI, an
    /// Azure, a Compute Engine or a Scaleway image).
    public var imageRun: Bool { imageKind != nil }

    /// The same request, replacing (or not) the member already named `hostname`.
    public func withReplacing(_ on: Bool) -> JoinRequest {
        JoinRequest(
            address: address, template: template, role: role, hostname: hostname, disk: disk,
            staticAddress: staticAddress, replacing: on, hetzner: hetzner, ovh: ovh, aws: aws, azure: azure, gcp: gcp,
            scaleway: scaleway, omni: omni, snapshot: snapshot, awsImage: awsImage, azureImage: azureImage,
            gcpImage: gcpImage, scalewayImage: scalewayImage, ovhImage: ovhImage, omniAllocate: omniAllocate,
            newCluster: newCluster, hetznerCluster: hetznerCluster)
    }
}

/// What a run with no node makes: a Talos image at a cloud provider, with that run's steps.
public enum ImageRunKind: Sendable {
    case hetznerSnapshot, awsAMI, azureImage, gcpImage, scalewayImage, ovhImage

    public var phases: [JoinPhase] {
        switch self {
        case .hetznerSnapshot: JoinPhase.snapshotRun
        // A Scaleway helper's volume is snapshotted, then the image registered: AWS's steps.
        case .awsAMI, .scalewayImage: JoinPhase.awsImageRun
        case .azureImage: JoinPhase.imageRun
        case .gcpImage: JoinPhase.gcpImageRun
        case .ovhImage: JoinPhase.ovhImageRun
        }
    }
}

/// An image an image run made (an AMI, an Azure managed image, a Compute Engine image): its id to
/// pick it, its name to say so.
public struct MadeImage: Equatable, Sendable {
    public let id: String
    public let name: String

    public init(id: String, name: String) {
        self.id = id
        self.name = name
    }
}

/// One step of a node join (StartNodeJoin): `at` is unix ms, `address` where the node is followed.
public struct JoinProgress: Decodable, Equatable, Sendable, CustomStringConvertible {
    public let phase: String
    public let message: String
    public let at: Int64
    public let address: String
    /// A new cluster's talosconfig, once, on its secrets step: stored, then dropped (`withoutTalosconfig`).
    public let talosconfig: String

    public init(phase: String, message: String = "", at: Int64 = 0, address: String = "", talosconfig: String = "") {
        self.phase = phase
        self.message = message
        self.at = at
        self.address = address
        self.talosconfig = talosconfig
    }

    private enum CodingKeys: String, CodingKey { case phase, message, at, address, talosconfig }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        phase = try c.field(.phase, "")
        message = try c.field(.message, "")
        at = try c.field(.at, 0)
        address = try c.field(.address, "")
        talosconfig = try c.field(.talosconfig, "")
    }

    /// The event as the timeline keeps it: the talosconfig is a credential.
    public var withoutTalosconfig: JoinProgress {
        JoinProgress(phase: phase, message: message, at: at, address: address)
    }

    // Never the talosconfig in a log line.
    public var description: String { "JoinProgress(\(phase), \(message))" }
}

/// Phases of a node join, in order.
public enum JoinPhase: String, CaseIterable, Comparable, Sendable {
    case key, ip, secrets, creating, starting, applying, allocated, installing, booting, rebooting, booted, joining
    case bootstrapping, ready, omni, registering, rescue, writing, snapshot, register, cleanup, done

    /// A node in maintenance mode that gets its config from the app.
    public static let maintenanceRun: [JoinPhase] = [
        .applying, .installing, .rebooting, .booted, .joining, .registering, .done,
    ]
    /// A new cluster: its talosconfig stored, its first control plane installed and bootstrapped.
    public static let newClusterRun: [JoinPhase] = [.secrets, .applying, .installing, .booted, .bootstrapping, .ready]
    /// A new cluster at Hetzner: its Primary IP, its talosconfig stored, its server created and bootstrapped.
    public static let hetznerClusterRun: [JoinPhase] = [
        .ip, .secrets, .creating, .starting, .booted, .bootstrapping, .ready,
    ]
    /// A server created with the config as its user data.
    public static let cloudRun: [JoinPhase] = [
        .creating, .starting, .rebooting, .booted, .joining, .registering, .done,
    ]
    /// A server created with Omni's join config.
    public static let cloudOmniRun: [JoinPhase] = [.creating, .starting, .omni, .done]
    /// A throwaway server that becomes a Talos snapshot.
    public static let snapshotRun: [JoinPhase] = [.key, .creating, .rescue, .writing, .snapshot, .cleanup, .done]
    /// A throwaway AWS instance whose volume becomes a Talos AMI.
    public static let awsImageRun: [JoinPhase] = [.creating, .writing, .snapshot, .register, .cleanup, .done]
    /// A throwaway helper VM whose data disk becomes a Talos image (Azure's managed image).
    public static let imageRun: [JoinPhase] = [.creating, .writing, .snapshot, .cleanup, .done]
    /// A throwaway OVHcloud instance, written in rescue mode, whose snapshot is the Talos image.
    public static let ovhImageRun: [JoinPhase] = [.creating, .rescue, .writing, .snapshot, .cleanup, .done]
    /// A throwaway Compute Engine VM whose data disk becomes a Talos image: no snapshot in between.
    public static let gcpImageRun: [JoinPhase] = [.creating, .writing, .register, .cleanup, .done]
    /// A machine put in a cluster through Omni.
    public static let omniAllocateRun: [JoinPhase] = [.allocated, .installing, .booting, .done]

    public static func < (a: Self, b: Self) -> Bool {
        allCases.firstIndex(of: a)! < allCases.firstIndex(of: b)!
    }
}

/// A row of the join timeline.
public typealias JoinStep = TimelineStep<JoinPhase>

/// Timeline of the join from the events so far, like maintenanceTimeline: phases only move
/// forward, `finished` marks them all done, `failure` marks the furthest one failed.
public func joinTimeline(
    _ events: [JoinProgress], finished: Bool = false, failure: String? = nil,
    phases: [JoinPhase] = JoinPhase.maintenanceRun
) -> [JoinStep] {
    foldTimeline(
        events, phases: phases, finished: finished, failure: failure,
        phase: { event in JoinPhase(rawValue: event.phase).flatMap { phases.contains($0) ? $0 : nil } },
        at: \.at, message: \.message)
}
