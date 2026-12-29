@preconcurrency import Shared
import SwiftUI

/// The signals of the band as they arrive, to see whether it sits well before recording: nothing is stored. The raw
/// streams need their consent like everywhere (ADR-0030); the connection ends with the page.
struct LiveSignalsView: View {
    @ObservedObject private var model = SensorModel.shared
    @State private var signals = [LiveSignal(stream: .ecg), LiveSignal(stream: .ppg)]

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if !AppModel.shared.consents.granted.contains("raw_signals") {
                    Text("Allow “Raw signals of the band” in Health data from sensors to see them.")
                } else {
                    Text("Nothing on this page is stored.")
                    if let bpm = model.status.bpm { Text("\(bpm) bpm").font(.title) }
                    TimelineView(.periodic(from: .now, by: 0.1)) { context in
                        VStack(alignment: .leading) {
                            ForEach(Array(signals.enumerated()), id: \.offset) { index, signal in
                                Text(index == 0 ? "ECG" : "PPG").font(.headline)
                                if signal.frames == 0 { Text("No data from this signal yet.").font(.footnote) }
                                line(signal, context.date)
                            }
                        }
                    }
                    Text("Not a medical recording.").font(.footnote)
                }
            }
            .padding()
        }
        .navigationTitle("Live signals")
        .onAppear {
            let sensor = AppModel.shared.sensor
            let uuids = SynapseContractKt.SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS
            sensor.onLive = { uuid, data in
                for signal in signals where uuids[signal.stream] == uuid { signal.onNotify(data: data) }
            }
            sensor.startPreview(signals: true)
        }
        .onDisappear {
            AppModel.shared.sensor.onLive = nil
            // Back on the sensor's page: the raw streams stop with this one.
            AppModel.shared.sensor.startPreview(signals: false)
        }
    }

    /// `date` is read so that only the drawing is made again at every tick.
    private func line(_ signal: LiveSignal, _ date: Date) -> some View {
        Canvas { context, size in
            _ = date
            let values = signal.values().map { ($0 as? NSNumber)?.doubleValue }
            let known = values.compactMap { $0 }
            guard values.count > 1, let low = known.min(), let high = known.max() else { return }
            let span = max(high - low, 1)
            var path = Path()
            var drawing = false
            for (index, value) in values.enumerated() {
                guard let value else {
                    drawing = false
                    continue
                }
                let point = CGPoint(
                    x: CGFloat(index) / CGFloat(values.count - 1) * size.width,
                    y: size.height * CGFloat(1 - (value - low) / span)
                )
                if drawing { path.addLine(to: point) } else { path.move(to: point) }
                drawing = true
            }
            context.stroke(path, with: .color(.green), lineWidth: 2)
        }
        .frame(height: 120)
        .accessibilityHidden(true)
    }
}
