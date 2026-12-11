import IchorCore
import SwiftUI

extension View {
    /// The Clusters list's "Share as QR code": shows `cluster` as QR codes a friend scans with
    /// Ichor (Import → QR code), its context and credentials as stored, after a warning and, with
    /// the app lock on, Face ID or the passcode. Set the binding to a row's cluster to start.
    func shareClusterQR(for cluster: Binding<ContextSummary?>) -> some View {
        modifier(ShareClusterQR(cluster: cluster))
    }
}

private struct ShareClusterQR: ViewModifier {
    @Binding var cluster: ContextSummary?

    @Environment(AppModel.self) private var model
    @Environment(LockStore.self) private var lockStore
    @State private var showing: ContextSummary?
    @State private var error: String?

    func body(content: Content) -> some View {
        content
            .alert(
                "Share this cluster as a QR code", isPresented: $cluster.isPresent(), presenting: cluster
            ) { shared in
                Button("Show the QR code") {
                    // The alert clears the binding as it closes: keep the cluster for the codes.
                    let kept = shared
                    Task { await show(kept) }
                }
                Button("Cancel", role: .cancel) {}
            } message: { shared in
                Text(verbatim: warning(for: shared))
            }
            .fullScreenCover(item: $showing) { shared in
                ShareClusterQRScreen(cluster: shared, label: model.labels.of(shared))
            }
            .messageAlert($error)
    }

    /// A Talos cluster can get the friend a certificate of their own instead (Create a config, in
    /// the title menu of the cluster on screen). iOS cannot block a screenshot: the warning says so.
    private func warning(for shared: ContextSummary) -> String {
        let label = model.labels.of(shared)
        return shared.isKube
            ? String(
                localized:
                    "The QR code holds the credentials of \(label) as stored: anyone who scans it gets your access to it. Show it only to someone you trust, where nobody else can photograph it. A screenshot would keep it too."
            )
            : String(
                localized:
                    "The QR code holds the credentials of \(label): anyone who scans it gets your access to it. Show it only to someone you trust, where nobody else can photograph it. A screenshot would keep it too. To give someone their own certificate, with chosen roles and an expiry, switch to this cluster, tap its name at the top and use Create a config for another device instead."
            )
    }

    private func show(_ shared: ContextSummary) async {
        if lockStore.lock.enabled,
            let failure = await Authenticator.authenticate(
                reason: String(localized: "Share a cluster and its credentials"))
        {
            error = failure
            return
        }
        showing = shared
    }
}

/// Full screen, the screen kept awake while the friend scans. The codes hide while the screen is
/// recorded or mirrored, once the app leaves the foreground and after a screenshot; showing them
/// again asks for the lock.
private struct ShareClusterQRScreen: View {
    let cluster: ContextSummary
    let label: String

    @Environment(AppModel.self) private var model
    @Environment(LockStore.self) private var lockStore
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @State private var codes: ShareCodes?
    @State private var images: [UIImage?] = []
    @State private var failure: String?
    @State private var index = 0
    @State private var playing = true
    @State private var revealed = true
    @State private var captured = UIScreen.main.isCaptured
    @State private var message: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    content
                    if let message {
                        Text(verbatim: message).font(.footnote).foregroundStyle(.statusWarn)
                    }
                    Text(
                        "On the other phone, open Ichor, then Add a cluster › QR code, and point the camera at this screen."
                    )
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                }
                .padding()
            }
            .navigationTitle(Text(verbatim: label))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
            }
        }
        .task { await load() }
        .task(id: CycleStep(count: codes?.codes.count ?? 0, index: index, playing: playing, visible: visible)) {
            await advance()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase != .active { revealed = false }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIScreen.capturedDidChangeNotification)) { _ in
            captured = UIScreen.main.isCaptured
            if captured { revealed = false }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.userDidTakeScreenshotNotification)) { _ in
            revealed = false
            message = String(localized: "A screenshot was taken: it may contain the QR code. Delete it.")
        }
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        .onDisappear {
            UIApplication.shared.isIdleTimerDisabled = false
            // Don't keep the credential around.
            codes = nil
            images = []
        }
    }

    private var visible: Bool { revealed && !captured && scenePhase == .active }

    @ViewBuilder
    private var content: some View {
        if let failure {
            LoadFailureRow(message: failure) { await load() }
        } else if let codes {
            ShareQRCarousel(
                codes: codes, images: images, index: $index, playing: $playing, visible: visible,
                captured: captured, reveal: { Task { await reveal() } })
        } else {
            ProgressView().frame(maxWidth: .infinity, minHeight: 200)
        }
    }

    private func load() async {
        failure = nil
        do {
            let loaded = try await TalosClient.clusterShareCodes(
                talos: model.yaml, kube: model.kubeYAML, context: cluster)
            images = loaded.codes.map(makeQRCode)
            index = 0
            codes = loaded
        } catch {
            failure = error.localizedDescription
        }
    }

    /// The next code of a set once its time is up, while playing and on screen.
    private func advance() async {
        guard let codes, codes.isSet, playing, visible else { return }
        try? await Task.sleep(for: ShareCodes.partInterval)
        guard !Task.isCancelled else { return }
        index = codes.next(after: index)
    }

    private func reveal() async {
        if lockStore.lock.enabled,
            let failure = await Authenticator.authenticate(
                reason: String(localized: "Share a cluster and its credentials"))
        {
            message = failure
            return
        }
        message = nil
        revealed = true
    }
}

/// What restarts the timer of the code on screen: the codes loading, a step, play / pause, hiding.
private struct CycleStep: Hashable {
    let count: Int
    let index: Int
    let playing: Bool
    let visible: Bool
}

/// One code, or a set shown one after the other (the scanner collects them in any order).
private struct ShareQRCarousel: View {
    let codes: ShareCodes
    let images: [UIImage?]
    @Binding var index: Int
    @Binding var playing: Bool
    let visible: Bool
    let captured: Bool
    let reveal: () -> Void

    var body: some View {
        VStack(spacing: 12) {
            code
            if captured {
                Text("Hidden while the screen is recorded or mirrored.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            } else if !visible {
                Button("Show QR code", action: reveal)
            }
            if codes.isSet {
                Text("Code \(index + 1) of \(codes.codes.count)").font(.headline)
                controls
                Text(
                    "The \(codes.codes.count) codes take turns: keep the camera on the screen until the other phone has read them all, in any order."
                )
                .font(.footnote)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            }
        }
    }

    @ViewBuilder
    private var code: some View {
        if let image = images.indices.contains(index) ? images[index] : nil {
            ZStack {
                Image(uiImage: image)
                    .interpolation(.none)
                    .resizable()
                    .scaledToFit()
                    .blur(radius: visible ? 0 : 24)
                    .opacity(visible ? 1 : 0.15)
                    .accessibilityLabel(Text("QR code of the cluster config"))
                if !visible {
                    Image(systemName: "eye.slash").font(.largeTitle).foregroundStyle(.secondary)
                        .accessibilityHidden(true)
                }
            }
            .frame(maxWidth: 360)
            .padding(8)
            .background(Color.white, in: RoundedRectangle(cornerRadius: 8))
        } else {
            Label("This cluster is too large for a QR code.", systemImage: "qrcode")
                .font(.footnote)
                .foregroundStyle(.statusWarn)
        }
    }

    private var controls: some View {
        HStack(spacing: 24) {
            Button {
                index = codes.previous(before: index)
            } label: {
                Label("Previous code", systemImage: "chevron.left").labelStyle(.iconOnly)
            }
            Button {
                playing.toggle()
            } label: {
                if playing {
                    Label("Pause", systemImage: "pause.fill").labelStyle(.iconOnly)
                } else {
                    Label("Play", systemImage: "play.fill").labelStyle(.iconOnly)
                }
            }
            Button {
                index = codes.next(after: index)
            } label: {
                Label("Next code", systemImage: "chevron.right").labelStyle(.iconOnly)
            }
        }
        .font(.title2)
        .buttonStyle(.bordered)
    }
}
