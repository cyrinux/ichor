import Foundation
import Ichorgo
import IchorCore

extension TalosClient {
    /// The stored talosconfig `stored` with only the contexts `namesJSON` (a JSON list) names,
    /// "" when it names none of them: the talosconfig of a backup of some clusters. A credential.
    static func keepTalosContexts(stored: String, namesJSON: String) async throws -> String {
        try await run { IchorgoKeepTalosContexts(stored, namesJSON, $0) }
    }

    /// The stored kubeconfig `stored` with only the contexts `namesJSON` names (their clusters
    /// and users too), "" when it names none of them. A credential.
    static func keepKubeContexts(stored: String, namesJSON: String) async throws -> String {
        try await run { IchorgoKeepKubeContexts(stored, namesJSON, $0) }
    }
}
