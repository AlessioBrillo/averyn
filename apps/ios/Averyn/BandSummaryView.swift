@preconcurrency import Shared
import SwiftUI

/// What the band recorded during an activity, from the files of this phone: nothing is drawn for an activity without
/// one. Imported data, shown as "via Synapse" and never mixed into the numbers of the activity (ADR-0014).
struct BandSummaryView: View {
    let activityId: String

    @State private var summary: SynapseSummaryDto?
    @State private var numbers: BandNumbers?

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let summary {
                Text("From the band, via Synapse").font(.headline)
                if let numbers {
                    Text(tr("The band covers %@ of the recording.", "\(numbers.coveredPercent)%"))
                    if let quality = numbers.quality {
                        Text(tr("Optical signal quality %@", "\(Int((quality.doubleValue * 100).rounded()))%"))
                    }
                    if let start = numbers.batteryStart, let end = numbers.batteryEnd {
                        Text(tr("Band battery %@ → %@", "\(start.intValue)%", "\(end.intValue)%"))
                    }
                    if numbers.lostFrames > 0 { Text(tr("%@ frames lost", "\(numbers.lostFrames)")) }
                    if numbers.interruptions > 0 { Text(tr("The link dropped %@ times.", "\(numbers.interruptions)")) }
                }
                if let raw = summary.raw {
                    ForEach(raw.streams, id: \.stream) { stream in
                        Text(
                            "\(streamTitle(stream.stream)) · \(formatDuration(max(stream.endMs - stream.startMs, 0)))"
                                + (stream.lostFrames > 0 ? " · " + tr("%@ frames lost", "\(stream.lostFrames)") : "")
                        )
                    }
                    NavigationLink("Recorded signals") {
                        RecordedSignalsView(activityId: activityId, raw: raw)
                    }
                }
                Text("Not a medical recording.").font(.footnote)
            }
        }
        .task(id: activityId) { await load() }
    }

    private func load() async {
        let store = AppModel.shared.store
        let granted = AppModel.shared.consents.granted
        let id = activityId
        let loaded = await Task.detached(priority: .userInitiated) { () -> (SynapseSummaryDto, BandNumbers?)? in
            guard let band = BandSummaryKt.bandSummaryOf(store: store, activityId: id, granted: granted) else {
                return nil
            }
            let recordingMs = store.readLocalSummary(activityId: id).map { $0.elapsedMs - $0.pausedMs } ?? 0
            return (band, BandSummaryKt.bandNumbersOf(summary: band, recordingMs: recordingMs))
        }.value
        summary = loaded?.0
        numbers = loaded?.1
    }
}

func streamTitle(_ wireName: String) -> String {
    switch wireName {
    case "ecg": return "ECG"
    case "ppg": return "PPG"
    case "ppg_green": return tr("Green PPG")
    case "acc": return tr("Acceleration")
    case "gyro": return tr("Rotation")
    case "mag": return tr("Magnetic field")
    default: return tr("Power")
    }
}
