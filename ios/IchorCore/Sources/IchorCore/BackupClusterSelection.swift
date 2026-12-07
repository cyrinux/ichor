import Foundation

/// A cluster a backup can hold: its context `name` (what the backup keeps) and how it is shown.
public struct BackupClusterChoice: Hashable, Sendable, Identifiable {
    public let name: String
    public let label: String
    public var id: String { name }

    public init(name: String, label: String) {
        self.name = name
        self.label = label
    }
}

/// What the backup holds: nil when every one of `choices` is `selected` (a full backup, as
/// before), else the names selected.
public func backupSelection(of choices: [BackupClusterChoice], selected: Set<String>) -> Set<String>? {
    choices.allSatisfy { selected.contains($0.name) } ? nil : selected
}

/// The "All clusters" toggle: every name when some are not selected, none when all are.
public func backupToggledAll(_ choices: [BackupClusterChoice], selected: Set<String>) -> Set<String> {
    choices.allSatisfy { selected.contains($0.name) } ? [] : Set(choices.map(\.name))
}

/// The stored clusters a backup keeps, in their order: all of them with nil.
public func backupContexts(_ contexts: [ContextSummary], keeping names: Set<String>?) -> [ContextSummary] {
    guard let names else { return contexts }
    return contexts.filter { names.contains($0.name) }
}

/// The kept contexts' names as the JSON list Go KeepTalosContexts / KeepKubeContexts take.
public func backupContextNamesJSON(_ contexts: [ContextSummary]) -> String {
    let data = (try? JSONEncoder().encode(contexts.map(\.name))) ?? Data("[]".utf8)
    return String(decoding: data, as: UTF8.self)
}
