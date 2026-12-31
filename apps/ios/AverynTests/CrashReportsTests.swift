import XCTest
@testable import Averyn

final class CrashReportsTests: XCTestCase {
    private var work: URL!

    override func setUp() {
        work = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: work)
    }

    func testOnlyTheNewestReportsAreKept() throws {
        let reports = CrashReports(directory: work.appendingPathComponent("reports"))
        for second in 0 ..< CrashReports.kept + 2 {
            reports.save(Data("\(second)".utf8), at: Date(timeIntervalSince1970: 1_800_000_000 + Double(second)))
        }

        let kept = try reports.reports().map { try String(contentsOf: $0, encoding: .utf8) }

        XCTAssertEqual(kept, (2 ..< CrashReports.kept + 2).map { "\($0)" })
    }

    func testTheReportsGoIntoTheExport() throws {
        let reports = CrashReports(directory: work.appendingPathComponent("reports"))
        XCTAssertEqual(reports.copy(into: work), 0)
        reports.save(Data("{}".utf8), at: Date(timeIntervalSince1970: 1_800_000_000))
        let export = work.appendingPathComponent("export")

        XCTAssertEqual(reports.copy(into: export), 1)

        let copied = try FileManager.default.contentsOfDirectory(atPath: export.appendingPathComponent("diagnostics").path)
        XCTAssertEqual(copied.count, 1)
    }
}
