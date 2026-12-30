import Foundation
import Ichorgo
import IchorCore

/// Creating an instance at OVHcloud for a new node (see TalosClient for the conventions).
extension TalosClient {
    /// What a service account sees and may do. Creates nothing.
    static func ovhTest(credential: String) async throws -> OVHCheck {
        try await json { IchorgoOVHTest(credential, $0) }
    }

    /// Regions, flavors and images (`credential` may be empty on the demo). Never cached.
    func ovhOptions(credential: String) async throws -> OVHOptions {
        try await Self.json { [config, context] in
            IchorgoOVHOptions(config, context, credential, $0)
        }
    }

    /// The IAM policy to give the service account, on `project` when known.
    static func ovhPolicy(project: String) -> String {
        IchorgoOVHServiceAccountPolicy(project)
    }

    /// The read-only IAM policy OVHcloud discovery needs, for `endpoint` (eu, ca, us) and `project`
    /// when known.
    static func ovhKubePolicy(endpoint: String, project: String) -> String {
        IchorgoOVHKubePolicy(endpoint, project)
    }

    /// Creates the instance with the new node's user data and follows it (StartOVHCreate). As for
    /// Hetzner, only `stop` stops it: it deletes a billable instance.
    func startOVHCreate(
        _ spec: OVHCreateSpec, credential: String
    ) -> (events: AsyncStream<JoinEvent>, stop: @Sendable () -> Void) {
        let specJSON = (try? JSONEncoder().encode(spec)).map { String(decoding: $0, as: UTF8.self) } ?? "{}"
        return hetznerRun { [config, context] bridge in
            IchorgoStartOVHCreate(config, context, credential, specJSON, bridge)
        }
    }

    /// The cost line of an image run in `region`: the helper's flavor and hourly price. Creates
    /// nothing; the demo answers with a sample.
    func ovhImageEstimate(credential: String, region: String) async throws -> OVHImageCost {
        try await Self.json { [config, context] in
            IchorgoOVHImageEstimate(config, context, credential, region, $0)
        }
    }

    /// Makes a Talos snapshot with a throwaway instance in rescue mode (StartOVHImage): `done`'s
    /// address is the result JSON. `stop` deletes the helper instance and an unfinished snapshot,
    /// and so only `stop` stops it, as above.
    func startOVHImage(
        _ spec: OVHImageSpec, credential: String
    ) -> (events: AsyncStream<JoinEvent>, stop: @Sendable () -> Void) {
        let specJSON = (try? JSONEncoder().encode(spec)).map { String(decoding: $0, as: UTF8.self) } ?? "{}"
        return hetznerRun { [config, context] bridge in
            IchorgoStartOVHImage(config, context, credential, specJSON, bridge)
        }
    }
}
