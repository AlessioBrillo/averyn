import Foundation
@preconcurrency import Shared
import SwiftUI

/// One row of the list: the numbers of the activity and where they come from.
func historyTitle(_ item: HistoryItem) -> String {
    "\(item.sport) \(formatDate(item.startedAtMs))"
}
func historyNumbers(_ item: HistoryItem, _ format: UnitFormat) -> String {
    var parts = [format.distance(meters: item.distanceM), formatDuration(item.elapsedMs)]
    // A nullable number crosses the Kotlin boundary as an NSNumber.
    if let pace = item.paceSecPerKm?.doubleValue {
        parts.append(format.pace(secondsPerKm: pace))
    }
    if item.avgHrBpm > 0 {
        parts.append(tr("HR %@/%@ bpm", "\(item.avgHrBpm)", "\(item.maxHrBpm)"))
    }
    return parts.joined(separator: " · ")
}

func historyBadges(_ item: HistoryItem) -> String {
    var badges: [String] = []
    switch item.source {
    case .gpx:
        badges.append(tr("imported"))
    case .local:
        badges.append(tr("on this device"))
    default:
        break
    }
    if let syncState = item.syncState {
        badges.append(syncLabel(syncState))
    }
    if item.localEstimate {
        badges.append(tr("local estimate"))
    }
    return badges.joined(separator: " · ")
}

/// The badges of a row, when there are any.
@ViewBuilder
func historyBadgesView(_ item: HistoryItem) -> some View {
    let badges = historyBadges(item)
    if !badges.isEmpty {
        Text(badges)
    }
}

func syncLabel(_ state: HistorySyncState) -> String {
    switch state {
    case .localOnly:
        return tr("recording")
    case .queued:
        return tr("waiting to upload")
    case .uploading:
        return tr("uploading")
    case .synced:
        return tr("on the server")
    case .failedRetryable:
        return tr("upload failed, will retry")
    case .failedPermanent:
        return tr("the server refused it")
    case .deletedOnServer:
        return tr("deleted on the server")
    default:
        return tr("unknown")
    }
}

/// The name of a sport in the language of the phone.
func sportName(_ sport: Sport) -> String {
    switch sport {
    case .run: return tr("Run")
    case .ride: return tr("Ride")
    case .walk: return tr("Walk")
    case .hike: return tr("Hike")
    case .indoor: return tr("Indoor")
    default: return sport.name
    }
}

/// The same, for the name as it is stored.
func sportName(_ stored: String) -> String {
    [Sport.run, .ride, .walk, .hike, .indoor].first { $0.name == stored }.map { sportName($0) } ?? stored
}

/// The name a sensor gives, or a generic one.
func sensorName(_ name: String?) -> String {
    name ?? tr("Unnamed sensor")
}

/// The grade of `quality-v1` in words.
func qualityName(_ grade: String) -> String {
    switch grade {
    case "GOOD": return tr("good")
    case "FAIR": return tr("fair")
    case "POOR": return tr("poor")
    default: return tr("unknown")
    }
}

func formatDate(_ epochMs: Int64) -> String {
    let formatter = DateFormatter()
    formatter.dateStyle = .medium
    formatter.timeStyle = .short
    return formatter.string(from: Date(timeIntervalSince1970: Double(epochMs) / 1000))
}

func formatDuration(_ ms: Int64) -> String {
    UnitFormatKt.formatDuration(ms: ms)
}

/// The warning of a version that does not fit (TDD-0011): it never stops the app from working.
func compatibilityText(_ compatibility: ClientCompatibility) -> String? {
    switch compatibility {
    case .ok:
        return nil
    case .appTooOld:
        return tr("This server is newer than the app: update the app to use everything it offers.")
    case .appBelowMinimum:
        return tr("This server needs a newer app: update the app.")
    case .serverTooOld:
        return tr("This server is older than the app: some features may be missing.")
    default:
        return nil
    }
}
