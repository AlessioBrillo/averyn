@preconcurrency import Shared
import SwiftUI

/// The splits, the two curves and the zones of an analysis (TDD-0009, TDD-0012).
struct AnalysisView: View {
    let analysis: ActivityAnalysis
    let format: UnitFormat

    var body: some View { analysisView(analysis) }

    /// The splits and the two curves of the analysis (TDD-0009): the numbers, not a map.
    private func analysisView(_ analysis: ActivityAnalysis) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            if !analysis.splits.isEmpty {
                Text("Splits")
                ForEach(analysis.splits, id: \.index) { split in
                    Text(splitLine(split))
                }
            }
            if let elevation = analysis.elevation {
                Text(
                    tr(
                        "Elevation: %@ / -%@",
                        format.elevation(meters: elevation.gainM, signed: true),
                        format.elevation(meters: elevation.lossM, signed: false)
                    )
                )
            }
            elevationChart(analysis.series)
            heartRateChart(analysis.series)
            if analysis.series.heartRate.bpm.count > 1 {
                zonesView(analysis.heartRateZones)
            }
        }
    }

    /// One split: its distance, its moving time, its heart rate when there is one.
    private func splitLine(_ split: AnalysisSplit) -> String {
        let distance = format.distance(meters: split.endDistanceM - split.startDistanceM)
        var line = "#\(split.index) \(distance) — \(formatDuration(split.movingMs))"
        if let bpm = split.avgHrBpm {
            line += " — \(bpm.intValue) bpm"
        }
        if split.partial {
            line += " (" + tr("partial") + ")"
        }
        return line
    }

    /// The time in each heart-rate zone (`hr-zones-v1`, TDD-0012), or the reason there is none: the zones are cut
    /// from the maximum heart rate of the profile.
    @ViewBuilder
    private func zonesView(_ zones: HeartRateZones?) -> some View {
        if let zones {
            Text(tr("Time in each zone (maximum %@ bpm)", "\(zones.maxHrBpm)"))
            // The zones are always the five of `hr-zones-v1`, in order: the position is the number of the zone.
            ForEach(Array(zones.zones.enumerated()), id: \.offset) { index, zone in
                let range = zone.toBpm.map { "\(zone.fromBpm)–\($0.intValue)" } ?? "\(zone.fromBpm)+"
                Text("Z\(index + 1) \(range) bpm — \(formatDuration(zone.timeMs))")
            }
        } else {
            Text("Set your maximum heart rate in the account to see the time in each zone.")
        }
    }

    /// The profile of the altitude of the activity.
    @ViewBuilder
    private func elevationChart(_ series: AnalysisSeries) -> some View {
        // A nullable number crosses the Kotlin boundary as an NSNumber.
        let elevations = series.elevationM.compactMap { ($0 as? NSNumber)?.doubleValue }
        if elevations.count > 1 {
            Text(
                tr(
                    "Elevation profile (%@–%@)",
                    format.elevation(meters: elevations.min() ?? 0, signed: false),
                    format.elevation(meters: elevations.max() ?? 0, signed: false)
                )
            )
            seriesChart(elevations.map { Float($0) }, segments: series.segment.map { $0.int32Value })
        }
    }

    /// The curve of the heart rate of the activity.
    @ViewBuilder
    private func heartRateChart(_ series: AnalysisSeries) -> some View {
        let bpm = series.heartRate.bpm.map { $0.intValue }
        if bpm.count > 1 {
            Text(tr("Heart rate (%@–%@ bpm)", "\(bpm.min() ?? 0)", "\(bpm.max() ?? 0)"))
            seriesChart(bpm.map { Float($0) }, segments: series.heartRate.segment.map { $0.int32Value })
        }
    }

    /// One curve of the analysis: the points of a series, with the pauses as breaks.
    private func seriesChart(_ values: [Float], segments: [Int32]) -> some View {
        Canvas { context, size in
            guard values.count > 1 else { return }
            let minValue = values.min() ?? 0
            let maxValue = values.max() ?? 1
            let span = maxValue - minValue == 0 ? 1 : maxValue - minValue
            let stepX = size.width / CGFloat(values.count - 1)
            var path = Path()
            var started = false
            for (index, value) in values.enumerated() {
                let segment = index < segments.count ? segments[index] : (segments.last ?? 0)
                let previous = index > 0 && index - 1 < segments.count ? segments[index - 1] : segment
                let x = CGFloat(index) * stepX
                let y = size.height - CGFloat((value - minValue) / span) * size.height
                if !started || segment != previous {
                    path.move(to: CGPoint(x: x, y: y))
                    started = true
                } else {
                    path.addLine(to: CGPoint(x: x, y: y))
                }
            }
            context.stroke(path, with: .color(.green), lineWidth: 2)
        }
        .frame(height: 80)
    }
}
