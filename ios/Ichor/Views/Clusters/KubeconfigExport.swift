import IchorCore
import SwiftUI
import UniformTypeIdentifiers

/// "Export kubeconfig…" of the cluster title menu: the admin kubeconfig Talos issues (os:admin), or
/// the stored one of a cluster added from a kubeconfig, written only to the file the user picks,
/// after Face ID when the app lock is on. Setting `requested` starts it; the result is an alert.
private struct KubeconfigExport: ViewModifier {
    @Binding var requested: Bool
    @Environment(AppModel.self) private var model
    @Environment(LockStore.self) private var lockStore
    @State private var document: YAMLDocument?
    @State private var exporting = false
    @State private var message: String?

    func body(content: Content) -> some View {
        content
            .onChange(of: requested) { _, on in
                guard on else { return }
                requested = false
                Task { await export() }
            }
            .fileExporter(
                isPresented: $exporting, document: document, contentType: .yaml,
                defaultFilename: "kubeconfig-\(model.activeContext).yaml"
            ) { result in
                switch result {
                case .success: message = String(localized: "Saved.")
                case .failure(let error): message = error.localizedDescription
                }
                document = nil  // don't keep the credential around
            }
            .messageAlert($message)
    }

    private func export() async {
        guard let client = model.client else { return }
        if lockStore.lock.enabled,
            let failure = await Authenticator.authenticate(reason: String(localized: "Export kubeconfig"))
        {
            message = failure
            return
        }
        do {
            // A cluster added from a kubeconfig: its own context, from the stored kubeconfig.
            if model.activeIsKube {
                document = YAMLDocument(
                    text: try await TalosClient.exportKubeContext(stored: client.config, context: client.context))
            } else {
                document = YAMLDocument(text: try await client.kubeconfig())
            }
            exporting = true
        } catch {
            message = error.localizedDescription
        }
    }
}

extension View {
    /// Exports the active cluster's kubeconfig when `requested` turns true (see `KubeconfigExport`).
    func kubeconfigExport(requested: Binding<Bool>) -> some View {
        modifier(KubeconfigExport(requested: requested))
    }
}

struct YAMLDocument: FileDocument {
    static var readableContentTypes: [UTType] { [.yaml] }
    var text: String

    init(text: String) { self.text = text }

    init(configuration: ReadConfiguration) throws {
        text = String(data: configuration.file.regularFileContents ?? Data(), encoding: .utf8) ?? ""
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: Data(text.utf8))
    }
}
