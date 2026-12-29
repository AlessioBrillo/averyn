import CoreMotion
import Foundation
@preconcurrency import Shared

/// The last air pressure of the phone, stored with every fix (ADR-0041). Without the permission, or on a phone
/// with no barometer, there is none and the sample says so.
final class Barometer: @unchecked Sendable {
    private let altimeter = CMAltimeter()
    private let lock = NSLock()
    private var hpa = 0.0
    private var atMs: Int64 = 0

    func start() {
        guard CMAltimeter.isRelativeAltitudeAvailable() else { return }
        altimeter.startRelativeAltitudeUpdates(to: OperationQueue()) { [weak self] data, _ in
            guard let self, let kpa = data?.pressure.doubleValue else { return }
            self.lock.withLock {
                self.hpa = kpa * 10
                self.atMs = nowElapsedRealtimeMs()
            }
        }
    }

    func stop() {
        altimeter.stopRelativeAltitudeUpdates()
        lock.withLock { atMs = 0 }
    }

    func current() -> KotlinDouble? {
        lock.withLock { PressureKt.freshPressure(hpa: hpa, atMs: atMs, nowMs: nowElapsedRealtimeMs()) }
    }
}
