import SwiftUI
import IchorCore

/// The New sheet (no `editing`) or the Edit sheet of `editing` for a Talos VM on `node` (os:admin):
/// name, CPUs and memory against the node's totals, hardware profile, wanted power state, serial
/// console, disks and network interfaces. Review asks the Go core to check the form against the
/// node's config; problems show under the field they concern (or at the top), and a form that
/// passes goes to `onReview`: the machine config editor reviews its diff and tries it. A node
/// without a storage pool gets one line saying so instead of the form.
struct TalosVirtualMachineFormSheet: View {
    let node: String
    let hostname: String
    /// The VM edited; nil for a new one.
    let editing: String?
    let onReview: (TalosVMForm) -> Void

    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var state: LoadState<TalosVMOptions> = .loading
    @State private var form = TalosVMForm()
    @State private var problems: [TalosVMFormField: [String]] = [:]
    @State private var message: String?
    @State private var checking = false

    var body: some View {
        NavigationStack {
            LoadStateView(state: state, retry: load) { options in
                content(options)
            }
            .navigationTitle(editing.map { Text("Edit \($0)") } ?? Text("New virtual machine"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Review") { Task { await review() } }
                        .disabled(!canReview)
                }
            }
            .task { await load() }
            .onChange(of: form) {
                problems = [:]
                message = nil
            }
        }
    }

    private var options: TalosVMOptions? {
        if case .loaded(let options, _, _) = state { return options }
        return nil
    }

    private var nameTaken: Bool {
        editing == nil && (options?.existing ?? []).contains(form.name.trimmingCharacters(in: .whitespaces))
    }

    private var canReview: Bool {
        guard let options, !options.pools.isEmpty else { return false }
        return form.isComplete && !nameTaken && !checking
    }

    @ViewBuilder private func content(_ options: TalosVMOptions) -> some View {
        if options.pools.isEmpty {
            ContentUnavailableView {
                Label("No storage pool", systemImage: "externaldrive.badge.xmark")
            } description: {
                Text(
                    "This node declares no storage pool: add a StoragePoolConfig document to its machine config first."
                )
            }
        } else {
            Form {
                Section {
                    Text(verbatim: hostname).font(.caption.monospaced()).foregroundStyle(.secondary)
                    problemLines(.general)
                    if let message { Text(message).font(.callout).foregroundStyle(.secondary) }
                }
                TalosVMFormMainSection(
                    form: $form, options: options, editing: editing != nil, nameTaken: nameTaken, problems: problems)
                TalosVMFormDisksSection(form: $form, options: options, problems: problems[.disks] ?? [])
                TalosVMFormInterfacesSection(form: $form, options: options, problems: problems[.interfaces] ?? [])
                Section {
                    if checking { ProgressView() }
                } footer: {
                    Text(
                        "The change is a machine config change: you review its diff, then it is tried on the node and reverts by itself unless you keep it."
                    )
                }
            }
        }
    }

    @ViewBuilder private func problemLines(_ field: TalosVMFormField) -> some View {
        ForEach(problems[field] ?? [], id: \.self) { problem in
            Text(verbatim: problem).font(.caption).foregroundStyle(.statusBad)
        }
    }

    private func load() async {
        guard let client = model.client else { return }
        let result: LoadState<TalosVMOptions> = await .from { try await client.nodeVMOptions(node: node) }
        if case .loaded(let options, _, _) = result, form == TalosVMForm() {
            form = editing.flatMap { options.forms[$0] } ?? TalosVMForm.new(options)
        }
        state = result
    }

    /// Asks the Go core to build and check the form; a form that makes a change goes to the editor.
    private func review() async {
        guard let client = model.client, !checking else { return }
        let sent = form
        checking = true
        defer { checking = false }
        do {
            let result = try await client.nodeVMConfigDraft(node: node, form: sent)
            guard form == sent else { return }  // changed meanwhile
            if !result.problems.isEmpty {
                problems = TalosVMFormField.grouped(result.problems)
            } else if result.same {
                message = String(localized: "The node already has this virtual machine as it is.")
            } else {
                dismiss()
                onReview(sent)
            }
        } catch {
            message = error.localizedDescription
        }
    }
}

/// Name, CPUs, memory, profile, power state and serial console, each with the Go core's problems.
private struct TalosVMFormMainSection: View {
    @Binding var form: TalosVMForm
    let options: TalosVMOptions
    let editing: Bool
    let nameTaken: Bool
    let problems: [TalosVMFormField: [String]]

    var body: some View {
        Section {
            TextField("Name", text: $form.name)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .font(.body.monospaced())
                .disabled(editing)
            if nameTaken {
                Text("A virtual machine with this name already exists.").font(.caption).foregroundStyle(.statusBad)
            }
            lines(.name)
            numberField(String(localized: "CPUs"), value: $form.cpus, total: options.cpus > 0 ? "\(options.cpus)" : nil)
            lines(.cpus)
            numberField(
                String(localized: "Memory (MiB)"), value: $form.memoryMiB,
                total: options.memoryBytes > 0 ? formatBytes(options.memoryBytes) : nil)
            lines(.memory)
            Picker("Profile", selection: $form.profile) {
                Text("Default").tag("")
                ForEach(options.profiles, id: \.self) { Text(verbatim: $0).tag($0) }
            }
            lines(.profile)
            Toggle("Keep it running", isOn: $form.running)
            lines(.power)
            Toggle("Serial console", isOn: $form.serialConsole)
        }
    }

    private func numberField(_ label: String, value: Binding<Int>, total: String?) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            LabeledContent(label) {
                TextField(label, value: value, format: .number)
                    .keyboardType(.numberPad)
                    .multilineTextAlignment(.trailing)
            }
            if let total {
                Text("The node has \(total)").font(.caption).foregroundStyle(.secondary)
            }
        }
    }

    @ViewBuilder private func lines(_ field: TalosVMFormField) -> some View {
        ForEach(problems[field] ?? [], id: \.self) { problem in
            Text(verbatim: problem).font(.caption).foregroundStyle(.statusBad)
        }
    }
}

/// The form's disks: each with its pool, a blank disk or a content library's file, and its size.
private struct TalosVMFormDisksSection: View {
    @Binding var form: TalosVMForm
    let options: TalosVMOptions
    let problems: [String]

    var body: some View {
        Section {
            ForEach($form.disks, id: \.name) { $disk in
                VStack(alignment: .leading, spacing: 6) {
                    Text(verbatim: disk.name).font(.subheadline.monospaced())
                    Picker("Storage pool", selection: $disk.pool) {
                        ForEach(options.pools, id: \.self) { Text(verbatim: $0).tag($0) }
                    }
                    Picker("Contents", selection: $disk.source) {
                        Text("Blank disk").tag("")
                        ForEach(images(disk), id: \.self) { Text(verbatim: $0).tag($0) }
                    }
                    if disk.isCdrom {
                        Text("Attached as a CD-ROM: it has no size of its own.").font(.caption)
                            .foregroundStyle(.secondary)
                    } else {
                        LabeledContent("Size (GiB)") {
                            TextField("Size (GiB)", value: $disk.sizeGiB, format: .number)
                                .keyboardType(.numberPad)
                                .multilineTextAlignment(.trailing)
                        }
                    }
                }
            }
            .onDelete { form.disks.remove(atOffsets: $0) }
            ForEach(problems, id: \.self) { Text(verbatim: $0).font(.caption).foregroundStyle(.statusBad) }
            Button {
                form.addDisk(pool: options.pools.first ?? "")
            } label: {
                Label("Add a disk", systemImage: "plus")
            }
        } header: {
            Text("Disks")
        }
    }

    /// The libraries' files, and the disk's own image when the node no longer lists it.
    private func images(_ disk: TalosVMFormDisk) -> [String] {
        let all = options.images
        return disk.image.isEmpty || all.contains(disk.image) ? all : all + [disk.image]
    }
}

/// The form's network interfaces: each on a link, joined to a bridge or through a macvtap.
private struct TalosVMFormInterfacesSection: View {
    @Binding var form: TalosVMForm
    let options: TalosVMOptions
    let problems: [String]

    var body: some View {
        Section {
            ForEach($form.interfaces, id: \.name) { $nic in
                VStack(alignment: .leading, spacing: 6) {
                    Text(verbatim: nic.name).font(.subheadline.monospaced())
                    Picker("Link", selection: linkBinding($nic)) {
                        ForEach(links(nic), id: \.self) { Text(verbatim: $0).tag($0) }
                    }
                    Picker("Attachment", selection: $nic.attachment) {
                        Text(verbatim: TalosVMForm.attachBridge).tag(TalosVMForm.attachBridge)
                        Text(verbatim: TalosVMForm.attachMacvtap).tag(TalosVMForm.attachMacvtap)
                    }
                }
            }
            .onDelete { form.interfaces.remove(atOffsets: $0) }
            ForEach(problems, id: \.self) { Text(verbatim: $0).font(.caption).foregroundStyle(.statusBad) }
            Button {
                form.addInterface(link: options.links.first(where: \.isBridge) ?? options.links.first)
            } label: {
                Label("Add an interface", systemImage: "plus")
            }
        } header: {
            Text("Network interfaces")
        }
    }

    /// Picking a link also picks the attachment that fits it.
    private func linkBinding(_ nic: Binding<TalosVMFormInterface>) -> Binding<String> {
        Binding(
            get: { nic.wrappedValue.link },
            set: { name in
                nic.wrappedValue.link = name
                nic.wrappedValue.attachment = TalosVMForm.attachment(for: options.links.first { $0.name == name })
            })
    }

    /// The node's links, and the interface's own link when the node no longer lists it.
    private func links(_ nic: TalosVMFormInterface) -> [String] {
        let all = options.links.map(\.name)
        return nic.link.isEmpty || all.contains(nic.link) ? all : all + [nic.link]
    }
}
