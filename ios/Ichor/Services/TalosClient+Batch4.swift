import Foundation
import Ichorgo
import IchorCore

enum CaptureEvent: Sendable {
    case packets([PacketSummary])
    case stats(packets: Int64, bytes: Int64)
    /// A two-node capture's counters, with each node's.
    case pairStats(PairCaptureStats)
    case done(path: String, packets: Int64, bytes: Int64, error: String?)
}

enum UpgradeEvent: Sendable {
    case progress(UpgradeProgress)
    case done(newVersion: String, error: String?)
}

/// Packet capture and Talos upgrade calls (see TalosClient for the conventions).
extension TalosClient {
    /// Go's message for an invalid BPF expression, "" when it compiles. Blocking.
    static func validateCaptureFilter(_ expression: String) -> String {
        IchorgoValidateCaptureFilter(expression)
    }

    /// `talosctl pcap` on node into destPath (os:operator or os:admin): stops after
    /// maxSeconds or maxBytes, or on `stop`. Go summarizes at most ~20 packets per second;
    /// they reach the stream in batches, 4 times a second. After a stop Go still reports `done`
    /// with the file, so stop rather than cancel the consuming task (which also stops the
    /// capture, but drops that last event).
    func packetCapture(node: String, options: CaptureOptions, destPath: String) -> (
        events: AsyncStream<CaptureEvent>, stop: @Sendable () -> Void
    ) {
        let (stream, continuation) = AsyncStream.makeStream(of: CaptureEvent.self)
        let bridge = CaptureBridge(
            packets: { continuation.yield(.packets($0)) },
            stats: { continuation.yield(.stats(packets: $0, bytes: $1)) },
            done: {
                continuation.yield($0)
                continuation.finish()
            }
        )
        let started = IchorgoStartPacketCapture(
            config, context, node, options.interface, options.trimmedFilter,
            options.promiscuous, options.snapLen, options.duration.seconds,
            options.sizeLimit.bytes, destPath, bridge)
        let run = started.map(GoObject.init)
        let flusher = Task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 250_000_000)
                bridge.flush()
            }
        }
        continuation.onTermination = { _ in
            flusher.cancel()
            run?.value.cancel()
            _ = bridge  // keep the listener alive for the whole capture
        }
        return (stream, { run?.value.cancel() })
    }

    /// `packetCapture` on node and on `options.peer` at once, merged into destPath (one
    /// interface per node, each summary naming its node).
    func packetCapturePair(node: String, options: CaptureOptions, destPath: String) -> (
        events: AsyncStream<CaptureEvent>, stop: @Sendable () -> Void
    ) {
        let (stream, continuation) = AsyncStream.makeStream(of: CaptureEvent.self)
        let bridge = PairCaptureBridge(
            packets: { continuation.yield(.packets($0)) },
            stats: { continuation.yield(.pairStats($0)) },
            done: {
                continuation.yield($0)
                continuation.finish()
            }
        )
        let started = IchorgoStartPacketCapturePair(
            config, context, "\(node),\(options.peer)", options.interfaces, options.trimmedFilter,
            options.promiscuous, options.snapLen, options.duration.seconds,
            options.sizeLimit.bytes, destPath, bridge)
        let run = started.map(GoObject.init)
        let flusher = Task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 250_000_000)
                bridge.flush()
            }
        }
        continuation.onTermination = { _ in
            flusher.cancel()
            run?.value.cancel()
            _ = bridge  // keep the listener alive for the whole capture
        }
        return (stream, { run?.value.cancel() })
    }

    /// Up to `limit` packet summaries of a capture file from `offset` (0-based).
    static func readPcap(path: String, offset: Int, limit: Int = pcapPageSize) async throws -> PcapPage {
        try await json { IchorgoReadPcap(path, offset, limit, $0) }
    }

    /// Layers and hex dump of packet `index` (0-based) of a capture file.
    static func packetDetail(path: String, index: Int) async throws -> PacketDetail {
        try await json { IchorgoPacketDetail(path, index, $0) }
    }

    /// Current version, installer image and what blocks an upgrade of node (os:admin), with
    /// the risks to acknowledge; also reads the cluster upgrade lock (Kubernetes API).
    /// The node's system extensions against the Image Factory's official list for `image`'s
    /// version (os:reader; the factory is asked without credentials).
    func upgradeExtensionCheck(node: String, image: String) async throws -> UpgradeExtensionCheck {
        try await Self.json { [config, context] in IchorgoUpgradeExtensionCheck(config, context, node, image, $0) }
    }

    func upgradePlan(node: String) async throws -> UpgradePlan {
        try await Self.json { [config, context, kubeServer] in IchorgoUpgradePlan(config, context, kubeServer, node, $0)
        }
    }

    /// Recent releases from GitHub of the OS that publishes `current` (HeimdallOS for
    /// -heimdall.N, else Talos), newest first.
    static func osReleases(current: String) async throws -> [TalosRelease] {
        try await json { IchorgoOSReleases(current, $0) }
    }

    /// Latest stable Talos against the given node versions (GitHub, no node call).
    static func talosUpdateCheck(versionsCSV: String) async throws -> TalosUpdateInfo {
        try await json { IchorgoTalosUpdateCheck(versionsCSV, $0) }
    }

    /// The installer image for `version` keeping currentImage's registry and schematic.
    static func upgradeImage(currentImage: String, version: String) async -> String {
        await offMainActor { IchorgoUpgradeImage(currentImage, version) }
    }

    /// The risk of going from one Talos version to another (skipped minor versions, downgrade)
    /// to acknowledge before upgrading, "" for none.
    static func versionRisk(from: String, to: String) async -> String {
        await offMainActor { IchorgoUpgradeVersionCheck(from, to) }
    }

    /// `talosctl upgrade` and following the node until it is back (os:admin). Cancelling the
    /// consuming task only stops following: the node keeps upgrading. `acknowledged`: the user
    /// confirmed the plan's and the version's risks (Go refuses them otherwise, even forced).
    func upgrade(node: String, image: String, stage: Bool, force: Bool, acknowledged: Bool) -> AsyncStream<UpgradeEvent>
    {
        TalosClient.bridged { continuation in
            let bridge = UpgradeBridge(
                progress: { continuation.yield(.progress($0)) },
                done: {
                    continuation.yield(.done(newVersion: $0, error: $1))
                    continuation.finish()
                }
            )
            let run = IchorgoStartUpgrade(config, context, kubeServer, node, image, stage, force, acknowledged, bridge)
            return BridgedRun(bridge) { run?.cancel() }
        }
    }
}

/// Decodes packets on the Go thread and hands them over in batches (see flush).
private final class CaptureBridge: NSObject, IchorgoCaptureListenerProtocol, Sendable {
    private let packets: @Sendable ([PacketSummary]) -> Void
    private let stats: @Sendable (Int64, Int64) -> Void
    private let done: @Sendable (CaptureEvent) -> Void
    private let pending = Locked<[PacketSummary]>([])

    init(
        packets: @escaping @Sendable ([PacketSummary]) -> Void, stats: @escaping @Sendable (Int64, Int64) -> Void,
        done: @escaping @Sendable (CaptureEvent) -> Void
    ) {
        self.packets = packets
        self.stats = stats
        self.done = done
    }

    /// Yields under the lock, so a last batch never lands after onDone finished the stream.
    func flush() {
        pending.withLock { batch in
            guard !batch.isEmpty else { return }
            packets(batch)
            batch = []
        }
    }

    func onPacket(_ summaryJSON: String?) {
        guard let summaryJSON, let packet = try? TalosJSON.decode(PacketSummary.self, from: summaryJSON) else { return }
        pending.withLock { batch in
            batch.append(packet)
            // A burst between flushes: the screen only shows the newest rows anyway.
            if batch.count > liveCaptureRows { batch.removeFirst(batch.count - liveCaptureRows) }
        }
    }

    func onStats(_ packets: Int64, bytes: Int64) {
        stats(packets, bytes)
    }

    func onDone(_ path: String?, packets: Int64, bytes: Int64, errMessage: String?) {
        flush()
        done(.done(path: path ?? "", packets: packets, bytes: bytes, error: errMessage.nonEmpty))
    }
}

/// CaptureBridge for a two-node capture: the counters come as JSON with each node's.
private final class PairCaptureBridge: NSObject, IchorgoPairCaptureListenerProtocol, Sendable {
    private let packets: @Sendable ([PacketSummary]) -> Void
    private let stats: @Sendable (PairCaptureStats) -> Void
    private let done: @Sendable (CaptureEvent) -> Void
    private let pending = Locked<[PacketSummary]>([])

    init(
        packets: @escaping @Sendable ([PacketSummary]) -> Void, stats: @escaping @Sendable (PairCaptureStats) -> Void,
        done: @escaping @Sendable (CaptureEvent) -> Void
    ) {
        self.packets = packets
        self.stats = stats
        self.done = done
    }

    func flush() {
        pending.withLock { batch in
            guard !batch.isEmpty else { return }
            packets(batch)
            batch = []
        }
    }

    func onPacket(_ summaryJSON: String?) {
        guard let summaryJSON, let packet = try? TalosJSON.decode(PacketSummary.self, from: summaryJSON) else { return }
        pending.withLock { batch in
            batch.append(packet)
            if batch.count > liveCaptureRows { batch.removeFirst(batch.count - liveCaptureRows) }
        }
    }

    func onStats(_ statsJSON: String?) {
        guard let statsJSON, let decoded = try? TalosJSON.decode(PairCaptureStats.self, from: statsJSON) else { return }
        stats(decoded)
    }

    func onDone(_ path: String?, packets: Int64, bytes: Int64, errMessage: String?) {
        flush()
        done(.done(path: path ?? "", packets: packets, bytes: bytes, error: errMessage.nonEmpty))
    }
}

private final class UpgradeBridge: NSObject, IchorgoUpgradeListenerProtocol, Sendable {
    private let progress: @Sendable (UpgradeProgress) -> Void
    private let done: @Sendable (String, String?) -> Void

    init(progress: @escaping @Sendable (UpgradeProgress) -> Void, done: @escaping @Sendable (String, String?) -> Void) {
        self.progress = progress
        self.done = done
    }

    func onProgress(_ json: String?) {
        guard let json, let decoded = try? TalosJSON.decode(UpgradeProgress.self, from: json) else { return }
        progress(decoded)
    }

    func onDone(_ newVersion: String?, errMessage: String?) {
        done(newVersion ?? "", errMessage.nonEmpty)
    }
}
