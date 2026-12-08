package dev.averyn.backend.privacy

import dev.averyn.analysis.hidingZones
import dev.averyn.api.PrivacyZones
import dev.averyn.api.Track
import kotlinx.serialization.json.Json

private val featureJson =
    Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

/**
 * The GeoJSON Feature of a track with the privacy zones of its owner applied (TDD-0016). With no zone the string is
 * returned untouched; otherwise it is read, cut and written again. A failure to read it is not allowed to leak the
 * uncut track: it propagates, and the route answers with an error.
 */
fun hideZonesIn(
    featureGeoJson: String,
    zones: PrivacyZones,
): String {
    if (zones.zones.isEmpty()) return featureGeoJson
    val track = featureJson.decodeFromString(Track.serializer(), featureGeoJson)
    return featureJson.encodeToString(Track.serializer(), track.hidingZones(zones.zones))
}

/**
 * The route drawing of the feed (TDD-0019 F4): at most [maxPoints] points of a Feature that is **already cut**. It only
 * keeps points of the input, and keeps the lines apart, so nothing is drawn across a hidden stretch.
 */
fun drawingOf(
    cutFeatureGeoJson: String,
    maxPoints: Int = 64,
): List<List<List<Double>>> {
    val lines =
        featureJson
            .decodeFromString(Track.serializer(), cutFeatureGeoJson)
            .geometry
            ?.coordinates
            .orEmpty()
            .filter { it.size >= 2 }
    val total = lines.sumOf { it.size }
    if (total <= maxPoints) return lines
    var left = maxPoints
    return buildList {
        for (line in lines) {
            val n = minOf(maxOf(2, line.size * maxPoints / total), line.size, left)
            if (n < 2) break
            add(List(n) { line[(it.toLong() * (line.size - 1) / (n - 1)).toInt()] })
            left -= n
        }
    }
}
