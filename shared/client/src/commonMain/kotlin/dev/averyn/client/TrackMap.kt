package dev.averyn.client

import dev.averyn.api.Track
import dev.averyn.api.TrackGeometry
import kotlinx.serialization.json.Json
import kotlin.math.PI
import kotlin.math.cos

/**
 * The track of an activity as the phone map needs it (TDD-0012): the GeoJSON both map SDKs read, and the box the
 * camera has to show. Computed once here, so neither app walks the coordinates.
 *
 * The coordinates are the ones of the server's track: `[longitude, latitude]` pairs, one line per recording
 * interval, so a pause is a break in the line and not a straight segment across it.
 */
class TrackMap(
    /** A GeoJSON Feature with a MultiLineString geometry. */
    val geoJson: String,
    /** The same lines as `[longitude, latitude]` pairs, for [routeDrawing] where no map can be drawn. */
    val lines: List<List<List<Double>>>,
    val minLatitude: Double,
    val minLongitude: Double,
    val maxLatitude: Double,
    val maxLongitude: Double,
    /** The first valid point: where a privacy zone "from the start of this activity" is centred (TDD-0016). */
    val startLatitude: Double,
    val startLongitude: Double,
)

private val trackJson =
    Json {
        encodeDefaults = true
    }

/**
 * The map of a track, or null when the activity has no usable track (no geometry, or no valid point at all).
 *
 * The GeoJSON is built from the valid points only: a point that is not a `[lon, lat]` pair in range is dropped
 * (one bad coordinate must not hide the track, nor make the encoder fail), and a line left without points goes.
 */
fun trackMapOf(track: Track?): TrackMap? {
    val lines = track?.geometry?.coordinates ?: return null
    var minLat = Double.POSITIVE_INFINITY
    var maxLat = Double.NEGATIVE_INFINITY
    var minLon = Double.POSITIVE_INFINITY
    var maxLon = Double.NEGATIVE_INFINITY
    val valid = mutableListOf<List<List<Double>>>()
    for (line in lines) {
        val kept = mutableListOf<List<Double>>()
        for (point in line) {
            if (point.size < 2) continue
            val lon = point[0]
            val lat = point[1]
            if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
            if (lat < minLat) minLat = lat
            if (lat > maxLat) maxLat = lat
            if (lon < minLon) minLon = lon
            if (lon > maxLon) maxLon = lon
            kept += listOf(lon, lat)
        }
        if (kept.isNotEmpty()) valid += kept
    }
    if (valid.isEmpty()) return null
    return TrackMap(
        geoJson = trackJson.encodeToString(Track.serializer(), Track(geometry = TrackGeometry(coordinates = valid))),
        lines = valid,
        minLatitude = minLat,
        minLongitude = minLon,
        maxLatitude = maxLat,
        maxLongitude = maxLon,
        startLatitude = valid[0][0][1],
        startLongitude = valid[0][0][0],
    )
}

/**
 * The route drawing of a feed item (TDD-0019 F4) projected into a [width] x [height] box with y downwards, one list
 * per line so a hidden stretch stays a gap. Empty when there is nothing to draw. No map tiles: a shape only.
 */
fun routeDrawing(
    lines: List<List<List<Double>>>,
    width: Float,
    height: Float,
): List<List<Pair<Float, Float>>> {
    val valid = lines.map { line -> line.filter { it.size >= 2 } }.filter { it.size >= 2 }
    val points = valid.flatten()
    if (points.isEmpty()) return emptyList()
    // A degree of longitude shrinks with the latitude.
    val k = cos(points[0][1] * PI / 180)
    val minX = points.minOf { it[0] * k }
    val maxY = points.maxOf { it[1] }
    val w = points.maxOf { it[0] * k } - minX
    val h = maxY - points.minOf { it[1] }
    val scale = minOf(if (w > 0) width / w else Double.MAX_VALUE, if (h > 0) height / h else Double.MAX_VALUE)
    if (scale == Double.MAX_VALUE) return emptyList()
    val left = (width - w * scale) / 2
    val top = (height - h * scale) / 2
    return valid.map { line ->
        line.map { (left + (it[0] * k - minX) * scale).toFloat() to (top + (maxY - it[1]) * scale).toFloat() }
    }
}
