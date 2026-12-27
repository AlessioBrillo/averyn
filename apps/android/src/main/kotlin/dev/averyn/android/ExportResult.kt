package dev.averyn.android

import android.content.Context
import android.net.Uri
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.diagnosticsOf
import dev.averyn.tracking.distanceReportOf
import dev.averyn.tracking.toJson
import dev.averyn.tracking.writeGpx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.asSink
import kotlinx.io.buffered
import java.io.File
import java.io.IOException

/** What an export of one stored activity produced; `skippedRecords` > 0 means damaged lines were left out (F5). */
internal data class ExportResult(
    val written: Boolean,
    val skippedRecords: Int = 0,
)

/** Streams and re-serializes every stored sample: real I/O, call it off the main thread. */
internal fun exportGpx(
    context: Context,
    store: ActivityStore,
    activityId: String,
    uri: Uri,
): ExportResult {
    val out = context.contentResolver.openOutputStream(uri) ?: return ExportResult(written = false)
    return out.use { stream ->
        ExportResult(written = true, skippedRecords = writeGpx(store, activityId, stream.asSink().buffered()))
    }
}

/** The report of the activity, rebuilt from the stored file, with the device, the process exits and the GPX check. */
private fun diagnosticsJson(
    context: Context,
    store: ActivityStore,
    activityId: String,
): ByteArray? {
    val report = store.diagnosticsOf(activityId) ?: return null
    val gpx = checkOwnGpx(store, activityId)
    val distances = store.distanceReportOf(activityId)
    return report.toJson(deviceInfo(context), processExits(context), gpx, distances).toByteArray(Charsets.UTF_8)
}

/**
 * Hands the report, and nothing else of the activity, to the app the user picks; false when it could not be written. The
 * folder it is lent from never holds a GPX or a raw file: they have the route, and are only saved.
 */
internal suspend fun shareDiagnostics(
    context: Context,
    store: ActivityStore,
    activityId: String,
): Boolean {
    val file =
        withContext(Dispatchers.IO) {
            try {
                diagnosticsJson(context, store, activityId)?.let { report ->
                    val folder = File(context.cacheDir, "share").apply { mkdirs() }
                    folder.listFiles { old -> old.extension == "json" }?.forEach(File::delete)
                    File(folder, "averyn-$activityId-diagnostics.json").apply { writeBytes(report) }
                }
            } catch (_: IOException) {
                null
            }
        } ?: return false
    shareFile(context, file, "application/json")
    return true
}

/** Saves the report where the user chose. */
internal fun exportDiagnostics(
    context: Context,
    store: ActivityStore,
    activityId: String,
    uri: Uri,
): ExportResult {
    val report = diagnosticsJson(context, store, activityId) ?: return ExportResult(written = false)
    val out = context.contentResolver.openOutputStream(uri) ?: return ExportResult(written = false)
    out.use { it.write(report) }
    return ExportResult(written = true)
}

/** The activity file exactly as stored, i.e. byte for byte what sync uploads (ADR-0015). Contains coordinates. */
internal fun exportRaw(
    context: Context,
    store: ActivityStore,
    activityId: String,
    uri: Uri,
): ExportResult {
    val out = context.contentResolver.openOutputStream(uri) ?: return ExportResult(written = false)
    out.use { it.write(store.readRaw(activityId)) }
    return ExportResult(written = true)
}
