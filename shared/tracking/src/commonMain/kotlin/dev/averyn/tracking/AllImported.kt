package dev.averyn.tracking

import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/**
 * [imported] and [alreadyThere] count activities; [rejected] files that are not what the export writes;
 * [heldBack] files of health data whose consent is not given on this phone.
 */
data class AllImported(
    val imported: Int,
    val alreadyThere: Int,
    val rejected: Int,
    val heldBack: Int,
)

/** What an id can contain: it becomes a file name. */
private val ACTIVITY_ID = Regex("[A-Za-z0-9-]{1,64}")
private const val MAX_RAW_BYTES = 64L * 1024 * 1024
private const val MAX_RR_BYTES = 16L * 1024 * 1024
private const val MAX_MARK_BYTES = 64L

/**
 * Reads back what [exportEverythingTo] wrote, from its folder or from the one that holds its `averyn-export`.
 * The folder is not trusted: only files with the names of the export are read, under the size of their kind, and
 * nothing on this phone is ever overwritten. Health data comes in only under a consent of [granted] (ADR-0043); the
 * same folder imported again after allowing it adds what was held back. The GPX files are not read: they are derived.
 */
@Throws(IOException::class)
fun importEverythingFrom(
    store: ActivityStore,
    directoryPath: String,
    granted: Set<String>,
): AllImported {
    var imported = 0
    var alreadyThere = 0
    var rejected = 0
    var heldBack = 0
    val chosen = Path(directoryPath)
    val root = if (SystemFileSystem.exists(Path(chosen, "raw"))) chosen else Path(chosen, "averyn-export")
    val rawFolder = Path(root, "raw")
    val files = if (SystemFileSystem.exists(rawFolder)) SystemFileSystem.list(rawFolder) else emptyList()

    for (file in files.filter { it.name.endsWith(".jsonl") }.sortedBy { it.name }) {
        val id = file.name.removeSuffix(".jsonl")
        val target = Path(store.directory, file.name)
        if (!ACTIVITY_ID.matches(id)) {
            rejected++
            continue
        }
        if (SystemFileSystem.exists(target)) {
            alreadyThere++
        } else {
            val bytes = file.readUpTo(MAX_RAW_BYTES)
            val header = bytes?.let { it.decodeToString(0, it.indexOf('\n'.code.toByte()).coerceAtLeast(0)) }
            if (bytes == null || header == null || store.metadataInHeader(header)?.activityId != id) {
                rejected++
                continue
            }
            target.writeWhole(bytes)
            imported++
        }

        // Copies one file that belongs to the activity, when it is there and this phone does not have it.
        fun add(
            folder: String,
            suffix: String,
            maxBytes: Long,
            allowed: Boolean,
            filter: (ByteArray) -> ByteArray = { it },
        ) {
            val source = Path(root, folder, "$id$suffix")
            val destination = Path(store.directory, "$id$suffix")
            if (!SystemFileSystem.exists(source) || SystemFileSystem.exists(destination)) return
            if (!allowed) {
                heldBack++
                return
            }
            val bytes = source.readUpTo(maxBytes)
            if (bytes == null) rejected++ else destination.writeWhole(filter(bytes))
        }

        add("rr", RR_FILE_SUFFIX, MAX_RR_BYTES, "rr_recording" in granted)
        val features = SynapseSidecarKind.FEATURES
        // The fields of the band's frames that have scopes of their own, blanked before they reach the disk.
        add("synapse", features.fileSuffix, features.maxBytes, "signal_quality" in granted) {
            maskedFeatureSidecar(it, setOf("rr_recording", "hrv_analysis", "stress_monitoring") - granted)
        }
        add("synapse", SynapseSidecarKind.RAW.fileSuffix, SynapseSidecarKind.RAW.maxBytes, "raw_signals" in granted)
        add("synapse", SIMULATED_FILE_SUFFIX, MAX_MARK_BYTES, true)
    }
    store.backfillLocalSummaries(limit = Int.MAX_VALUE)
    return AllImported(imported, alreadyThere, rejected, heldBack)
}

/** The content of a file, or null when it is longer than [maxBytes] or cannot be read. */
private fun Path.readUpTo(maxBytes: Long): ByteArray? {
    val size = SystemFileSystem.metadataOrNull(this)?.takeIf { it.isRegularFile }?.size ?: return null
    if (size > maxBytes) return null
    return try {
        SystemFileSystem.source(this).buffered().use { it.readByteArray() }
    } catch (_: IOException) {
        null
    }
}

/** All or nothing: a kill halfway leaves a `.part` that no reader takes for a file of an activity. */
private fun Path.writeWhole(bytes: ByteArray) {
    val part = Path("$this.part")
    SystemFileSystem.sink(part).buffered().use { it.write(bytes) }
    SystemFileSystem.atomicMove(part, this)
}
