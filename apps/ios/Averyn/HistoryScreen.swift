@preconcurrency import Shared
import SwiftUI

/// The activities on this phone, newest first, and, with a server, those of the account (TDD-0011).
struct HistoryScreen: View {
    @ObservedObject var viewModel: RecorderViewModel
    @ObservedObject private var auth = AppModel.shared.auth
    @State private var deleting: DeviceActivityItem?

    private var format: UnitFormat { UnitFormat(units: viewModel.units) }

    var body: some View {
        NavigationStack {
            List {
                Section("On this device") {
                    if viewModel.deviceActivities.isEmpty {
                        Text("No activity yet.")
                    }
                    ForEach(viewModel.deviceActivities.sorted { $0.startedAtMs > $1.startedAtMs }, id: \.activityId) { item in
                        NavigationLink {
                            SummaryView(viewModel: viewModel, activityId: item.activityId)
                        } label: {
                            row(item)
                        }
                        .swipeActions { Button("Delete") { deleting = item }.tint(.red) }
                    }
                }
                if !auth.serverURL.isEmpty { account }
            }
            .navigationTitle("History")
            .refreshable { await viewModel.refreshAccountHistory() }
            .task { await viewModel.refreshAccountHistory() }
            .confirmationDialog(
                "Delete this activity?",
                isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
                titleVisibility: .visible,
                presenting: deleting
            ) { item in
                Button("Delete", role: .destructive) { Task { await viewModel.deleteLocal(item) } }
            } message: { _ in
                Text("The files of this activity are removed from the phone. This cannot be undone.")
            }
        }
    }

    private func row(_ item: DeviceActivityItem) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("\(sportName(item.sport)) · \(formatDate(item.startedAtMs))")
            if let summary = item.summary {
                Text(
                    item.sport == Sport.indoor.name
                        ? formatDuration(summary.elapsedMs)
                        : "\(format.distance(meters: summary.distanceM)) · \(formatDuration(summary.elapsedMs))"
                )
            }
            if !auth.serverURL.isEmpty {
                Text(syncLabel(item.syncState)).font(.footnote)
            }
        }
    }

    private var account: some View {
        Section("Account") {
            if let warning = compatibilityText(auth.compatibility) { Text(warning) }
            if let snapshot = viewModel.historySnapshot {
                if snapshot.fromCache { Text("Offline copy — the server could not be reached.") }
                if snapshot.needsLogin { Text("Sign in to read the activities of the account.") }
            }
            ForEach(viewModel.historySnapshot?.items ?? [], id: \.clientActivityId) { item in
                Button {
                    Task { await viewModel.openDetail(item) }
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(historyTitle(item))
                        Text(historyNumbers(item, format))
                        historyBadgesView(item)
                    }
                }
                .buttonStyle(.plain)
            }
            if let detail = viewModel.activityDetail { detailView(detail) }
            if viewModel.historySnapshot?.nextCursor != nil {
                Button("Load more") { Task { await viewModel.loadMoreHistory() } }
            }
        }
    }

    /// The numbers and the analysis of one activity.
    private func detailView(_ detail: DetailSnapshot) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("Activity")
            if detail.deletedOnServer {
                Text("The server does not have this activity any more. The file on this device is untouched.")
            } else {
                if let summary = detail.summary {
                    Text("\(format.distance(meters: summary.distanceM)) — \(formatDuration(summary.elapsedMs))")
                    Text(tr("Moving %@ · Paused %@", formatDuration(summary.movingMs), formatDuration(summary.pausedMs)))
                    // A nullable number crosses the Kotlin boundary as an NSNumber.
                    if let pace = summary.paceSecPerKm?.doubleValue {
                        Text(tr("Pace %@", format.pace(secondsPerKm: pace)))
                    }
                    if summary.avgHrBpm > 0 {
                        Text(tr("HR %@/%@ bpm (%@)", "\(summary.avgHrBpm)", "\(summary.maxHrBpm)", "\(summary.hrSource)"))
                    }
                    Text(tr("Quality %@ · %@", "\(summary.qualityGrade)", "\(summary.metricsAlgorithmVersion)"))
                }
                // The track on a map (TDD-0012): from the copy of the server, so it is there offline too.
                if let track = detail.track {
                    ActivityMapSection(track: track, styleURL: AppModel.shared.auth.mapStyleURL)
                }
                switch detail.analysisState {
                case .ready:
                    if let analysis = detail.analysis {
                        AnalysisView(analysis: analysis, format: format)
                    }
                case .computing:
                    Text("The analysis is being computed…")
                case .notCached:
                    Text("The analysis is not on this device.")
                case .notSynced:
                    Text("The analysis comes with the upload of the activity.")
                default:
                    Text("There is no analysis for this activity.")
                }
            }
            if detail.fromCache {
                if let copiedAt = detail.cachedAtMs?.int64Value {
                    Text(tr("Offline copy of %@", formatDate(copiedAt)))
                } else {
                    Text("Offline copy")
                }
            }
        }
    }
}
