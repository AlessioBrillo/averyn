package dev.averyn.android

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.SynapseSidecarKind
import dev.averyn.tracking.writeGpx
import kotlinx.io.asSink
import kotlinx.io.buffered
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** [incomplete]: activities with a file that could not be read or turned into a GPX; the rest of them is in the ZIP. */
internal data class AllExported(
    val activities: Int,
    val incomplete: Int,
)

/** Everything recorded on this phone in one ZIP where the user chose; null when it could not be written. Off the main thread. */
internal fun exportEverything(
    context: Context,
    store: ActivityStore,
    exceptId: String?,
    uri: Uri,
): AllExported? =
    try {
        context.contentResolver.openOutputStream(uri)?.use { writeEverything(store, exceptId, it) }
    } catch (_: IOException) {
        // Half a ZIP looks like a backup and is not one.
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
        null
    }

/**
 * The files as they are, plus a GPX of each activity, in the folders of the export of the server. The activity being
 * recorded ([exceptId]) is left out. What cannot be read is counted and never stops the others; what cannot be written does.
 */
internal fun writeEverything(
    store: ActivityStore,
    exceptId: String?,
    out: OutputStream,
): AllExported {
    var activities = 0
    var incomplete = 0
    val zip = ZipOutputStream(out)
    for (id in store.activityIds().filter { it != exceptId }) {
        var whole = true

        fun add(
            name: String,
            read: () -> ByteArray,
        ) {
            // Read first: a file that fails must not leave half an entry.
            val bytes = runCatching(read).getOrElse { return run { whole = false } }
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
        add("raw/$id.jsonl") { store.readRaw(id) }
        add("gpx/$id.gpx") {
            ByteArrayOutputStream().also { writeGpx(store, id, it.asSink().buffered()) }.toByteArray()
        }
        if (store.hasRr(id)) add("rr/$id.rr.jsonl") { store.readRrRaw(id) }
        for (kind in SynapseSidecarKind.entries) {
            if (store.hasSynapse(id, kind)) add("synapse/$id${kind.fileSuffix}") { store.readSynapse(id, kind) }
        }
        activities++
        if (!whole) incomplete++
    }
    zip.finish()
    return AllExported(activities, incomplete)
}
