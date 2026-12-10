import Foundation

/// The QR codes that carry one cluster to another phone (Go `QRShareCodes`): one `ichor-config:`
/// code, or `ichor:i/n:` parts the import scanner collects in any order. They hold the cluster's
/// credentials: `description` never prints them.
public struct ShareCodes: Sendable, Equatable, CustomStringConvertible {
    /// How long each code of a set stays on screen before the next (as on Android).
    public static let partInterval: Duration = .milliseconds(1_500)

    public let codes: [String]

    /// Decodes the JSON array of code texts Go returns.
    public init(json: String) throws {
        codes = try JSONDecoder().decode([String].self, from: Data(json.utf8))
    }

    /// More than one code: they take turns on screen.
    public var isSet: Bool { codes.count > 1 }

    /// The code shown after `index`, wrapping to the first.
    public func next(after index: Int) -> Int {
        codes.isEmpty ? 0 : (index + 1) % codes.count
    }

    /// The code shown before `index`, wrapping to the last.
    public func previous(before index: Int) -> Int {
        codes.isEmpty ? 0 : (index - 1 + codes.count) % codes.count
    }

    public var description: String { "ShareCodes(\(codes.count))" }
}
