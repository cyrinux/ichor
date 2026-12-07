import SwiftUI
import IchorCore
import UniformTypeIdentifiers

extension UTType {
    /// Backups are binary; the extension is shared with the Android app.
    static let ichorBackup = UTType(filenameExtension: backupExtension, conformingTo: .data) ?? .data
    /// A standard age file (`age -d` opens it), the backup's other export format.
    static let ageBackup = UTType(filenameExtension: backupAgeExtension, conformingTo: .data) ?? .data
}

/// Settings: back up the clusters and settings to a passphrase-sealed file, or restore one over them.
struct BackupSection: View {
    /// Set from elsewhere in Settings (the delete confirmation's "Back up first") to start a backup.
    @Binding var requested: Bool
    @Environment(AppModel.self) private var model
    @Environment(LockStore.self) private var lockStore
    @Environment(AISettings.self) private var ai
    @Environment(GitHostStore.self) private var gitHosts
    @State private var askingPassphrase = false
    @State private var document: BackupDocument?
    /// The format and sealing of the backup being exported: its file type, name and saved message.
    @State private var sealed = BackupSeal.ichor
    @State private var exporting = false
    @State private var message: String?

    // Explicit: the private @State makes the memberwise init private.
    init(requested: Binding<Bool> = .constant(false)) {
        _requested = requested
    }

    var body: some View {
        Section {
            Button("Back up clusters and settings…") { Task { await startBackup() } }
                .disabled(!model.hasConfig)
                .fileExporter(
                    isPresented: $exporting, document: document,
                    contentType: sealed.format == .age ? .ageBackup : .ichorBackup,
                    defaultFilename: backupFileName(date: Date(), format: sealed.format)
                ) { result in
                    switch result {
                    case .success:
                        message =
                            sealed.forRecipients
                            ? String(localized: "Backup saved. It opens with your age key on a computer.")
                            : String(localized: "Backup saved. Keep the passphrase somewhere safe.")
                    case .failure(let error): message = error.localizedDescription
                    }
                    document = nil  // don't keep the sealed credentials around
                }
                // On this row, always shown: a List gives a Section's modifiers to each of its rows,
                // which would start one backup per row.
                .onChange(of: requested) { _, now in
                    guard now else { return }
                    requested = false
                    Task { await startBackup() }
                }
            RestoreBackupButton(confirmFirst: true) {
                message = String(localized: "Backup restored.")
            } onError: {
                message = $0
            } onNote: { note in
                message = String(localized: "Backup restored.") + " " + note
            }
            if let message { Text(message).font(.footnote).foregroundStyle(.secondary) }
        } header: {
            Text("Backup")
        } footer: {
            Text(
                "Save your clusters and settings to a file encrypted with a passphrase, to restore them on a new phone (iOS or Android). Without the passphrase the file cannot be opened."
            )
        }
        // The exporter opens once the sheet is gone: one modal cannot present over another.
        .sheet(isPresented: $askingPassphrase, onDismiss: { exporting = document != nil }) {
            NewBackupPassphraseSheet(clusters: clusterChoices) { seal, includeSecrets, clusters in
                let data = try await AppBackup.create(
                    model: model, ai: ai, gitHosts: gitHosts, passphrase: seal.passphrase,
                    includeSecrets: includeSecrets, format: seal.format, recipients: seal.recipients,
                    clusters: clusters)
                sealed = BackupSeal(format: seal.format, passphrase: "", recipients: seal.recipients)
                document = BackupDocument(data: data)
            }
        }
    }

    /// The stored clusters, in the app's order, under the names the user sees.
    private var clusterChoices: [BackupClusterChoice] {
        (model.summary?.contexts ?? []).map { BackupClusterChoice(name: $0.name, label: model.labels.of($0)) }
    }

    /// The file holds the clusters' credentials: with the app lock on, prove it is the owner first.
    private func startBackup() async {
        if lockStore.lock.enabled,
            let failure = await Authenticator.authenticate(
                reason: String(localized: "Back up clusters and their credentials"))
        {
            message = failure
            return
        }
        message = nil
        askingPassphrase = true
    }
}

/// Picks a backup file and asks its passphrase, then restores it (replacing the stored config).
/// With `confirmFirst` (clusters already stored) it says what a restore replaces before picking.
struct RestoreBackupButton: View {
    var confirmFirst: Bool
    var onRestored: () -> Void
    var onError: (String) -> Void
    /// After onRestored: what became of the backup's plugins, when it had some.
    var onNote: ((String) -> Void)? = nil

    @State private var confirming = false
    @State private var importing = false
    @State private var picked: PickedBackup?

    var body: some View {
        Button("Restore a backup…") { if confirmFirst { confirming = true } else { importing = true } }
            .alert("Restore a backup", isPresented: $confirming) {
                Button("Choose file") { importing = true }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Restoring replaces every cluster and setting on this device with those of the backup.")
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: [.ichorBackup, .ageBackup, .data, .item]) {
                result in
                switch result {
                case .success(let url): read(url)
                case .failure(let error): onError(error.localizedDescription)
                }
            }
            .sheet(item: $picked) { backup in
                UnlockBackupSheet(file: backup.data) { note in
                    picked = nil
                    onRestored()
                    if let note { onNote?(note) }
                }
            }
    }

    private func read(_ url: URL) {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        do {
            // A backup is a few KB; anything much bigger is not one.
            guard let data = try IncomingFile.readOrThrow(url, limit: IncomingFile.maxBytes) else {
                throw BackupError.notBackup
            }
            Task { await offer(data) }
        } catch {
            onError(error.localizedDescription)
        }
    }

    /// An age file sealed for age keys only cannot open here: say so rather than ask a passphrase.
    private func offer(_ data: Data) async {
        if await AppBackup.needsIdentity(data) {
            onError(BackupError.needsIdentity.localizedDescription)
        } else {
            picked = PickedBackup(data: data)
        }
    }
}

/// A backup sent to Ichor (the share extension, "Open with"; IncomingConfig): asks first when
/// clusters are stored, since a restore replaces them, then its passphrase, as "Restore a
/// backup…" does. Waits for the app lock.
private struct ReceivedBackupRestore: ViewModifier {
    @Environment(AppModel.self) private var model
    @Environment(LockStore.self) private var lockStore
    @State private var confirming: PickedBackup?
    @State private var picked: PickedBackup?
    /// Said once the passphrase sheet is gone (an alert does not show while it closes).
    @State private var restored: String?
    @State private var message: String?

    func body(content: Content) -> some View {
        content
            .onAppear { take(NotificationRouter.shared.pendingBackup) }
            .onChange(of: NotificationRouter.shared.pendingBackup) { _, data in take(data) }
            .onChange(of: lockStore.lock.locked) { _, locked in
                if !locked { take(NotificationRouter.shared.pendingBackup) }
            }
            .alert("Restore a backup", isPresented: $confirming.isPresent(), presenting: confirming) { backup in
                Button("Restore", role: .destructive) { picked = backup }
                Button("Cancel", role: .cancel) {}
            } message: { _ in
                Text("Restoring replaces every cluster and setting on this device with those of the backup.")
            }
            .sheet(
                item: $picked,
                onDismiss: {
                    message = restored
                    restored = nil
                }
            ) { backup in
                UnlockBackupSheet(file: backup.data) { note in
                    restored = [String(localized: "Backup restored."), note].compactMap { $0 }.joined(separator: " ")
                    picked = nil
                }
            }
            .messageAlert($message)
    }

    private func take(_ data: Data?) {
        guard let data, !lockStore.lock.locked else { return }
        NotificationRouter.shared.pendingBackup = nil
        Task {
            // Sealed for age keys only: it cannot open here.
            if await AppBackup.needsIdentity(data) {
                message = BackupError.needsIdentity.localizedDescription
                return
            }
            let backup = PickedBackup(data: data)
            if model.hasConfig { confirming = backup } else { picked = backup }
        }
    }
}

extension View {
    /// Offers to restore a backup sent to Ichor (NotificationRouter.pendingBackup).
    func restoresReceivedBackup() -> some View {
        modifier(ReceivedBackupRestore())
    }
}

private struct PickedBackup: Identifiable {
    let id = UUID()
    let data: Data
}

/// How a new backup is sealed: the file format and either a passphrase or, for an age file
/// only, age public keys (one per line).
struct BackupSeal: Sendable {
    var format: BackupFileFormat
    var passphrase: String
    var recipients: String

    static let ichor = BackupSeal(format: .ichor, passphrase: "", recipients: "")

    /// An age file for public keys: only their age keys open it, on a computer.
    var forRecipients: Bool { format == .age && passphrase.isEmpty && !recipients.isEmpty }
}

/// Asks the clusters to back up (when there are several), the format of a new backup, its
/// passphrase (twice) or, for an age file, the age public keys it is sealed for, and whether to
/// include the API keys and Git tokens (off by default); `seal` runs while the sheet shows
/// progress, with the cluster names chosen (nil for all).
private struct NewBackupPassphraseSheet: View {
    let clusters: [BackupClusterChoice]
    var seal: (_ seal: BackupSeal, _ includeSecrets: Bool, _ clusters: Set<String>?) async throws -> Void
    @Environment(\.dismiss) private var dismiss
    // Every cluster by default: the backup as it always was.
    @State private var selected: Set<String>
    @State private var format: BackupFileFormat = .ichor
    @State private var ageMode: BackupAgeMode = .passphrase
    // Not persisted anywhere: the passphrase only lives in this sheet.
    @State private var passphrase = ""
    @State private var again = ""
    @State private var recipients = ""
    @State private var includeSecrets = false
    @State private var busy = false
    @State private var error: String?

    init(
        clusters: [BackupClusterChoice],
        seal: @escaping (_ seal: BackupSeal, _ includeSecrets: Bool, _ clusters: Set<String>?) async throws -> Void
    ) {
        self.clusters = clusters
        self.seal = seal
        _selected = State(initialValue: Set(clusters.map(\.name)))
    }

    var body: some View {
        NavigationStack {
            Form {
                if clusters.count > 1 {
                    BackupClusterPicker(choices: clusters, selected: $selected, disabled: busy)
                }
                formatSection
                if forRecipients { recipientsSection } else { passphraseSection }
                Section {
                    Toggle("Include API keys and Git tokens", isOn: $includeSecrets)
                        .disabled(busy)
                } footer: {
                    if forRecipients {
                        Text("Anyone with the file and a matching age key can use them.")
                    } else {
                        Text("Anyone with the file and its passphrase can use them.")
                    }
                }
                if let error { Text(error).font(.footnote).foregroundStyle(.statusBad) }
                if busy { ProgressView("Encrypting…") }
            }
            .navigationTitle("Encrypt the backup")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() }.disabled(busy) }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Encrypt and save") { Task { await submit() } }
                        .disabled(problem != nil || busy || noCluster)
                }
            }
        }
        .interactiveDismissDisabled(busy)
    }

    private var formatSection: some View {
        Section {
            Picker("Format", selection: $format) {
                Text("Ichor format (default)").tag(BackupFileFormat.ichor)
                Text("age file").tag(BackupFileFormat.age)
            }
            .disabled(busy)
            if format == .age {
                Picker("Protection", selection: $ageMode) {
                    Text("Passphrase").tag(BackupAgeMode.passphrase)
                    Text("age recipients").tag(BackupAgeMode.recipients)
                }
                .pickerStyle(.segmented)
                .disabled(busy)
            }
        } footer: {
            if format == .age {
                Text(
                    "An age file opens on a computer with the age command (age -d). Sealed with a passphrase, it also restores in Ichor on iOS or Android."
                )
            }
        }
    }

    private var passphraseSection: some View {
        Section {
            SecureField("Passphrase", text: $passphrase).textContentType(.newPassword)
            SecureField("Passphrase again", text: $again).textContentType(.newPassword)
            if let problem, !again.isEmpty { Text(problem).font(.footnote).foregroundStyle(.statusBad) }
        } footer: {
            Text(
                "The backup holds your clusters’ credentials. Choose a passphrase of at least \(backupMinPassphrase) characters; it is needed to restore and cannot be recovered."
            )
        }
    }

    private var recipientsSection: some View {
        Section {
            TextEditor(text: $recipients)
                .font(.caption.monospaced())
                .frame(minHeight: 90)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .accessibilityLabel("age recipients")
                .disabled(busy)
            if let problem, !recipients.isEmpty { Text(problem).font(.footnote).foregroundStyle(.statusBad) }
        } header: {
            Text("age recipients")
        } footer: {
            Text(
                "One age public key (age1…) per line. Only the matching age keys open the file, on a computer: this phone cannot restore it."
            )
        }
    }

    private var forRecipients: Bool { format == .age && ageMode == .recipients }

    /// Several clusters, none of them ticked: nothing to back up.
    private var noCluster: Bool { clusters.count > 1 && selected.isEmpty }

    private var problem: String? {
        if forRecipients {
            switch ageRecipientsProblem(recipients) {
            case .empty: return String(localized: "Paste at least one age public key.")
            case .invalid(let line): return String(localized: "Line \(line) is not an age public key (age1…).")
            case nil: return nil
            }
        }
        switch backupPassphraseProblem(passphrase, again: again) {
        case .tooShort: return String(localized: "Use at least \(backupMinPassphrase) characters.")
        case .mismatch: return String(localized: "The passphrases differ.")
        case nil: return nil
        }
    }

    private func submit() async {
        busy = true
        defer { busy = false }
        error = nil
        // Exactly one of the passphrase and the keys: age refuses a passphrase with other recipients.
        let sealing =
            forRecipients
            ? BackupSeal(format: .age, passphrase: "", recipients: recipients)
            : BackupSeal(format: format, passphrase: passphrase, recipients: "")
        do {
            try await seal(sealing, includeSecrets, backupSelection(of: clusters, selected: selected))
            dismiss()
        } catch {
            self.error = error.localizedDescription
        }
    }
}

/// Asks a picked backup's passphrase and restores it; stays open on a wrong passphrase.
private struct UnlockBackupSheet: View {
    let file: Data
    /// With what became of the backup's plugins, nil when it has none.
    var onRestored: (String?) -> Void
    @Environment(AppModel.self) private var model
    @Environment(AISettings.self) private var ai
    @Environment(GitHostStore.self) private var gitHosts
    @Environment(\.dismiss) private var dismiss
    @State private var passphrase = ""
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    SecureField("Passphrase", text: $passphrase).textContentType(.password)
                    if let error { Text(error).font(.footnote).foregroundStyle(.statusBad) }
                } footer: {
                    Text("Enter the passphrase the backup was encrypted with.")
                }
            }
            .navigationTitle("Open the backup")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() }.disabled(busy) }
                ToolbarItem(placement: .confirmationAction) {
                    // The progress takes the place of the button just pressed, so the form keeps its layout.
                    if busy {
                        ProgressView().accessibilityLabel("Restoring…")
                    } else {
                        Button("Restore") { Task { await restore() } }.disabled(passphrase.isEmpty)
                    }
                }
            }
        }
        .interactiveDismissDisabled(busy)
    }

    private func restore() async {
        busy = true
        defer { busy = false }
        do {
            let note = try await AppBackup.restore(
                file, passphrase: passphrase, model: model, ai: ai, gitHosts: gitHosts)
            onRestored(note)
        } catch {
            self.error = error.localizedDescription
        }
    }
}

struct BackupDocument: FileDocument {
    static var readableContentTypes: [UTType] { [.ichorBackup, .ageBackup] }
    let data: Data

    init(data: Data) { self.data = data }

    init(configuration: ReadConfiguration) throws {
        data = configuration.file.regularFileContents ?? Data()
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}
