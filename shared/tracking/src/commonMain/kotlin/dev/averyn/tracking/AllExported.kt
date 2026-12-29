package dev.averyn.tracking

import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/** [incomplete]: activities with a file that could not be read or turned into a GPX; the rest of them is exported. */
data class AllExported(
    val activities: Int,
    val incomplete: Int,
)

/**
 * Everything recorded on this phone, one file at a time: the files as they are plus a GPX of each activity, in the
 * folders of the export of the server. The activity being recorded ([exceptId]) is left out. What cannot be read is
 * counted and never stops the others; a [put] that throws does.
 */
fun forEachExportFile(
    store: ActivityStore,
    exceptId: String?,
    put: (name: String, bytes: ByteArray) -> Unit,
): AllExported {
    var activities = 0
    var incomplete = 0
    for (id in store.activityIds().filter { it != exceptId }) {
        var whole = true

        fun add(
            name: String,
            read: () -> ByteArray,
        ) {
            // Read first: a file that fails must not leave half an entry.
            val bytes = runCatching(read).getOrElse { return run { whole = false } }
            put(name, bytes)
        }
        add("raw/$id.jsonl") { store.readRaw(id) }
        add("gpx/$id.gpx") { Buffer().also { writeGpx(store, id, it) }.readByteArray() }
        if (store.isSimulated(id)) add("synapse/$id.simulated") { SIMULATED_HARDWARE_REVISION.encodeToByteArray() }
        if (store.hasRr(id)) add("rr/$id.rr.jsonl") { store.readRrRaw(id) }
        for (kind in SynapseSidecarKind.entries) {
            if (store.hasSynapse(id, kind)) add("synapse/$id${kind.fileSuffix}") { store.readSynapse(id, kind) }
        }
        activities++
        if (!whole) incomplete++
    }
    return AllExported(activities, incomplete)
}

/** [forEachExportFile] as files under [directoryPath], for a platform that zips a directory by itself (iOS). */
@Throws(IOException::class)
fun exportEverythingTo(
    store: ActivityStore,
    exceptId: String?,
    directoryPath: String,
): AllExported =
    forEachExportFile(store, exceptId) { name, bytes ->
        val path = Path(directoryPath, *name.split('/').toTypedArray())
        path.parent?.let { SystemFileSystem.createDirectories(it) }
        SystemFileSystem.sink(path).buffered().use { it.write(bytes) }
    }
