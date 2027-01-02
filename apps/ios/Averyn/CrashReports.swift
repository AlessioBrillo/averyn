import Foundation
import MetricKit

/// Crashes and hangs as the system reports them (MetricKit), kept on the phone and added to the export: with no Mac
/// it is the only trace of a crash. A report holds call stacks, the model and the system version; nothing recorded.
/// Nothing is sent anywhere.
final class CrashReports: NSObject, MXMetricManagerSubscriber, Sendable {
    static let shared = CrashReports(
        directory: FileManager.default
            .urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("crash-reports", isDirectory: true)
    )

    /// The oldest reports go first: they are small, and only the recent ones say something about this build.
    static let kept = 20

    let directory: URL

    init(directory: URL) {
        self.directory = directory
    }

    func start() {
        MXMetricManager.shared.add(self)
    }

    func didReceive(_ payloads: [MXDiagnosticPayload]) {
        for payload in payloads { save(payload.jsonRepresentation(), at: payload.timeStampEnd) }
    }

    func save(_ report: Data, at date: Date) {
        let files = FileManager.default
        try? files.createDirectory(at: directory, withIntermediateDirectories: true)
        // Seconds since 1970 have the same number of digits until 2286: the names sort by time.
        let name = "\(Int(date.timeIntervalSince1970))-\(UUID().uuidString).json"
        try? report.write(to: directory.appendingPathComponent(name), options: .atomic)
        for old in reports().dropLast(Self.kept) { try? files.removeItem(at: old) }
    }

    /// Oldest first.
    func reports() -> [URL] {
        let found = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
        return found.sorted { $0.lastPathComponent < $1.lastPathComponent }
    }

    /// Puts the reports under `folder/diagnostics`; how many were copied.
    func copy(into folder: URL) -> Int {
        let found = reports()
        guard !found.isEmpty else { return 0 }
        let target = folder.appendingPathComponent("diagnostics", isDirectory: true)
        try? FileManager.default.createDirectory(at: target, withIntermediateDirectories: true)
        return found.filter {
            (try? FileManager.default.copyItem(at: $0, to: target.appendingPathComponent($0.lastPathComponent))) != nil
        }.count
    }
}
