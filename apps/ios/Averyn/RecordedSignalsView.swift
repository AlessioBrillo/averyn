@preconcurrency import Shared
import SwiftUI

/// Buckets asked for a screen: about two per point of a phone held upright.
private let windowPoints: Int32 = 600
/// The rows of the list of holes: past them the count says it.
private let gapsListed = 20

/// The raw signals recorded with an activity, from the file of this phone. One stream at a time is held in memory;
/// every bucket is drawn from its lowest to its highest value, so no peak is lost at any zoom. The holes are breaks
/// in the line and rows of a list.
struct RecordedSignalsView: View {
    let activityId: String
    let raw: SynapseRawDto

    @State private var stream = ""
    @State private var recording: SynapseRecording?
    @State private var failed = false
    @State private var range = SignalRange(fromMs: 0, toMs: 1)
    @State private var window: SynapseWindowDto?

    private var total: Double { max(Double(raw.durationMs), 1) }
    private var streams: [SynapseRawStreamDto] { raw.streams.filter { $0.values > 0 } }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Picker("Signal", selection: $stream) {
                    ForEach(streams, id: \.stream) { Text(streamTitle($0.stream)).tag($0.stream) }
                }
                if failed { Text("These signals could not be read.") }
                if let window {
                    content(window)
                } else if !failed {
                    ProgressView()
                }
            }
            .padding()
        }
        .navigationTitle("Recorded signals")
        .onAppear {
            if stream.isEmpty {
                stream = streams.first?.stream ?? ""
                range = SignalRange(fromMs: 0, toMs: total)
            }
        }
        .task(id: stream) { await read() }
        .onChange(of: range.fromMs) { _, _ in draw() }
        .onChange(of: range.toMs) { _, _ in draw() }
    }

    private var wire: SynapseRawStream? { SynapseRawStream.entries.first { $0.wireName == stream } }

    private func read() async {
        recording = nil
        window = nil
        failed = false
        guard let wire else { return }
        let store = AppModel.shared.store
        let id = activityId
        recording = await Task.detached(priority: .userInitiated) { () -> SynapseRecording? in
            guard store.hasSynapse(activityId: id, kind: .raw) else { return nil }
            return SynapseRecording.companion.read(
                sidecar: store.readSynapse(activityId: id, kind: .raw), keep: [wire]
            )
        }.value
        failed = recording == nil
        draw()
    }

    private func draw() {
        guard let recording, let wire else { return }
        window = recording.window(
            stream: wire, fromMs: Int64(range.fromMs), toMs: Int64(range.toMs), maxPoints: windowPoints
        )
    }

    @ViewBuilder
    private func content(_ window: SynapseWindowDto) -> some View {
        ForEach(Array(window.channels.enumerated()), id: \.offset) { index, channel in
            Text("\(channel.name) (\(channel.unit))").font(.footnote)
            line(window, channel: index)
        }
        Text("\(formatDuration(Int64(range.fromMs))) – \(formatDuration(Int64(range.toMs))) · \(span(range.toMs - range.fromMs))")
        HStack {
            Button("Back") { range = range.moved(share: -0.5, totalMs: total) }
            Button("Forward") { range = range.moved(share: 0.5, totalMs: total) }
            Button("Closer") { range = range.zoomed(factor: 0.25, totalMs: total) }
            Button("Farther") { range = range.zoomed(factor: 4, totalMs: total) }
        }
        .buttonStyle(.bordered)
        gaps(window.gaps)
    }

    private func line(_ window: SynapseWindowDto, channel: Int) -> some View {
        Canvas { context, size in
            let segments = window.segments.map { segment in
                (
                    t0: segment.t0Ms, bucket: segment.bucketMs,
                    low: (segment.min[channel]).map { ($0 as? NSNumber)?.doubleValue },
                    high: (segment.max[channel]).map { ($0 as? NSNumber)?.doubleValue }
                )
            }
            guard let low = segments.flatMap({ $0.low.compactMap { $0 } }).min(),
                  let high = segments.flatMap({ $0.high.compactMap { $0 } }).max() else { return }
            let height = high > low ? high - low : 1
            let width = Double(max(window.toMs - window.fromMs, 1))
            func y(_ value: Double) -> CGFloat { size.height * CGFloat(1 - (value - low) / height) }
            var path = Path()
            for segment in segments {
                var drawing = false
                for (index, bottom) in segment.low.enumerated() {
                    guard let bottom, let top = segment.high[index] else {
                        drawing = false
                        continue
                    }
                    let ms = segment.t0 + (Double(index) + 0.5) * segment.bucket
                    let x = CGFloat((ms - Double(window.fromMs)) / width) * size.width
                    let upper = CGPoint(x: x, y: y(top))
                    if drawing { path.addLine(to: upper) } else { path.move(to: upper) }
                    path.addLine(to: CGPoint(x: x, y: y(bottom)))
                    drawing = true
                }
            }
            context.stroke(path, with: .color(.green), lineWidth: 1.5)
        }
        .frame(height: 140)
        .accessibilityHidden(true)
    }

    /// "2.5 s" or "350 ms": the span on the screen, where minutes would say nothing about a heartbeat.
    private func span(_ ms: Double) -> String {
        ms < 1_000 ? "\(Int(ms.rounded())) ms" : String(format: "%.1f s", ms / 1_000)
    }

    /// The holes of what is on the screen, for who cannot see the breaks of the line.
    @ViewBuilder
    private func gaps(_ gaps: [SynapseGapDto]) -> some View {
        if gaps.isEmpty {
            Text("No holes in this stretch.")
        }
        ForEach(Array(gaps.prefix(gapsListed).enumerated()), id: \.offset) { _, gap in
            Text("\(formatDuration(gap.tMs)) · \(span(Double(gap.durMs))) · \(reason(gap.reason))")
        }
        if gaps.count > gapsListed { Text(tr("and %@ more", "\(gaps.count - gapsListed)")) }
    }

    private func reason(_ reason: String) -> String {
        switch reason {
        case "lost_frames": return tr("frames lost on the radio")
        case "device_dropped": return tr("dropped by the band")
        case "restart": return tr("the band restarted")
        default: return tr("reconnected")
        }
    }
}
