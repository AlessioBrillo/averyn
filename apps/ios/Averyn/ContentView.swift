@preconcurrency import Shared
import SwiftUI

struct ContentView: View {
    @StateObject private var viewModel = RecorderViewModel()

    var body: some View {
        TabView {
            RecordScreen(viewModel: viewModel)
                .tabItem { Label("Record", systemImage: "record.circle") }
            HistoryScreen(viewModel: viewModel)
                .tabItem { Label("History", systemImage: "list.bullet") }
            SensorsScreen(viewModel: viewModel)
                .tabItem { Label("Sensors", systemImage: "sensor.tag.radiowaves.forward") }
            SettingsScreen(viewModel: viewModel)
                .tabItem { Label("Settings", systemImage: "gearshape") }
        }
        // The activity that has just ended opens by itself.
        .sheet(item: $viewModel.finished) { finished in
            NavigationStack {
                SummaryView(viewModel: viewModel, activityId: finished.id)
                    .toolbar { Button("Done") { viewModel.finished = nil } }
            }
        }
        .task {
            await viewModel.loadProfile()
            await viewModel.reloadDeviceActivities()
        }
        .alert(
            "Interrupted activity found",
            isPresented: .constant(viewModel.pendingRecovery != nil),
            presenting: viewModel.pendingRecovery
        ) { _ in
            Button("Resume") { viewModel.resolveRecoveryResume() }
            Button("Finish now", role: .destructive) { viewModel.resolveRecoveryFinish() }
        } message: { metadata in
            Text(tr("A %@ activity was interrupted. Resume it or finish it now?", sportName(metadata.sport)))
        }
    }
}
