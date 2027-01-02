import CoreBluetooth
import Foundation
@preconcurrency import Shared

enum SensorState: Sendable { case off, searching, connecting, streaming, lost }

/// What the screens show of the sensor.
struct SensorStatus: Sendable {
    var state: SensorState = .off
    var bpm: Int32?
    var batteryPercent: Int?
    var charging: Bool?
    var temperatureCelsius: Double?
    /// What the last feature frame of a band said is wrong with the band itself.
    var problems: [SynapseProblem] = []
    /// The band gives its heart rate only: it is not paired, or one of the two has forgotten the other.
    var pairingFailed = false
}

/// A screen that shows the sensor. The connection of a preview lives as long as one of them is there.
enum SensorViewer: Sendable {
    case record, sensors
    /// The live signals of a band: the raw streams are asked for.
    case signals
}

/// A sensor seen by a search.
struct FoundSensor: Sendable, Identifiable {
    let id: UUID
    let name: String?
    let isBand: Bool
    let rssi: Int
}

/// The one sensor the person chose, over BLE: a heart-rate strap or a SYNAPSE band. The same flow as Android's
/// `BleSensor`:
///
/// - the standard heart rate (`0x180D`) feeds the recording, whatever the device (ADR-0014, ADR-0020);
/// - a band's feature, status and raw notifications go to a shared `SynapseRecorder`, which writes the sidecars of
///   the activity under the person's consents (masking before the disk, ADR-0030);
/// - what a band adds needs an encrypted link (contract 2.6): nothing of the band is touched without a consent for
///   it, so whoever wants only the heart rate is never asked to pair. iOS pairs by itself at the first such access.
///
/// It connects to the chosen peripheral and to no other. A connection that drops is asked for again at once: a
/// pending `connect` of CoreBluetooth never times out, and it wakes an app that is suspended, which a timer would not.
///
/// All state lives on `queue`; the callbacks to the app are delivered on the main queue.
final class BleSensor: NSObject, @unchecked Sendable, SensorAdapter, CBCentralManagerDelegate, CBPeripheralDelegate {
    // MARK: - SensorAdapter

    var isAvailable: Bool {
        SensorPrefs.chosen != nil && CBManager.authorization != .denied && CBManager.authorization != .restricted
    }
    var supportsRr: Bool { true }
    var recordRrIntervals: Bool {
        get { lock.withLock { _recordRr } }
        set { lock.withLock { _recordRr = newValue } }
    }
    var onSample: ((HeartRateSample) -> Void)?
    var onRrInterval: ((RrInterval) -> Void)?

    // MARK: - Callbacks, on the main queue. Set once, at launch or when a page opens.

    var onInvalid: (() -> Void)?
    var onDropped: ((DroppedInputReason) -> Void)?
    var onStatus: ((SensorStatus) -> Void)?
    var onFound: ((FoundSensor) -> Void)?
    /// What a band sends while its signals are watched, as (characteristic, bytes). Nothing of it is stored.
    var onLive: ((String, KotlinByteArray) -> Void)?

    var consents: SynapseConsents {
        get { lock.withLock { _consents } }
        set {
            let previous = lock.withLock { () -> SynapseConsents in
                let before = _consents
                _consents = newValue
                return before
            }
            queue.async { self.consentsChanged(from: previous, to: newValue) }
        }
    }

    private let lock = NSLock()
    private var _recordRr = false
    private var _consents = SynapseConsents.companion.NONE

    private let store: ActivityStore
    private let queue = DispatchQueue(label: "dev.averyn.sensor")
    /// The sidecars are appended here, one record at a time, so that disk I/O never holds up the BLE callbacks.
    private let writeQueue = DispatchQueue(label: "dev.averyn.sensor.write")

    // Below: `queue` only.
    private var central: CBCentralManager?
    private var peripheral: CBPeripheral?
    private var recorder: SynapseRecorder?
    private var sessionId: String?
    private var startUptimeNanos: UInt64 = 0
    private var viewers: Set<SensorViewer> = []
    private var previewing = false
    private var watching = false
    private var searching = false
    private var controlDone = false
    private var status = SensorStatus()

    private let hrService = CBUUID(string: "180D")
    private let hrMeasurement = CBUUID(string: "2A37")
    private let batteryService = CBUUID(string: "180F")
    private let batteryLevel = CBUUID(string: "2A19")
    private let deviceInformation = CBUUID(string: "180A")
    private let makerName = CBUUID(string: "2A29")
    private let modelNumber = CBUUID(string: "2A24")
    private let firmwareRevision = CBUUID(string: "2A26")
    private let hardwareRevision = CBUUID(string: "2A27")
    // The UUIDs of `contracts/gatt_v2.json` (`SynapseContract.kt` in `shared/sensors`).
    private let consumerService = CBUUID(string: "f9e08ffd-3d34-441f-97a6-1bf0958123f1")
    private let controlUUID = CBUUID(string: "bc560345-f1e9-4bbf-98a7-e545c88c02a1")
    private let researchService = CBUUID(string: "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c70")

    init(store: ActivityStore) {
        self.store = store
        super.init()
        // The system hands a restored connection back only to a manager created at launch with the same identifier.
        // Not for someone who never chose a sensor: creating it asks for the Bluetooth permission.
        if SensorPrefs.chosen != nil { queue.sync { ensureCentral() } }
    }

    private func ensureCentral() {
        guard central == nil else { return }
        central = CBCentralManager(
            delegate: self, queue: queue, options: [CBCentralManagerOptionRestoreIdentifierKey: "dev.averyn.app.sensor"]
        )
    }

    // MARK: - Recording

    func start(sessionId: String) async throws {
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            queue.async {
                self.begin(sessionId)
                continuation.resume()
            }
        }
    }

    func stop() async throws {
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            queue.async {
                self.close()
                self.recorder = nil
                self.sessionId = nil
                self.refreshPreview()
                continuation.resume()
            }
        }
    }

    private func begin(_ id: String) {
        guard !id.isEmpty, sessionId != id else { return }
        previewing = false
        watching = false
        sessionId = id
        // The clock of the sidecar counts from the start of the recording, also after a restart of the process in the
        // middle of it: the file is appended to, and its time must not jump back to zero.
        let sinceStartMs = store.metadataOf(activityId: id).map { nowTimeMs() - $0.startedAtMs } ?? 0
        startUptimeNanos = clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW) &- UInt64(max(sinceStartMs, 0)) &* 1_000_000
        let dropped: (DroppedInputReason) -> Void = { [weak self] reason in
            nonisolated(unsafe) let reason = reason
            DispatchQueue.main.async { self?.onDropped?(reason) }
        }
        recorder = SynapseRecorder(
            features: store.synapseSink(activityId: id, kind: .features, onDropped: dropped),
            raw: store.synapseSink(activityId: id, kind: .raw, onDropped: dropped),
            consents: consents
        )
        attach()
    }

    /// Goes on with the connection that is already there (a preview, or one iOS has just handed back): a cancel
    /// followed at once by a connect can lose it.
    private func attach() {
        if let current = peripheral, current.identifier == SensorPrefs.chosen?.identifier,
           current.state == .connected, central?.state == .poweredOn {
            current.delegate = self
            discover(current) // subscribes what a recording asks for
        } else {
            connect()
        }
    }

    // MARK: - What the screens show

    /// Connects to the chosen sensor while [viewer] is on the screen, storing nothing. During a recording the
    /// connection is the recording's.
    func show(_ viewer: SensorViewer) {
        queue.async {
            self.viewers.insert(viewer)
            self.refreshPreview()
        }
    }

    func hide(_ viewer: SensorViewer) {
        queue.async {
            self.viewers.remove(viewer)
            self.refreshPreview()
        }
    }

    /// Drops the connection of the preview and asks for it again.
    func retry() {
        queue.async {
            guard self.sessionId == nil else { return }
            self.close()
            self.refreshPreview()
        }
    }

    private func refreshPreview() {
        guard sessionId == nil else { return }
        guard !viewers.isEmpty else { return close() }
        let signals = viewers.contains(.signals)
        // Already there: from one screen to another nothing is dropped.
        if previewing, watching == signals, let state = peripheral?.state,
           state == .connected || state == .connecting { return }
        close()
        previewing = true
        watching = signals
        connect()
    }

    /// Every strap and band in range, to `onFound`, until `stopSearch`.
    func startSearch() {
        queue.async {
            self.searching = true
            self.ensureCentral()
            self.scan()
        }
    }

    func stopSearch() {
        queue.async {
            self.searching = false
            self.central?.stopScan()
        }
    }

    // MARK: - Connection (queue)

    private var active: Bool { sessionId != nil || previewing }

    private func scan() {
        guard let central, central.state == .poweredOn else { return }
        central.scanForPeripherals(
            withServices: [hrService, consumerService], options: [CBCentralManagerScanOptionAllowDuplicatesKey: false]
        )
    }

    private func connect() {
        guard active, let chosen = SensorPrefs.chosen else { return }
        ensureCentral()
        guard let central, central.state == .poweredOn else { return }
        guard let target = central.retrievePeripherals(withIdentifiers: [chosen.identifier]).first else {
            report { $0 = SensorStatus(state: .searching) }
            scan() // unknown to the system (Bluetooth was reset): look for that identifier only
            return
        }
        peripheral = target
        target.delegate = self
        report { $0.state = $0.state == .lost ? .lost : .connecting }
        if target.state == .connected {
            discover(target)
        } else {
            central.connect(target, options: nil)
        }
    }

    private func close() {
        previewing = false
        watching = false
        if let current = peripheral {
            current.delegate = nil
            central?.cancelPeripheralConnection(current)
        }
        peripheral = nil
        report { $0 = SensorStatus() }
    }

    private func report(_ change: (inout SensorStatus) -> Void) {
        change(&status)
        let now = status
        DispatchQueue.main.async { self.onStatus?(now) }
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        guard central.state == .poweredOn else {
            if active { report { $0 = SensorStatus(state: .lost) } }
            return
        }
        if searching { scan() }
        if active { connect() }
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any], rssi RSSI: NSNumber) {
        let services = advertisementData[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []
        if searching {
            let found = FoundSensor(
                id: peripheral.identifier,
                name: advertisementData[CBAdvertisementDataLocalNameKey] as? String ?? peripheral.name,
                isBand: services.contains(consumerService),
                rssi: RSSI.intValue
            )
            DispatchQueue.main.async { self.onFound?(found) }
        } else if active, peripheral.identifier == SensorPrefs.chosen?.identifier {
            central.stopScan()
            self.peripheral = peripheral
            peripheral.delegate = self
            central.connect(peripheral, options: nil)
        }
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        discover(peripheral)
    }

    private func discover(_ peripheral: CBPeripheral) {
        controlDone = false
        peripheral.discoverServices([hrService, batteryService, deviceInformation, consumerService, researchService])
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        lost(error)
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral,
                        error: Error?) {
        lost(error)
    }

    private func lost(_ error: Error?) {
        guard active else { return }
        // The band was reset and iOS still holds its old key: only "Forget this device" in the settings helps.
        let forgotten = (error as? CBError)?.code == .peerRemovedPairingInformation
        report { $0 = SensorStatus(state: .lost, pairingFailed: forgotten) }
        // Not at once: a refusal would turn into a loop. The app is awake for a few seconds after the event.
        queue.asyncAfter(deadline: .now() + 2) { [weak self] in self?.connect() }
    }

    /// State restoration: the system relaunched the app and hands back the sensor it kept connected.
    func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        guard let restored = (dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral])?.first else {
            return
        }
        peripheral = restored
        restored.delegate = self
    }

    // MARK: - CBPeripheralDelegate (queue)

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        for service in peripheral.services ?? [] { peripheral.discoverCharacteristics(nil, for: service) }
    }

    /// A preview without the signals screen still reads what is wrong with the band; no raw stream is asked.
    private var granted: SynapseConsents {
        let all = consents
        guard sessionId == nil, !watching else { return all }
        return SynapseConsents(
            rrRecording: all.rrRecording, hrvAnalysis: all.hrvAnalysis, signalQuality: all.signalQuality,
            stressMonitoring: all.stressMonitoring, rawSignals: false
        )
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService,
                    error: Error?) {
        let wanted = Set(SynapseSensorPlanKt.synapseNotifyPlan(consents: granted).map { CBUUID(string: $0) })
        for characteristic in service.characteristics ?? [] {
            switch characteristic.uuid {
            case hrMeasurement:
                peripheral.setNotifyValue(true, for: characteristic)
                report { $0.state = .streaming }
            case batteryLevel, makerName, modelNumber, firmwareRevision, hardwareRevision:
                peripheral.readValue(for: characteristic)
            case let uuid where wanted.contains(uuid):
                peripheral.setNotifyValue(true, for: characteristic)
            default:
                break
            }
        }
    }

    private var bandCharacteristics: [CBCharacteristic] {
        (peripheral?.services ?? [])
            .filter { $0.uuid == consumerService || $0.uuid == researchService }
            .flatMap { $0.characteristics ?? [] }
    }

    private var controlPoint: CBCharacteristic? { bandCharacteristics.first { $0.uuid == controlUUID } }

    private func setNotify(_ uuids: [String], _ enabled: Bool) {
        let wanted = Set(uuids.map { CBUUID(string: $0) })
        for characteristic in bandCharacteristics where wanted.contains(characteristic.uuid) {
            peripheral?.setNotifyValue(enabled, for: characteristic)
        }
    }

    private func write(_ bytes: KotlinByteArray) {
        guard let peripheral, let controlPoint else { return }
        var data = Data(count: Int(bytes.size))
        for index in 0 ..< Int(bytes.size) { data[index] = UInt8(bitPattern: bytes.get(index: Int32(index))) }
        peripheral.writeValue(data, for: controlPoint, type: .withResponse)
    }

    /// The first subscription of the band that succeeds says the link is encrypted: then the band gets its clock and
    /// its raw streams are started or stopped to match the consent (a new connection starts them running).
    func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic,
                    error: Error?) {
        guard characteristic.uuid != hrMeasurement else { return }
        if error != nil {
            report { $0.pairingFailed = true }
            return
        }
        guard characteristic.isNotifying else { return }
        report { $0.pairingFailed = false }
        guard !controlDone else { return }
        controlDone = true
        write(SynapseControl.shared.setTime(epochMillis: nowTimeMs()))
        write(granted.rawSignals ? SynapseControl.shared.start() : SynapseControl.shared.stop())
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        // A band with no clock would look like a good one: tried again at the next connection.
        if let error { print("the band refused a control write: \((error as NSError).code)") }
    }

    /// `signal_quality` turns the feature and status notifications on or off on the running connection, and
    /// `raw_signals` starts or stops the band's raw streams.
    private func consentsChanged(from previous: SynapseConsents, to now: SynapseConsents) {
        recorder?.consents = now
        guard peripheral?.state == .connected, controlPoint != nil else { return }
        if previous.signalQuality != now.signalQuality {
            setNotify(SynapseSensorPlanKt.synapseFeatureCharacteristics, now.signalQuality)
        }
        let raw = SynapseSensorPlanKt.synapseNotifyPlan(
            consents: SynapseConsents(
                rrRecording: false, hrvAnalysis: false, signalQuality: false, stressMonitoring: false, rawSignals: true
            )
        )
        if previous.rawSignals, !now.rawSignals {
            write(SynapseControl.shared.stop())
            setNotify(raw, false)
        }
        if !previous.rawSignals, now.rawSignals, sessionId != nil || watching {
            setNotify(raw, true)
            if controlDone { write(SynapseControl.shared.start()) }
        }
    }

    // MARK: - What arrives

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic,
                    error: Error?) {
        guard error == nil, let data = characteristic.value, !data.isEmpty else { return }
        switch characteristic.uuid {
        case batteryLevel:
            let percent = Int(data[data.startIndex])
            report { $0.batteryPercent = percent <= 100 ? percent : nil }
        case makerName: SensorPrefs.maker = text(data)
        case modelNumber: SensorPrefs.model = text(data)
        case firmwareRevision: SensorPrefs.firmware = text(data)
        case hardwareRevision:
            if let sessionId, text(data) == ActivityStoreKt.SIMULATED_HARDWARE_REVISION {
                store.markSimulated(activityId: sessionId)
            }
        default:
            let bytes = KotlinByteArray(size: Int32(data.count))
            for (index, byte) in data.enumerated() { bytes.set(index: Int32(index), value: Int8(bitPattern: byte)) }
            if characteristic.uuid == hrMeasurement {
                heartRate(bytes)
            } else {
                band(characteristic.uuid.uuidString.lowercased(), bytes)
            }
        }
    }

    /// Longer than any name a sensor gives; what it sends ends up in a file, so it is cut.
    private func text(_ data: Data) -> String? {
        let value = String(decoding: data, as: UTF8.self)
            .trimmingCharacters(in: .whitespacesAndNewlines.union(.controlCharacters))
        return value.isEmpty ? nil : String(value.prefix(40))
    }

    private func band(_ uuid: String, _ bytes: KotlinByteArray) {
        if let result = SynapseFeatureFrameKt.parseSynapseFeatureFrame(data: bytes) as? SynapseFrameResult.Frame,
           uuid == "23443aaf-382c-4475-baf8-ea3c59ba1a82" {
            let frame = result.frame
            report {
                $0.problems = Array(frame.problems())
                $0.charging = frame.charging?.boolValue
                $0.temperatureCelsius = frame.temperatureCelsius?.doubleValue
            }
        }
        // Kotlin values handed over once, not touched here again.
        nonisolated(unsafe) let frame = bytes
        guard let recorder else {
            DispatchQueue.main.async { self.onLive?(uuid, frame) }
            return
        }
        let sinceStart = Int64(clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW) &- startUptimeNanos)
        nonisolated(unsafe) let target = recorder
        writeQueue.async { _ = target.onNotify(characteristicUuid: uuid, data: frame, receivedNanos: sinceStart) }
    }

    private func heartRate(_ bytes: KotlinByteArray) {
        let parsed = HeartRateFrameParserKt.parseHeartRateFrames(
            data: bytes, offset: 0, elapsedRealtimeMs: nowElapsedRealtimeMs(), timeMs: nowTimeMs()
        )
        nonisolated(unsafe) let results = (parsed.first as? [Any]) ?? []
        let recording = sessionId != nil
        let rr = recordRrIntervals
        if let complete = results.compactMap({ $0 as? ParseResult.Complete }).last, let bpm = complete.heartRate?.bpm {
            report { $0.bpm = bpm }
        }
        guard recording else { return }
        DispatchQueue.main.async {
            for case is ParseResult.Invalid in results { self.onInvalid?() }
            for case let complete as ParseResult.Complete in results {
                if let sample = complete.heartRate { self.onSample?(sample) }
                if rr { for interval in complete.rrIntervals { self.onRrInterval?(interval) } }
            }
        }
    }
}
