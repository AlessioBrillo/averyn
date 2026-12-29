@preconcurrency import Shared
import SwiftUI

/// What the adapter reports, for the screens. It lives as long as the app.
@MainActor
final class SensorModel: ObservableObject {
    static let shared = SensorModel()

    @Published var status = SensorStatus()
    @Published var found: [FoundSensor] = []

    private init() {
        let sensor = AppModel.shared.sensor
        sensor.onStatus = { [weak self] status in
            MainActor.assumeIsolated { self?.status = status }
        }
        sensor.onFound = { [weak self] found in
            MainActor.assumeIsolated { self?.add(found) }
        }
    }

    /// The nearest first, one row per device; a name heard once stays.
    private func add(_ sensor: FoundSensor) {
        let known = found.first { $0.id == sensor.id }
        let merged = FoundSensor(
            id: sensor.id, name: sensor.name ?? known?.name, isBand: sensor.isBand || known?.isBand == true,
            rssi: sensor.rssi
        )
        found = (found.filter { $0.id != sensor.id } + [merged]).sorted { $0.rssi > $1.rssi }
    }
}

/// Sensors: the person picks the strap or the band, sees its heart rate, and only then records with it. The app
/// connects to the sensor picked here and to no other, so the strap of a stranger is never recorded.
struct SensorsScreen: View {
    @ObservedObject var viewModel: RecorderViewModel
    @State private var chosen = SensorPrefs.chosen

    private var recording: Bool {
        let state = viewModel.snapshot.state
        return state != .idle && !state.isTerminal
    }

    var body: some View {
        NavigationStack {
            List {
                if recording {
                    Text("A recording is running: the sensor can be changed when it ends.")
                } else if let chosen {
                    ChosenSensorView(sensor: chosen) {
                        SensorPrefs.chosen = nil
                        self.chosen = nil
                    }
                } else {
                    SensorSearch { found in
                        SensorPrefs.chosen = ChosenSensor(identifier: found.id, name: found.name, isBand: found.isBand)
                        chosen = SensorPrefs.chosen
                    }
                }
                NavigationLink("Health data from sensors") { ConsentsView() }
            }
            .navigationTitle("Sensors")
        }
    }
}

private struct SensorSearch: View {
    let pick: (FoundSensor) -> Void
    @ObservedObject private var model = SensorModel.shared

    var body: some View {
        Section {
            Text(model.found.isEmpty ? "Searching for sensors… Wear the strap or switch the band on." : "Pick your sensor.")
            ForEach(model.found) { found in
                Button {
                    pick(found)
                } label: {
                    VStack(alignment: .leading) {
                        Text(sensorName(found.name))
                        Text(signal(found.rssi)).font(.footnote)
                    }
                }
            }
        }
        .onAppear {
            model.found = []
            AppModel.shared.sensor.startSearch()
        }
        .onDisappear { AppModel.shared.sensor.stopSearch() }
    }

    /// Near, in the room or far: a number in dBm says nothing to who looks for their own strap.
    private func signal(_ rssi: Int) -> String {
        rssi >= -60 ? tr("Near") : rssi >= -80 ? tr("In the room") : tr("Far")
    }
}

private struct ChosenSensorView: View {
    let sensor: ChosenSensor
    let forget: () -> Void

    @ObservedObject private var model = SensorModel.shared
    @State private var rawOnMobile = SensorPrefs.rawOnMobile

    var body: some View {
        let status = model.status
        Section {
            Text(sensorName(sensor.name)).font(.title2)
            Text(state(status))
            if let bpm = status.bpm { Text("\(bpm) bpm").font(.largeTitle.monospacedDigit()) }
            if let battery = status.batteryPercent { Text(tr("Battery %@", "\(battery)%")) }
            if status.charging == true { Text("Charging") }
            if let celsius = status.temperatureCelsius { Text(tr("Temperature %@ °C", String(format: "%.1f", celsius))) }
            ForEach(status.problems, id: \.self) { problem in
                Text(text(problem)).foregroundStyle(.red)
            }
            if status.pairingFailed {
                Text(
                    "The band gives its heart rate only: the pairing failed. If the band was reset, forget it in the iPhone's Bluetooth settings, then try again."
                )
            }
            if status.state == .lost || status.pairingFailed {
                Button("Try again") { AppModel.shared.sensor.startPreview(signals: false) }
            }
            if sensor.isBand {
                NavigationLink("Live signals") { LiveSignalsView() }
                Toggle("Upload its raw signals on mobile data too (large)", isOn: $rawOnMobile)
                    .onChange(of: rawOnMobile) { _, on in SensorPrefs.rawOnMobile = on }
            }
            Button("Forget this sensor", role: .destructive) {
                AppModel.shared.sensor.stopPreview()
                forget()
            }
        }
        // Connected while this page is on the screen, and no longer: a connection drains the sensor's battery.
        .onAppear { AppModel.shared.sensor.startPreview(signals: false) }
        .onDisappear { AppModel.shared.sensor.stopPreview() }
    }

    private func state(_ status: SensorStatus) -> String {
        switch status.state {
        case .off, .searching: return tr("Searching…")
        case .connecting: return tr("Connecting…")
        case .streaming: return tr("Connected")
        case .lost: return tr("Not reachable")
        }
    }

    private func text(_ problem: SynapseProblem) -> String {
        switch problem {
        case .leadOff: return tr("An electrode is not touching the skin.")
        case .ecgSignalAbsent: return tr("The ECG input is not moving: check the electrodes.")
        case .ecgMissing: return tr("The band has no ECG sensor working.")
        case .ppgMissing: return tr("The band has no optical sensor working.")
        case .imuMissing: return tr("The band has no motion sensor working.")
        default: return problem.name
        }
    }
}
