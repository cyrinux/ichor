import SwiftUI
import IchorCore
import Ichorgo

/// The serial console (only while the VM runs) and the serial log kept on the node of a Talos
/// VM: both need os:admin.
struct TalosVMConsoleSection: View {
    let ref: TalosVMRef

    @Environment(AppModel.self) private var model

    var body: some View {
        let allowed = model.allows(.talosVMConsole)
        Section {
            NavigationLink("Console") { TalosVMConsoleView(node: ref.node, name: ref.vm.name) }
                .disabled(!allowed || !ref.vm.running)
            NavigationLink("Logs") {
                LogsView(node: ref.node, hostname: ref.hostname, service: nil, talosVM: ref.vm.name)
            }
            .disabled(!allowed)
            if allowed && !ref.vm.running {
                Text("Start the VM first to open its console.").font(.caption).foregroundStyle(.secondary)
            }
        } header: {
            Text("Serial console")
        }
        if !allowed {
            Section {
                RoleNotice(feature: .talosVMConsole, roles: model.activeSummary?.roles ?? [])
            }
        }
    }
}

/// `talosctl hypervisor console VM`: the serial console of a running Talos VM in the app's
/// terminal, through the node's API. Nothing to set up: a hint, then the terminal. The console
/// ends when the view goes, which frees its single session.
struct TalosVMConsoleView: View {
    let node: String
    let name: String

    @Environment(AppModel.self) private var model
    @Environment(LockStore.self) private var lockStore
    @State private var shell = DebugShell()
    @State private var error: String?

    var body: some View {
        Group {
            switch shell.state {
            case .setup:
                Form {
                    Section {
                        Text("Opens the serial console of \(name), like talosctl hypervisor console.")
                            .font(.callout)
                    } footer: {
                        Text(
                            "One session at a time: while this one is open, another one is refused. Only new output shows; what the guest wrote before is in its log."
                        )
                    }
                    if let error { Text(error).foregroundStyle(.statusBad) }
                    Button("Connect") { Task { await start() } }
                }
            default:
                VStack(spacing: 0) {
                    if let status = shell.statusLine {
                        HStack {
                            Text(status).font(.footnote)
                            Spacer()
                            if case .exited = shell.state { Button("Reconnect") { shell.reset() } }
                        }
                        .padding(.horizontal).padding(.vertical, 6)
                        .background(.bar)
                    }
                    TerminalHost(shell: shell)
                }
                .background(Color(red: 0.04, green: 0.07, blue: 0.13))
            }
        }
        .navigationTitle(Text(verbatim: name))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if shell.isActive {
                ToolbarItem(placement: .primaryAction) { Button("Stop") { shell.stop() } }
            }
        }
        .onDisappear { shell.stop() }
        .allowsLandscape()
    }

    /// The console may sit at a logged-in shell: with the app lock on, it asks like a pod's.
    private func start() async {
        guard let client = model.client else { return }
        if lockStore.lock.enabled,
            let failure = await Authenticator.authenticate(reason: String(localized: "Serial console of \(name)"))
        {
            error = failure
            return
        }
        error = nil
        let (node, name) = (node, name)
        shell.start { listener, _, _ in
            client.startNodeVMConsole(node: node, vm: name, listener: listener)
        }
    }
}
