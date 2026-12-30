import Foundation
import IchorCore
import UIKit
import UserNotifications

/// The one node join the app runs at a time, like MaintenanceJob: the config goes to the node in
/// maintenance mode, then the app follows the install, the reboot and the join, and adds the node
/// to the context's nodes. iOS suspending the app stalls the following (not the install), so a
/// background task keeps it going a little while and a notification asks to come back.
@Observable
@MainActor
final class JoinJob {
    static let shared = JoinJob()

    enum Outcome: Equatable {
        /// The joined node's address.
        case joined(String)
        /// The server's machine appeared in Omni, which keeps its own list.
        case appearedInOmni
        /// The finished snapshot of a request with `snapshot`.
        case snapshotMade(HetznerSnapshotResult)
        /// The finished AMI or Azure image of a request with `awsImage` or `azureImage`.
        case imageMade(MadeImage)
        case failed(String)
    }

    private(set) var request: JoinRequest?
    private(set) var events: [JoinProgress] = []
    private(set) var outcome: Outcome?
    /// The user asked to stop following: Go reports done right after.
    private(set) var stopping = false
    private var stop: (@Sendable () -> Void)?
    private var task: Task<Void, Never>?
    private var backgroundTask = UIBackgroundTaskIdentifier.invalid

    private static let foregroundNotification = "join-keep-open"

    var isActive: Bool { task != nil }

    var timeline: [JoinStep] {
        let phases = request?.phases ?? JoinPhase.maintenanceRun
        return switch outcome {
        case .joined?, .appearedInOmni?, .snapshotMade?, .imageMade?:
            joinTimeline(events, finished: true, phases: phases)
        case .failed(let message)?:
            // An image run's failure stays on the step that failed, not on the cleanup that followed.
            joinTimeline(events.filter { $0.phase != JoinPhase.cleanup.rawValue }, failure: message, phases: phases)
        case nil: joinTimeline(events, phases: phases)
        }
    }

    /// `register` adds the joined node's address to the stored talosconfig. `providerToken` is the
    /// provider's credential for a request with a machine to create: kept out of the request, which
    /// stays on screen. `storeTalosconfig` stores a new cluster's talosconfig when the run hands it
    /// over (at Hetzner, before the server is up); a store that fails stops the run, which then
    /// deletes what it made.
    func start(
        client: TalosClient, request: JoinRequest, providerToken: String = "",
        storeTalosconfig: (@MainActor (String) async throws -> Void)? = nil,
        register: @escaping @MainActor (String) async throws -> Void
    ) {
        guard !isActive else { return }
        self.request = request
        events = []
        outcome = nil
        stopping = false
        UIApplication.shared.isIdleTimerDisabled = true
        backgroundTask = UIApplication.shared.beginBackgroundTask(withName: "Node join") {
            // Called on the main thread; the task must end before this returns.
            MainActor.assumeIsolated { self.endBackgroundTask() }
        }
        // For the reminder posted when the app leaves the screen.
        Task { _ = await BackgroundMonitor.requestPermission() }
        let run = Self.startRun(client: client, request: request, providerToken: providerToken)
        stop = run.stop
        task = Task {
            var result = Outcome.failed(String(localized: "The join ended without a result."))
            var storeError: String?
            for await event in run.events {
                switch event {
                case .progress(let progress):
                    if !progress.talosconfig.isEmpty, let storeTalosconfig {
                        do {
                            try await storeTalosconfig(progress.talosconfig)
                        } catch {
                            storeError = String(
                                localized: "The talosconfig could not be stored: \(error.localizedDescription)")
                            stopping = true
                            run.stop()
                        }
                    }
                    events.append(progress.withoutTalosconfig)
                case .done(let address, let error):
                    if let error {
                        result = .failed(error)
                    } else if request.snapshot != nil {
                        // The "address" of a snapshot run is its result.
                        let made = try? JSONDecoder().decode(HetznerSnapshotResult.self, from: Data(address.utf8))
                        if let made { result = .snapshotMade(made) }
                    } else if request.awsImage != nil {
                        let made = try? JSONDecoder().decode(AWSImageResult.self, from: Data(address.utf8))
                        if let made { result = .imageMade(made.made) }
                    } else if request.azureImage != nil {
                        let made = try? JSONDecoder().decode(AzureImageResult.self, from: Data(address.utf8))
                        if let made { result = .imageMade(made.made) }
                    } else if request.gcpImage != nil {
                        let made = try? JSONDecoder().decode(GCPImageResult.self, from: Data(address.utf8))
                        if let made { result = .imageMade(made.made) }
                    } else if request.scalewayImage != nil {
                        let made = try? JSONDecoder().decode(ScalewayImageResult.self, from: Data(address.utf8))
                        if let made { result = .imageMade(made.made) }
                    } else if request.ovhImage != nil {
                        let made = try? JSONDecoder().decode(OVHImageResult.self, from: Data(address.utf8))
                        if let made { result = .imageMade(made.made) }
                    } else if !address.isEmpty {
                        result = .joined(address)
                    } else if request.omni {
                        result = .appearedInOmni
                    }
                }
            }
            if let storeError {
                // The cluster's access could not be stored: that comes first, whatever the run said.
                if case .failed(let message) = result {
                    result = .failed(storeError + "\n" + message)
                } else {
                    result = .failed(storeError)
                }
            }
            if case .joined(let address) = result {
                do {
                    try await register(address)
                } catch {
                    result = .failed(
                        String(
                            localized:
                                "\(request.hostname) joined, but \(address) could not be added to the cluster's nodes: \(error.localizedDescription)"
                        ))
                }
            }
            outcome = result
            task = nil
            stop = nil
            stopping = false
            endBackgroundTask()
            UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [
                Self.foregroundNotification
            ])
            UIApplication.shared.isIdleTimerDisabled = UpgradeJob.shared.isActive || MaintenanceJob.shared.isActive
        }
    }

    /// The Go run of `request`: a new cluster, an Omni allocation, an image run, a cloud create or a
    /// plain join.
    /// One `if` per kind: a single chain of `??` is too slow for the type checker.
    private static func startRun(
        client: TalosClient, request: JoinRequest, providerToken: String
    ) -> (events: AsyncStream<JoinEvent>, stop: @Sendable () -> Void) {
        if request.newCluster != nil { return TalosClient.startNewCluster(request) }
        if let spec = request.hetznerCluster { return client.startHetznerNewCluster(spec, token: providerToken) }
        if let spec = request.omniAllocate { return client.startOmniAllocate(spec) }
        if let spec = request.snapshot { return client.startHetznerSnapshot(spec, token: providerToken) }
        if let spec = request.awsImage { return client.startAWSImage(spec, credential: providerToken) }
        if let spec = request.azureImage { return client.startAzureImage(spec, credential: providerToken) }
        if let spec = request.gcpImage { return client.startGCPImage(spec, credential: providerToken) }
        if let spec = request.scalewayImage { return client.startScalewayImage(spec, credential: providerToken) }
        if let spec = request.ovhImage { return client.startOVHImage(spec, credential: providerToken) }
        if let spec = request.hetzner { return client.startHetznerCreate(spec, token: providerToken) }
        if let spec = request.ovh { return client.startOVHCreate(spec, credential: providerToken) }
        if let spec = request.aws { return client.startAWSCreate(spec, credential: providerToken) }
        if let spec = request.azure { return client.startAzureCreate(spec, credential: providerToken) }
        if let spec = request.gcp { return client.startGCPCreate(spec, credential: providerToken) }
        if let spec = request.scaleway { return client.startScalewayCreate(spec, credential: providerToken) }
        return client.startNodeJoin(request)
    }

    /// The scene went to the background: reminds the user to come back while the run needs the
    /// app (no hostname: the lock screen may show it).
    func didEnterBackground() {
        guard isActive else { return }
        let content = UNMutableNotificationContent()
        content.title = String(localized: "Keep Ichor open")
        content.body = String(
            localized: "Ichor stops following the new node while it is in the background. Open it until the node joins."
        )
        content.sound = .default
        let request = UNNotificationRequest(identifier: Self.foregroundNotification, content: content, trigger: nil)
        Task { try? await UNUserNotificationCenter.current().add(request) }
    }

    /// Ends the background task once, whoever comes first (run over, or expiry).
    private func endBackgroundTask() {
        guard backgroundTask != .invalid else { return }
        UIApplication.shared.endBackgroundTask(backgroundTask)
        backgroundTask = .invalid
    }

    /// Stops following; once the config is sent the node goes on installing and joins by itself.
    func requestStop() {
        guard isActive, !stopping else { return }
        stopping = true
        stop?()
    }

    /// Forgets a finished run.
    func clear() {
        guard !isActive else { return }
        request = nil
        events = []
        outcome = nil
    }
}
