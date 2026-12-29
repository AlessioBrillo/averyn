package dev.averyn.android

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.AllExported
import dev.averyn.tracking.forEachExportFile
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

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

/** [forEachExportFile] as one ZIP. */
internal fun writeEverything(
    store: ActivityStore,
    exceptId: String?,
    out: OutputStream,
): AllExported {
    val zip = ZipOutputStream(out)
    val result =
        forEachExportFile(store, exceptId) { name, bytes ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    zip.finish()
    return result
}
