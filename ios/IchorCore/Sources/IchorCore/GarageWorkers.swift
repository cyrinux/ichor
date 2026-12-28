import Foundation

// Mirrors go/ichorgo/kube_garage_workers.go: one Garage node's background workers, read when
// the node is opened.

public struct GarageWorkerNode: Decodable, Equatable, Sendable {
    public let nodeID: String
    /// The node did not answer.
    public let error: String
    /// Failing first, then busy, then by ID.
    public let workers: [GarageWorker]

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        nodeID = try c.field(.id, "")
        error = try c.field(.error, "")
        workers = try c.field(.workers, [])
    }

    private enum CodingKeys: String, CodingKey { case id, error, workers }
}

public struct GarageWorker: Decodable, Equatable, Identifiable, Sendable {
    public let id: Int64
    public let name: String
    /// The metadata table of a table worker, "" otherwise.
    public let table: String
    /// merkle, sync, gc, queue, resync, scrub, lifecycle, repair or other.
    public let kind: String
    /// busy, throttled, idle, done or unknown.
    public let state: String
    public let throttleSecs: Double
    public let errors: Int64
    public let consecutiveErrors: Int64
    public let lastError: String
    /// -1 when there was none.
    public let lastErrorSecs: Int64
    /// -1 when Garage does not tell.
    public let tranquility: Int64
    public let queue: Int64
    public let persistentErrors: Int64
    public let progress: String
    public let freeform: [String]

    /// Errors in a row from which a worker is stuck rather than retrying.
    public static let stuckRuns: Int64 = 3

    public var failing: Bool { consecutiveErrors > 0 }
    public var active: Bool { state == "busy" || state == "throttled" }
    /// Nothing to show beyond its name: idle, empty queue, no error ever.
    public var quiet: Bool { !failing && !active && queue <= 0 && errors == 0 && progress.isEmpty }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.field(.id, 0)
        name = try c.field(.name, "")
        table = try c.field(.table, "")
        kind = try c.field(.kind, "")
        state = try c.field(.state, "")
        throttleSecs = try c.field(.throttleSecs, 0)
        errors = try c.field(.errors, 0)
        consecutiveErrors = try c.field(.consecutiveErrors, 0)
        lastError = try c.field(.lastError, "")
        lastErrorSecs = try c.field(.lastErrorSecs, -1)
        tranquility = try c.field(.tranquility, -1)
        queue = try c.field(.queue, -1)
        persistentErrors = try c.field(.persistentErrors, -1)
        progress = try c.field(.progress, "")
        freeform = try c.field(.freeform, [])
    }

    private enum CodingKeys: String, CodingKey {
        case id, name, table, kind, state, throttleSecs, errors, consecutiveErrors, lastError, lastErrorSecs
        case tranquility, queue, persistentErrors, progress, freeform
    }
}

/// A queue read at a time, for its trend while the node is open.
public struct GarageQueueSample: Equatable, Sendable {
    public let at: Date
    public let value: Int64

    public init(at: Date, value: Int64) {
        self.at = at
        self.value = value
    }
}

public enum GarageQueueTrend {
    /// Reads kept per worker: ten minutes at one read every 15 s.
    public static let samples = 40

    /// `queues` with the queue of every worker of `node` read at `at`; a worker gone drops out.
    public static func sampled(
        _ queues: [Int64: [GarageQueueSample]], _ node: GarageWorkerNode, at: Date
    ) -> [Int64: [GarageQueueSample]] {
        var out: [Int64: [GarageQueueSample]] = [:]
        for w in node.workers where w.queue >= 0 {
            out[w.id] = Array(((queues[w.id] ?? []) + [GarageQueueSample(at: at, value: w.queue)]).suffix(samples))
        }
        return out
    }

    /// The change per minute between the first and last read; nil with fewer than two.
    public static func perMinute(_ samples: [GarageQueueSample]) -> Double? {
        guard let first = samples.first, let last = samples.last else { return nil }
        let minutes = last.at.timeIntervalSince(first.at) / 60
        return minutes > 0 ? Double(last.value - first.value) / minutes : nil
    }
}
