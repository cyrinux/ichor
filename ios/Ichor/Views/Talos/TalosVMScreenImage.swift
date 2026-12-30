import IchorCore
import SwiftUI
import UIKit

/// The screen of a running Talos VM as one image (os:admin, Talos 1.15), fitted to the sheet's
/// width with the time it was taken and Refresh. Never loaded without a tap: it is an os:admin
/// call and a guest's screen can show secrets. The image lives in this view's state only and goes
/// with the sheet. Called "screen" to keep it apart from the app's screenshot mode.
struct TalosVMScreenSection: View {
    let ref: TalosVMRef

    @Environment(AppModel.self) private var model
    @State private var image: UIImage?
    @State private var takenAt: Date?
    @State private var loading = false
    @State private var error: String?

    var body: some View {
        if ref.vm.showsScreen {
            Section {
                if let image {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFit()
                        .frame(maxWidth: .infinity)
                        .accessibilityLabel(Text("Screen of virtual machine \(ref.vm.name)"))
                }
                if let takenAt {
                    Text("Taken at \(takenAt.formatted(date: .omitted, time: .standard))")
                        .font(.caption).foregroundStyle(.secondary)
                }
                if let error {
                    Text(verbatim: error).font(.caption).foregroundStyle(.statusBad)
                }
                Button {
                    Task { await load() }
                } label: {
                    HStack {
                        Text(image == nil ? "Show screen" : "Refresh")
                        if loading {
                            Spacer()
                            ProgressView()
                        }
                    }
                }
                .disabled(loading)
            } header: {
                Text("Screen")
            }
        }
    }

    private func load() async {
        guard let client = model.client, !loading else { return }
        loading = true
        defer { loading = false }
        do {
            let data = try await client.nodeVMScreen(node: ref.node, vm: ref.vm.name)
            guard let decoded = UIImage(data: data) else {
                error = String(localized: "The screen image could not be read.")
                return
            }
            image = decoded
            takenAt = Date()
            error = nil
        } catch {
            self.error = error.localizedDescription
        }
    }
}
