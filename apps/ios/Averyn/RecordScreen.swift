@preconcurrency import Shared
import SwiftUI

/// Start, the live numbers, pause and stop.
struct RecordScreen: View {
    @ObservedObject var viewModel: RecorderViewModel
    @State private var confirmingStop = false

    private var format: UnitFormat { UnitFormat(units: viewModel.units) }

    var body: some View {
        ScrollView {
            VStack(spacing: 24) {
                if let notice = viewModel.notice { Text(notice) }
                if let warning = viewModel.recoveryWarning { Text(warning) }
                switch viewModel.snapshot.state {
                case .recording, .paused:
                    // Read again every second, so that the heart rate ages and indoor time runs with no new fix.
                    TimelineView(.periodic(from: .now, by: 1)) { _ in live(viewModel.recorder.snapshot()) }
                default:
                    EmptyView()
                }
                controls
            }
            .padding()
        }
        .confirmationDialog("Stop this activity?", isPresented: $confirmingStop, titleVisibility: .visible) {
            Button("Stop", role: .destructive) { viewModel.stop() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("It will be saved and cannot be continued.")
        }
    }

    private var indoor: Bool { viewModel.recorder.currentMetadata()?.sport.usesLocation == false }

    @ViewBuilder
    private func live(_ snapshot: LiveSnapshot) -> some View {
        VStack(spacing: 20) {
            if snapshot.state == .paused {
                Text("Paused").font(.title2)
            }
            if indoor {
                BigNumber(label: tr("Time"), value: formatDuration(snapshot.metrics.elapsedMs - snapshot.metrics.pausedMs))
            } else {
                BigNumber(label: tr("Distance"), value: format.distance(meters: snapshot.metrics.distanceM))
            HStack {
                BigNumber(label: tr("Moving time"), value: formatDuration(snapshot.metrics.movingMs))
                BigNumber(
                    label: tr("Pace"),
                    value: snapshot.metrics.paceSecPerKm.map { format.pace(secondsPerKm: $0.doubleValue) } ?? "—"
                )
            }
            }
            BigNumber(label: tr("Heart rate"), value: freshBpm(snapshot).map { "\($0) bpm" } ?? "—")
            if !indoor {
                Text(tr("GPS quality %@", qualityName(snapshot.quality.grade.name)))
                    .font(.footnote)
            }
        }
    }

    /// A heart rate older than ten seconds is not the one of now.
    private func freshBpm(_ snapshot: LiveSnapshot) -> Int32? {
        guard let sample = snapshot.heartRate, sample.bpm > 0,
              nowElapsedRealtimeMs() - sample.elapsedRealtimeMs < 10_000 else { return nil }
        return sample.bpm
    }

    @ViewBuilder
    private var controls: some View {
        switch viewModel.snapshot.state {
        case .idle, .failed, .completed:
            VStack(spacing: 12) {
                ForEach([Sport.run, .ride, .walk, .hike], id: \.self) { sport in
                    bigButton(sportName(sport)) { viewModel.start(sport: sport) }
                }
                // Indoors there is nothing to measure without a sensor.
                bigButton(sportName(.indoor)) { viewModel.start(sport: .indoor) }
                    .disabled(SensorPrefs.chosen == nil)
                if let chosen = SensorPrefs.chosen {
                    Text(tr("The activity will use %@.", sensorName(chosen.name)))
                } else {
                    Text("No sensor chosen. Pick one in Sensors for the heart rate and indoor activities.")
                }
            }
        case .preparing:
            VStack(spacing: 12) {
                Text("Waiting for GPS…").font(.title2)
                // A notice, never a reason to give up: a late fix still starts the activity.
                TimelineView(.periodic(from: .now, by: 10)) { _ in
                    if PreparingNoticeKt.preparingTooLong(
                        nowMs: nowTimeMs(),
                        startedMs: viewModel.recorder.currentMetadata()?.startedAtMs ?? 0,
                        thresholdMs: PreparingNoticeKt.PREPARING_NOTICE_MS
                    ) {
                        Text("Still no GPS fix. Move to open sky, or cancel and start again.")
                    }
                }
                bigButton(tr("Cancel")) { viewModel.cancel() }
            }
        case .recording:
            HStack {
                bigButton(tr("Pause")) { viewModel.pause() }
                bigButton(tr("Stop")) { confirmingStop = true }
            }
        case .paused:
            HStack {
                bigButton(tr("Resume")) { viewModel.resume() }
                bigButton(tr("Stop")) { confirmingStop = true }
            }
        case .stopping:
            Text("Finishing…")
        default:
            EmptyView()
        }
    }

    private func bigButton(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).font(.title2).frame(maxWidth: .infinity, minHeight: 56)
        }
        .buttonStyle(.borderedProminent)
    }
}
