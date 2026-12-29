@preconcurrency import Shared
import SwiftUI

/// One finished activity, read from its file on the phone: it works with no account and no network (TDD-0015 U4).
struct SummaryView: View {
    @ObservedObject var viewModel: RecorderViewModel
    let activityId: String

    @State private var summary: FinishedSummary?
    @State private var loading = true

    private var format: UnitFormat { UnitFormat(units: viewModel.units) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if let summary {
                    content(summary)
                } else if loading {
                    ProgressView()
                } else {
                    Text("This activity could not be read. Its files are still on the phone and can be exported.")
                }
                actions
            }
            .padding()
        }
        .navigationTitle("Summary")
        .task(id: activityId) { await load() }
    }

    private func load() async {
        let store = viewModel.store
        let repository = AppModel.shared.history()
        let zones = (try? await repository.privacyZones()) ?? PrivacyZones(zones: [])
        let maxHr = viewModel.profile?.maxHrBpm
        let id = activityId
        // Reads the whole file: not on the main thread.
        summary = await Task.detached(priority: .userInitiated) {
            FinishedSummaryKt.finishedSummaryOf(store: store, activityId: id, zones: zones, syncState: nil, maxHrBpm: maxHr)
        }.value
        loading = false
    }

    @ViewBuilder
    private func content(_ summary: FinishedSummary) -> some View {
        Text("\(sportName(summary.sport)) · \(formatDate(summary.startedAtMs))").font(.headline)
        if viewModel.store.isSimulated(activityId: activityId) {
            Text("Simulated data from a test board: these numbers are not measurements.").foregroundStyle(.red)
        }
        HStack {
            if summary.sport.usesLocation {
                BigNumber(label: tr("Distance"), value: format.distance(meters: summary.distanceM))
                BigNumber(label: tr("Moving time"), value: formatDuration(summary.movingMs))
            } else {
                BigNumber(label: tr("Time"), value: formatDuration(summary.elapsedMs))
            }
        }
        HStack {
            if summary.sport.usesLocation, let pace = summary.paceSecPerKm?.doubleValue {
                BigNumber(label: tr("Pace"), value: format.pace(secondsPerKm: pace))
            }
            if let bpm = summary.avgHrBpm {
                BigNumber(label: tr("Average heart rate"), value: "\(bpm.intValue) bpm")
            }
        }
        if summary.sport.usesLocation {
            Text(tr("Total time %@ · GPS quality %@", formatDuration(summary.elapsedMs), qualityName(summary.qualityGrade)))
        }
        if summary.samplesLost > 0 {
            Text(tr("%@ stored records could not be used.", "\(summary.samplesLost)"))
        }
        if let route = summary.route {
            ActivityMapSection(track: route, styleURL: AppModel.shared.auth.mapStyleURL)
        }
        if summary.routeHidden {
            Text("Part of the route is hidden by a privacy zone.")
        }
        AnalysisView(analysis: summary.analysis, format: format)
        BandSummaryView(activityId: activityId)
    }

    @ViewBuilder
    private var actions: some View {
        if let files = viewModel.preparedExports[activityId] {
            HStack {
                ShareLink(item: files.gpx) { Text("GPX") }
                ShareLink(item: files.diagnostics) { Text("Diagnostics") }
                ShareLink(item: files.raw) { Text("Raw file") }
            }
        } else {
            Button("Export") { viewModel.prepareExport(activityId: activityId) }
        }
        if summary != nil && HealthKitExporter.isAvailable {
            Button("Save to Health") { Task { await viewModel.saveToHealth(activityId: activityId) } }
            if let message = viewModel.healthMessage { Text(message) }
        }
    }
}

/// A number large enough to be read while moving, with what it is underneath.
struct BigNumber: View {
    let label: String
    let value: String

    var body: some View {
        VStack {
            Text(value)
                .font(.system(.largeTitle, design: .rounded).monospacedDigit())
                .minimumScaleFactor(0.5)
                .lineLimit(1)
            Text(label).font(.footnote).foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }
}
