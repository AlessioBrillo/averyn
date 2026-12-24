package dev.averyn.android

import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.GpxCheck
import dev.averyn.tracking.writeGpx
import kotlinx.io.asSink
import kotlinx.io.buffered
import org.xml.sax.Attributes
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Instant
import java.time.format.DateTimeParseException
import javax.xml.parsers.SAXParserFactory

/** Writes the GPX of the activity in memory, exactly as the export does, and reads it back. Off the main thread. */
internal fun checkOwnGpx(
    store: ActivityStore,
    activityId: String,
): GpxCheck {
    val bytes = ByteArrayOutputStream()
    writeGpx(store, activityId, bytes.asSink().buffered())
    return checkGpx(ByteArrayInputStream(bytes.toByteArray()))
}

internal fun checkGpx(gpx: InputStream): GpxCheck {
    val counter = GpxCounter()
    val wellFormed =
        try {
            SAXParserFactory.newInstance().newSAXParser().parse(gpx, counter)
            true
        } catch (_: SAXException) {
            false
        }
    return GpxCheck(wellFormed, counter.segments, counter.points, counter.badPoints)
}

private class GpxCounter : DefaultHandler() {
    var segments = 0
    var points = 0
    var badPoints = 0
    private var positionOk = false
    private var timeOk = false
    private val text = StringBuilder()

    // The parser of Android and the one of the JVM disagree on which of the two names is filled.
    private fun name(
        localName: String?,
        qName: String?,
    ) = if (localName.isNullOrEmpty()) qName else localName

    override fun startElement(
        uri: String?,
        localName: String?,
        qName: String?,
        attributes: Attributes,
    ) {
        text.clear()
        when (name(localName, qName)) {
            "trkseg" -> segments++
            "trkpt" -> {
                points++
                timeOk = false
                val latitude = attributes.getValue("lat")?.toDoubleOrNull()
                val longitude = attributes.getValue("lon")?.toDoubleOrNull()
                positionOk =
                    latitude != null &&
                    latitude in -90.0..90.0 &&
                    longitude != null &&
                    longitude in -180.0..180.0
            }
        }
    }

    override fun characters(
        ch: CharArray,
        start: Int,
        length: Int,
    ) {
        text.appendRange(ch, start, start + length)
    }

    override fun endElement(
        uri: String?,
        localName: String?,
        qName: String?,
    ) {
        when (name(localName, qName)) {
            "time" ->
                timeOk =
                    try {
                        Instant.parse(text.toString().trim())
                        true
                    } catch (_: DateTimeParseException) {
                        false
                    }
            "trkpt" -> if (!positionOk || !timeOk) badPoints++
        }
    }
}
