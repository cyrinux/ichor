import Foundation
import Ichorgo
import IchorCore

/// PromQL panels from the cluster's Prometheus, Mimir, Thanos or VictoriaMetrics: through the
/// Kubernetes API service proxy (os:admin) or at a URL (see TalosClient for the conventions).
extension TalosClient {
    /// Query APIs among the cluster's Services, the likeliest first.
    func promDiscover() async throws -> [PromSource] {
        let found: PromDiscovery = try await Self.json {
            [config = self.kubeConfig, context = self.kubeContext, kubeServer = self.kubeAPIServer] in
            IchorgoPromDiscover(config, context, kubeServer, $0)
        }
        return found.sources
    }

    /// `query` from `start` to `end` (unix seconds) against `source`, about 250 points.
    func promRange(_ source: PromSource, query: String, start: Int64, end: Int64) async throws -> PromResult {
        let sourceJSON = try Self.encode(source)
        return try await Self.json {
            [config = self.kubeConfig, context = self.kubeContext, kubeServer = self.kubeAPIServer] in
            IchorgoPromQueryRange(config, context, kubeServer, sourceJSON, query, start, end, 0, $0)
        }
    }

    /// The rule groups of `source`, troubled first, each naming its PrometheusRule when known.
    func promRules(_ source: PromSource) async throws -> PromRules {
        let sourceJSON = try Self.encode(source)
        return try await Self.json {
            [config = self.kubeConfig, context = self.kubeContext, kubeServer = self.kubeAPIServer] in
            IchorgoPromRules(config, context, kubeServer, sourceJSON, $0)
        }
    }

    /// The active scrape pools of `source` with their down targets, most down first.
    func promTargets(_ source: PromSource) async throws -> PromTargets {
        let sourceJSON = try Self.encode(source)
        return try await Self.json {
            [config = self.kubeConfig, context = self.kubeContext, kubeServer = self.kubeAPIServer] in
            IchorgoPromTargets(config, context, kubeServer, sourceJSON, $0)
        }
    }

    /// The prometheus-operator's Prometheus and Alertmanager objects and monitor counts.
    func promOperatorStatus() async throws -> PromOperatorStatus {
        try await Self.json { [config = self.kubeConfig, context = self.kubeContext, kubeServer = self.kubeAPIServer] in
            IchorgoPromOperatorStatus(config, context, kubeServer, $0)
        }
    }

    /// The application panels (Garage sync) that `source` has metrics for.
    func promDetectPacks(_ source: PromSource) async throws -> [PromPack] {
        let sourceJSON = try Self.encode(source)
        return try await Self.json {
            [config = self.kubeConfig, context = self.kubeContext, kubeServer = self.kubeAPIServer] in
            IchorgoPromDetectPacks(config, context, kubeServer, sourceJSON, $0)
        }
    }

    /// The built-in panels.
    static func promPresets() async throws -> [PromPanel] {
        try await json { IchorgoPromPresets($0) }
    }

    /// `source` checked and cleaned up by Go; the secret kept only with authentication.
    static func normalizePromSource(_ source: PromSource) async throws -> PromSource {
        let sourceJSON = try encode(source)
        var checked: PromSource = try await json { IchorgoNormalizePromSource(sourceJSON, $0) }
        checked.secret =
            checked.auth == PromSource.authNone ? "" : source.secret.trimmingCharacters(in: .whitespacesAndNewlines)
        return checked
    }

    private static func encode(_ source: PromSource) throws -> String {
        try TalosJSON.encode(source)
    }
}
