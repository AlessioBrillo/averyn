import Foundation
@preconcurrency import Shared
import UIKit

/// The few long-lived objects the UI and the background tasks share. The recorder and the location tracker live
/// here, not in a view model: when iOS relaunches a terminated app to keep recording (significant-change
/// location event), no scene exists, and the recording must still be continued.
@MainActor
final class AppModel {
    static let shared = AppModel()

    let store: ActivityStore
    let recorder: ActivityRecorder
    let tracker: LocationTracker
    /// The one sensor of a recording: the strap or the band chosen in Sensors.
    let sensor: BleSensor
    let auth: AuthManager
    let sync: SyncService
    /// Where the activity files live; the raw file of an activity is `<id>.jsonl` in here (ADR-0015).
    let activitiesDirectory: URL
    /// Where the copy of the server lives (TDD-0011): its own directory, excluded from the backup.
    let serverCacheDirectory: URL
    /// Where the profile lives: the user's own settings, kept with or without an account (backed up, not in the cache).
    let profileDirectory: URL

    /// The history of the account: the server, the copy and the device. Rebuilt when the server changes.
    private var historyRepository: HistoryRepository?
    private var historyServerURL: String?

    /// True when this launch resumed an interrupted activity by itself; the UI says so once.
    private(set) var resumedAtLaunch = false
    /// The recovery of this launch, finished when it has resumed, finalized or left the interruption to the user.
    private(set) var recovery: Task<Void, Never>?

    /// What the person allowed, on this phone and on the account (ADR-0043). Changed by `apply` only.
    private(set) var consents = ConsentStore.read()

    /// Recorder listeners besides the internal heart-rate lifecycle. `RecorderViewModel` registers here
    /// instead of overwriting `recorder.listener` (single-callback problem).
    private var recorderListeners: [(LiveSnapshot) -> Void] = []
    private let recorderListenersLock = NSLock()

    /// While an activity records, the consents of the account are read again, so that one withdrawn on the web stops
    /// the sensor without the app coming to the foreground (ADR-0021; the period of the Android watchdog).
    private var consentTimer: Timer?
    private static let consentRefreshInterval: TimeInterval = 2 * 60
    /// True while the sensor session of this activity runs, so that `startSensor`, called on every fix, starts it once.
    private var sensorActive = false

    private init() {
        let dir = FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("activities", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        activitiesDirectory = dir
        store = ActivityStore.companion.open(directoryPath: dir.path)

        // The copy of the server holds the coordinates of the activities of the account: it is not in the
        // backup of the device (TDD-0011).
        var cacheDir = FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("server-cache", isDirectory: true)
        try? FileManager.default.createDirectory(at: cacheDir, withIntermediateDirectories: true)
        var cacheValues = URLResourceValues()
        cacheValues.isExcludedFromBackup = true
        try? cacheDir.setResourceValues(cacheValues)
        serverCacheDirectory = cacheDir
        profileDirectory = FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("profile", isDirectory: true)

        let battery = BatteryCache()
        let recorder = ActivityRecorder(store: store)
        recorder.batteryPercent = { battery.percent.map { KotlinInt(int: $0) } }
        // Where and with what each activity is recorded (ADR-0041). `altitudeDatum` stays nil: iOS gives the height
        // above the sea.
        let model = "Apple \(hardwareIdentifier())"
        let osVersion = "iOS \(UIDevice.current.systemVersion)"
        recorder.origin = {
            RecordingOrigin(
                timeZone: TimeZone.current.identifier,
                deviceModel: model,
                osVersion: osVersion,
                appVersion: Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String,
                buildId: Bundle.main.infoDictionary?["AverynCommit"] as? String,
                altitudeDatum: nil,
                sensorMaker: SensorPrefs.maker,
                sensorModel: SensorPrefs.model,
                sensorFirmware: SensorPrefs.firmware
            )
        }
        self.recorder = recorder
        sensor = BleSensor(store: store)
        tracker = LocationTracker(recorder: recorder)
        auth = AuthManager()
        sync = SyncService(store: store, auth: auth)

        // The sensor stops when the activity reaches a terminal state. Registered listeners (e.g. RecorderViewModel)
        // are called after the internal logic.
        recorder.listener = { [weak self] snapshot in
            if snapshot.state.isTerminal {
                Task { @MainActor in self?.stopSensor() }
            }
            self?.recorderListenersLock.lock()
            let listeners = self?.recorderListeners ?? []
            self?.recorderListenersLock.unlock()
            for listener in listeners {
                listener(snapshot)
            }
        }

        // Outdoors the sensor starts with the first GPS fix (gpsReady is called from LocationTracker).
        tracker.onGpsReady = { [weak self] in
            Task { @MainActor in self?.startSensor() }
        }

        sensor.onSample = { [weak self] sample in
            MainActor.assumeIsolated { self?.recorder.onHeartRate(sample: sample) }
        }
        sensor.onRrInterval = { [weak self] rr in
            MainActor.assumeIsolated { self?.feedRrInterval(rr) }
        }
        sensor.onInvalid = { [weak self] in
            MainActor.assumeIsolated { self?.recorder.recordDroppedInput(reason: .invalidHeartRate) }
        }
        sensor.onDropped = { [weak self] reason in
            MainActor.assumeIsolated { self?.recorder.recordDroppedInput(reason: reason) }
        }

        // What the phone allows is known without asking anyone; the account is asked too, when there is one.
        applySensorConsents()
        refreshConsents()
    }

    /// Starts the sensor once there is an activity to feed. Best effort: a missing sensor never stops the tracking.
    func startSensor() {
        guard !sensorActive, let activityId = recorder.currentActivityId, sensor.isAvailable else { return }
        sensorActive = true
        startConsentRefresh()
        Task {
            // Sensor errors are not fatal: the recording goes on without it.
            try? await sensor.start(sessionId: activityId)
        }
    }

    private func stopSensor() {
        guard sensorActive else { return }
        sensorActive = false
        stopConsentRefresh()
        Task {
            try? await sensor.stop()
            apply(consents) // what waited for the end of the activity
        }
    }

    /// Registers a listener for recorder snapshots. Used by `RecorderViewModel` instead of
    /// overwriting `recorder.listener` directly (single-callback problem).
    func addRecorderListener(_ listener: @escaping (LiveSnapshot) -> Void) {
        recorderListenersLock.lock()
        recorderListeners.append(listener)
        recorderListenersLock.unlock()
    }

    // MARK: - Consents (ADR-0021, ADR-0043)

    /// The activity being recorded, whose files must not be rewritten under the recorder's feet.
    private var liveActivityId: String? {
        let state = recorder.currentState
        return state == .idle || state.isTerminal ? nil : recorder.currentActivityId
    }

    private func applySensorConsents() {
        sensor.recordRrIntervals = consents.granted.contains("rr_recording")
        // The stress class of the band is not good enough to be recorded (ADR-0042).
        sensor.consents = SynapseConsents.companion.fromScopes(
            scopes: consents.granted.filter { $0 != "stress_monitoring" }
        )
    }

    /// The new state is on disk and in the sensor before anything of what it withdraws is erased.
    private func apply(_ next: PhoneConsents, withdrawn: Set<String> = []) {
        consents = next
        ConsentStore.write(next)
        applySensorConsents()
        let pending = ConsentStore.pendingMask
        let waiting = PendingMaskKt.eraseWithdrawnData(
            store: store, withdrawn: withdrawn, liveId: liveActivityId, pending: pending
        )
        ConsentStore.pendingMask = waiting
    }

    /// Allows or withdraws one scope on this phone. A withdrawal deletes what it covers, here and on the server.
    func setConsent(_ scope: String, _ allowed: Bool) {
        if allowed {
            apply(consents.grant(scope: scope))
        } else {
            apply(consents.revoke(scope: scope), withdrawn: [scope])
        }
        NotificationCenter.default.post(name: .consentsChanged, object: nil)
        refreshConsents()
    }

    /// Brings the consents of the phone and of the account in step: sends the withdrawals that wait, then reads what
    /// the account allows. With no account, or offline, nothing changes: what may be recorded is known here.
    func refreshConsents() {
        Task {
            apply(consents) // also what waited for the end of an activity
            guard let server = auth.normalizedServerURL, !server.isEmpty, let account = auth.accountKey,
                  let token = try? await auth.freshAccessToken() else { return }
            apply(consents.signedIn(account: account))
            guard let client = history().client as? AverynClient else { return }
            for scope in consents.toRevoke {
                if let result = try? await client.revokeConsent(accessToken: token, scope: scope), result.failure == nil {
                    apply(consents.revocationSent(scope: scope))
                }
            }
            guard let answer = try? await client.consentRecords(accessToken: token) else { return }
            if let records = answer.value as? [ConsentGrant] {
                let read = consents.afterRead(grants: records)
                apply(read.consents, withdrawn: read.withdrawn)
                NotificationCenter.default.post(name: .consentsChanged, object: nil)
            } else if answer.failure?.kind != .transient {
                apply(consents.signedOut()) // refused: nothing goes up until it answers
            }
        }
    }

    private func startConsentRefresh() {
        consentTimer?.invalidate()
        consentTimer = Timer.scheduledTimer(withTimeInterval: Self.consentRefreshInterval, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.refreshConsents() }
        }
    }

    private func stopConsentRefresh() {
        consentTimer?.invalidate()
        consentTimer = nil
    }

    /// Stores an RR interval in the consent-gated sidecar.
    func feedRrInterval(_ rr: RrInterval) {
        guard consents.granted.contains("rr_recording"), let activityId = liveActivityId else { return }
        if !store.hasRr(activityId: activityId), let metadata = recorder.currentMetadata() {
            store.createRrMetadata(metadata: metadata)
        }
        store.appendRrInterval(activityId: activityId, rr: rr)
    }

    /// The history of the account (TDD-0011): the server, the copy on this device and the local files.
    func history() -> HistoryRepository {
        let server = auth.normalizedServerURL ?? ""
        if let current = historyRepository, historyServerURL == server { return current }
        let created = HistoryRepository.companion.create(
            store: store,
            cacheDirectory: serverCacheDirectory.path,
            serverUrl: server,
            profileDirectory: profileDirectory.path
        )
        historyRepository = created
        historyServerURL = server
        return created
    }

    /// Throws the copy of the server away: the session ended, or the server changed.
    func clearServerCache() {
        try? FileManager.default.removeItem(at: serverCacheDirectory)
        try? FileManager.default.createDirectory(at: serverCacheDirectory, withIntermediateDirectories: true)
    }

    /// What feeds a recording that has just started or come back: the location, or indoors the sensor alone.
    func resume(sport: Sport) {
        if sport.usesLocation {
            tracker.start()
        } else {
            startSensor()
        }
    }

    /// The activities recorded by an older build get their local summary, in the background (TDD-0011).
    func backfillLocalSummaries() {
        // Read on the main actor, where the recorder lives: the activity being prepared right now is not that file.
        let live = recorder.currentActivityId
        DispatchQueue.global(qos: .utility).async { [store, weak self] in
            // Killed before the first fix: nothing was recorded, and the file would stay for good. A file started in
            // the last 10 minutes is left alone: it may be an activity the user is starting while this scan runs.
            let now = nowTimeMs()
            _ = try? store.discardEmptyPreparing(exceptId: live, nowTimeMs: now, minAgeMs: 600_000)
            // Killed before the first usable fix but holding data: closed as FAILED, kept, and due for upload.
            if let closed = try? store.failOrphanedPreparing(exceptId: live, nowTimeMs: now, minAgeMs: 600_000),
               closed > 0 {
                Task { @MainActor in await self?.sync.syncNow() }
            }
            store.backfillLocalSummaries(limit: 20)
        }
    }

    /// TDD-0006 §5.1: after a kill or a relaunch by the system, continue an interruption that is recent, by
    /// itself. Anything older, or without precise "Always" location, is left for the user to decide
    /// (`RecorderViewModel.pendingRecovery`). Older interrupted activities are finished at their last known time.
    ///
    /// Reading the stored files grows with the activity (a 3 h one is ~10k lines, read more than once), so it runs
    /// off the main thread: a slow launch is killed by iOS. Only the recorder, which is single-threaded, is touched
    /// back on the main actor. `recovery` is what the view model awaits before it looks for something to ask.
    func resumeInterruptedIfRecent() {
        guard recorder.currentState == .idle else { return }
        let elapsedMs = nowElapsedRealtimeMs()
        let timeMs = nowTimeMs()
        let hasPrecisePermission = tracker.canRecordInBackground
        let store = self.store
        recovery = Task {
            let plan = await Task.detached(priority: .userInitiated) {
                store.planLaunchRecovery(
                    nowElapsedRealtimeMs: elapsedMs,
                    nowTimeMs: timeMs,
                    hasPrecisePermission: hasPrecisePermission
                )
            }.value
            if plan.finishedOlder > 0 { Task { await sync.syncNow() } }
            // The user may have pressed Start while the files were read: that recording owns the recorder.
            guard let decision = plan.decision, decision.action == ResumeAction.resumeNow, recorder.currentState == .idle
            else { return }
            await applyRecovery(decision, elapsedMs: elapsedMs, timeMs: timeMs)
        }
    }

    private func applyRecovery(_ decision: ResumeDecision, elapsedMs: Int64, timeMs: Int64) async {
        // The replay reads the whole file (a 3 h one is ~10k lines): off the main thread, where a slow relaunch is
        // killed by iOS. The recorder is single-threaded and nothing else touches it meanwhile (it is idle, and the
        // caller has just checked that). A full disk makes the RECOVERED event fail: the file stays interrupted and
        // the user is asked at the next launch, instead of the app being killed for it.
        let recorder = self.recorder
        let activityId = decision.metadata.activityId
        let recovered = await Task.detached(priority: .userInitiated) {
            try? recorder.recover(activityId: activityId, nowElapsedRealtimeMs: elapsedMs, nowTimeMs: timeMs)
        }.value
        guard let result = recovered else { return }
        if result is RecoveryResult.Resumed {
            resume(sport: decision.metadata.sport)
            resumedAtLaunch = true
        } else {
            // A kill during STOPPING only needed finalizing; it is complete and ready to upload.
            Task { await sync.syncNow() }
        }
    }
}
