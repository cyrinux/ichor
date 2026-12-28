import IchorCore
import SwiftUI

/// One Garage node's background workers, like `garage worker list`: the failing ones with their
/// last error, the running ones, those with work queued, the idle ones folded away. Read when
/// the node is opened and every 15 s while it stays open; each queue draws how it moved.
struct GarageWorkersView: View {
    let instance: GarageInstance
    let node: GarageNode

    @Environment(AppModel.self) private var model
    @State private var state: LoadState<GarageWorkerNode> = .loading
    @State private var queues: [Int64: [GarageQueueSample]] = [:]
    @State private var showIdle = false

    var body: some View {
        LoadStateView(state: state, retry: load) { workers in
            List {
                Section {
                    if !workers.error.isEmpty {
                        Label(
                            String(localized: "The node did not answer: \(workers.error)"),
                            systemImage: "exclamationmark.triangle"
                        )
                        .foregroundStyle(.statusBad)
                    } else if workers.workers.isEmpty {
                        Text("Garage reported no workers")
                    }
                } footer: {
                    Text("Read again every 15 s while open")
                }
                group("Failing", workers.workers.filter(\.failing))
                group("Running", workers.workers.filter { !$0.failing && $0.active })
                group(
                    "Work queued",
                    workers.workers.filter { !$0.failing && !$0.active && !$0.quiet }.sorted { $0.queue > $1.queue })
                idleSection(workers.workers.filter(\.quiet))
            }
            .refreshable { await load() }
            .themedBackground()
        }
        .task {
            while !Task.isCancelled {
                await load()
                try? await Task.sleep(for: .seconds(15))
            }
        }
        .navigationTitle(Text("Workers · \(node.label)"))
        .navigationBarTitleDisplayMode(.inline)
    }

    @ViewBuilder
    private func group(_ title: LocalizedStringKey, _ workers: [GarageWorker]) -> some View {
        if !workers.isEmpty {
            Section(title) {
                ForEach(workers) { WorkerRow(worker: $0, samples: queues[$0.id] ?? []) }
            }
        }
    }

    @ViewBuilder
    private func idleSection(_ idle: [GarageWorker]) -> some View {
        if !idle.isEmpty {
            Section {
                Button(
                    showIdle
                        ? String(localized: "Hide idle workers")
                        : String(localized: "Show \(String(idle.count)) idle workers")
                ) {
                    showIdle.toggle()
                }
                if showIdle {
                    ForEach(idle) { WorkerRow(worker: $0, samples: []) }
                }
            }
        }
    }

    private func load() async {
        guard let client = model.client else { return }
        let loaded: LoadState<GarageWorkerNode> = await .from {
            try await client.garageWorkers(instance, node: node.nodeID)
        }
        if case .loaded(let workers, let at, _) = loaded {
            queues = GarageQueueTrend.sampled(queues, workers, at: at)
        }
        state = state.refreshed(with: loaded)
    }
}

/// A worker: its state, queue (with its trend), errors and last error.
private struct WorkerRow: View {
    let worker: GarageWorker
    let samples: [GarageQueueSample]

    private var health: ServiceHealth {
        if worker.consecutiveErrors >= GarageWorker.stuckRuns { return .critical }
        if worker.failing { return .warning }
        return worker.active ? .ok : .idle
    }

    private var rate: Double? { GarageQueueTrend.perMinute(samples) }

    var body: some View {
        ResourceRow(health: health, title: worker.name, subtitle: details, trailing: trailing) {
            if !worker.lastError.isEmpty && worker.lastErrorSecs >= 0 {
                let ago = localizedDuration(worker.lastErrorSecs)
                Text(verbatim: String(localized: "last error \(ago) ago: \(worker.lastError)"))
                    .font(.caption.monospaced())
                    .foregroundStyle(worker.failing ? Color.statusBad : Color.secondary)
            }
            if samples.count >= 2 {
                QueueSparkline(values: samples.map(\.value))
                    .stroke((rate ?? 0) > 0 ? Color.statusWarn : Color.statusOK, lineWidth: 1.5)
                    .frame(height: 18)
                    .padding(.top, 4)
                    .accessibilityHidden(true)
            }
        }
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder private var trailing: some View {
        if worker.state == "throttled" {
            Tag(String(localized: "throttled"), color: .secondary)
        }
    }

    private var details: String {
        var parts: [String] = []
        switch worker.state {
        case "busy": parts.append(String(localized: "busy"))
        case "idle": parts.append(String(localized: "idle"))
        case "done": parts.append(String(localized: "done"))
        default: break
        }
        if worker.queue > 0 { parts.append(String(localized: "queue \(worker.queue.formatted())")) }
        if let rate, rate.rounded() != 0 {
            let n = Int64(rate.rounded())
            let signed = n > 0 ? "+" + n.formatted() : "−" + (-n).formatted()
            parts.append(String(localized: "\(signed)/min"))
        }
        if worker.tranquility >= 0 { parts.append(String(localized: "tranquility \(String(worker.tranquility))")) }
        if worker.errors > 0 {
            let errors = worker.errors.formatted()
            let runs = worker.consecutiveErrors.formatted()
            parts.append(String(localized: "\(errors) errors, \(runs) in a row"))
        }
        if !worker.progress.isEmpty { parts.append(worker.progress) }
        return parts.joined(separator: " · ")
    }
}

/// A queue's reads since the view opened, scaled to their own range: the shape, not the size.
private struct QueueSparkline: Shape {
    let values: [Int64]

    func path(in rect: CGRect) -> Path {
        var path = Path()
        guard values.count >= 2, let lo = values.min(), let hi = values.max() else { return path }
        let span = Double(max(hi - lo, 1))
        let step = rect.width / CGFloat(values.count - 1)
        for (i, v) in values.enumerated() {
            let point = CGPoint(x: CGFloat(i) * step, y: rect.height - rect.height * CGFloat(Double(v - lo) / span))
            if i == 0 { path.move(to: point) } else { path.addLine(to: point) }
        }
        return path
    }
}
