package dev.averyn.tracking

import dev.averyn.domain.ActivityState
import dev.averyn.domain.LocationSample
import dev.averyn.domain.Reason
import dev.averyn.domain.Sport
import dev.averyn.domain.StateEvent
import dev.averyn.metrics.METRICS_ALGORITHM_VERSION
import dev.averyn.sensors.HeartRateSample
import dev.averyn.sensors.RrInterval
import dev.averyn.sensors.SynapseConsents
import dev.averyn.sensors.SynapseSidecarSink
import dev.averyn.sensors.encodeSynapseSidecarRecord
import dev.averyn.sensors.maskSynapseFeatureFrame
import dev.averyn.sensors.readSynapseSidecar
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlinx.io.readLine
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/**
 * The format version new activity files are written with (ADR-0020): GPS samples plus optional `HR ` records.
 * Version 1 is only for files written before the heart-rate channel existed.
 */
const val CURRENT_FORMAT_VERSION = 2

/**
 * The format version of a canonical file produced by the GPX importer (TDD-0008): the same records as version
 * 2, but with a nullable `horizontalAccuracyM`, because a GPX track carries no accuracy.
 */
const val IMPORT_FORMAT_VERSION = 3

/**
 * The format version of the RR sidecar's own META. 1 = the intervals in the unit on the wire (1/1024 s, stored
 * as if they were milliseconds); 2 = milliseconds. A sidecar without the field decodes to 1 and is never
 * converted: it is read as it was written.
 */
const val RR_FORMAT_VERSION = 2

/** The format versions this build can read: 1 (GPS only), 2 (GPS + heart rate), 3 (imported). */
val SUPPORTED_FORMAT_VERSIONS = setOf(1, CURRENT_FORMAT_VERSION, IMPORT_FORMAT_VERSION)

/** Static metadata for one activity: the first line of its store file (ADR-0015). */
@Serializable
data class ActivityMetadata(
    val activityId: String,
    val sport: Sport,
    val startedAtMs: Long,
    /**
     * 1 = GPS only (old files, absent field decodes to 1); 2 = GPS + optional `HR ` records (ADR-0020);
     * 3 = an imported canonical file, whose accuracy is null because the source has none (TDD-0008).
     */
    val formatVersion: Int = 1,
    /**
     * The IANA name of the time zone of the phone at the start. This and the fields below say where and with what it was
     * recorded (ADR-0041); absent in older files and in an import.
     */
    val timeZone: String? = null,
    val deviceModel: String? = null,
    val osVersion: String? = null,
    val appVersion: String? = null,
    /** The commit the app was built from. */
    val buildId: String? = null,
    /** [ALTITUDE_WGS84], or null when `altitudeM` is above the sea. Text, so an old reader survives a new value. */
    val altitudeDatum: String? = null,
    /** The sensor chosen when it started, as it describes itself (ADR-0042). Never its serial number, name or address. */
    val sensorMaker: String? = null,
    val sensorModel: String? = null,
    val sensorFirmware: String? = null,
)

/** The value of [ActivityMetadata.altitudeDatum] of a phone that reports the height over the ellipsoid. */
const val ALTITUDE_WGS84 = "WGS84"

/** What the app knows about the phone and itself, for the metadata of the activities it starts (ADR-0041). */
data class RecordingOrigin(
    val timeZone: String?,
    val deviceModel: String?,
    val osVersion: String?,
    val appVersion: String?,
    val buildId: String?,
    val altitudeDatum: String?,
    val sensorMaker: String? = null,
    val sensorModel: String? = null,
    val sensorFirmware: String? = null,
)

/**
 * The altitude of [sample] for everybody who reads it: above the sea. A sample whose height above the sea is not known
 * has none: falling back to the ellipsoid in the middle of a track would draw a step of more than 40 m (ADR-0041).
 */
internal fun ActivityMetadata.altitudeOf(sample: LocationSample): Double? =
    if (altitudeDatum == ALTITUDE_WGS84) sample.mslAltitudeM else sample.altitudeM

/** Why a stored line wasn't usable (TDD-0001 F5: every drop is counted with a reason, never silent). */
enum class RecordLossReason {
    /** The line's JSON was incomplete — the most likely cause is a kill mid-write of the last line. */
    TRUNCATED_RECORD,

    /** The line didn't start with a recognized record-type tag. */
    UNKNOWN_RECORD_TYPE,

    /**
     * The line is well-formed JSON but breaks the model (a latitude of 123, a heart rate of 500): it is not a
     * cut line and it is not a record that can be used. A recorder never writes one, so a file that has one was
     * damaged or written by hand: the server refuses such an upload (#80).
     */
    INVALID_VALUE,
}

sealed interface ActivityRecord {
    data class Sample(
        val sample: LocationSample,
    ) : ActivityRecord

    data class Event(
        val event: StateEvent,
    ) : ActivityRecord

    /** Heart-rate sample written alongside GPS samples (formatVersion 2, ADR-0020). */
    data class HeartRate(
        val sample: HeartRateSample,
    ) : ActivityRecord
}

/** A PREPARING file younger than this may belong to an activity being started right now (10 minutes). */
const val STALE_PREPARING_MS = 10L * 60 * 1000

private const val META_PREFIX = "META "
private const val SAMPLE_PREFIX = "SAMPLE "
private const val EVENT_PREFIX = "EVENT "
private const val HR_PREFIX = "HR "

/** The file name suffix of the heart-rate sidecar: it ends in `.jsonl` but it is not an activity file. */
internal const val RR_FILE_SUFFIX = ".rr.jsonl"

/** The hardware revision (0x2A27) of a SYNAPSE test board that makes its signals up (its `band-sim` firmware). */
const val SIMULATED_HARDWARE_REVISION = "band-sim"

internal const val SIMULATED_FILE_SUFFIX = ".simulated"

/**
 * The sidecars a Synapse band adds to an activity (ADR-0030): `<id>.synapse.bin` (feature and status records) and
 * `<id>.synapse-raw.bin` (raw frames). Own lifecycle like the heart-rate sidecar, and the same caps as the server
 * (4 MB and 48 MB), so a file that fits here is not refused there for its size.
 */
enum class SynapseSidecarKind(
    val fileSuffix: String,
    val maxBytes: Long,
    /** The last segment of the upload path: `PUT /v1/activities/{id}/synapse/{pathSegment}`. */
    val pathSegment: String,
) {
    FEATURES(".synapse.bin", 4L * 1024 * 1024, "features"),
    RAW(".synapse-raw.bin", 48L * 1024 * 1024, "raw"),
}

/** The scopes that cover some fields of a band's frame, not a file of their own. */
private val FIELD_SCOPES = setOf("rr_recording", "hrv_analysis", "stress_monitoring")

/** The file name suffix of the local summary sidecar (TDD-0011): the numbers of an activity on this device. */
private const val SUMMARY_FILE_SUFFIX = ".summary.json"
private const val DROPS_FILE_SUFFIX = ".drops.json"
private val dropsSerializer = serializer<Map<DroppedInputReason, Int>>()

// NaN/Infinity in an optional field (altitude, speed, bearing) is stored as the platform reported it rather than
// crashing the recording thread: raw samples are immutable and never silently lost (F5).
private val storeJson =
    Json {
        ignoreUnknownKeys = true
        allowSpecialFloatingPointValues = true
    }

/**
 * Writes a whole activity file in one pass: the `META` line and every record after it, in order, with a single
 * open file.
 *
 * The importer (TDD-0008) canonicalizes a whole parsed track at once; going through [ActivityStore]'s
 * append-one-line-at-a-time API would open and close the file once per sample, which is fine for a device
 * recording at 1 Hz and wasteful for a 10-hour import.
 */
fun writeActivityFile(
    path: Path,
    metadata: ActivityMetadata,
    records: Iterable<ActivityRecord>,
) {
    SystemFileSystem.sink(path, append = false).buffered().use { sink ->
        sink.writeString(META_PREFIX + storeJson.encodeToString(ActivityMetadata.serializer(), metadata) + "\n")
        for (record in records) {
            val line =
                when (record) {
                    is ActivityRecord.Sample ->
                        SAMPLE_PREFIX + storeJson.encodeToString(LocationSample.serializer(), record.sample)
                    is ActivityRecord.Event ->
                        EVENT_PREFIX + storeJson.encodeToString(StateEvent.serializer(), record.event)
                    is ActivityRecord.HeartRate ->
                        HR_PREFIX + storeJson.encodeToString(HeartRateSample.serializer(), record.sample)
                }
            sink.writeString(line + "\n")
        }
    }
}

/**
 * Durable, append-only local store (ADR-0015): one JSON Lines file per activity (`<activityId>.jsonl` under
 * [directory]), first line `META <ActivityMetadata>`, then one `SAMPLE`/`EVENT` record per line. Every
 * [appendSample]/[appendEvent] call writes and flushes before returning (TDD-0001 F3) — there is no
 * batching, so the caller only uses a sample for live metrics after the store call that persisted it returns.
 *
 * ponytail: opens and closes the file on every single append rather than holding a sink open for the
 * activity's lifetime. Simpler (no writer-lifecycle state to leak across process death) and cheap enough at
 * a ~1/s sample rate; revisit only if profiling on a real device shows this file-open overhead matters.
 */
class ActivityStore(
    val directory: Path,
) {
    // NaN/Infinity in an optional field (altitude, speed, bearing) is stored as the platform reported it rather than
    // crashing the recording thread: raw samples are immutable and never silently lost (F5).
    private val json = storeJson

    init {
        if (!SystemFileSystem.exists(directory)) SystemFileSystem.createDirectories(directory)
    }

    companion object {
        /**
         * Convenience for native adapters that don't otherwise need kotlinx-io types on their side of the
         * FFI boundary (Swift/iOS): a plain directory path in, an [ActivityStore] out. From Swift:
         * `ActivityStore.companion.open(directoryPath:)` — a top-level function here isn't reliably
         * callable from Swift, but a companion object member is.
         */
        fun open(directoryPath: String): ActivityStore = ActivityStore(Path(directoryPath))

        /** Record-type prefix for RR intervals in the sidecar `<id>.rr.jsonl` (ADR-0020/0021). */
        private const val RR_PREFIX = "RR "
    }

    private fun pathFor(activityId: String) = Path(directory, "$activityId.jsonl")

    private fun pathForLocalSummary(activityId: String) = Path(directory, "$activityId$SUMMARY_FILE_SUFFIX")

    private fun pathForDrops(activityId: String) = Path(directory, "$activityId$DROPS_FILE_SUFFIX")

    fun create(metadata: ActivityMetadata) {
        SystemFileSystem.sink(pathFor(metadata.activityId), append = false).buffered().use { sink ->
            sink.writeString(META_PREFIX + json.encodeToString(ActivityMetadata.serializer(), metadata) + "\n")
        }
    }

    fun appendSample(
        activityId: String,
        sample: LocationSample,
    ) = appendLine(activityId, SAMPLE_PREFIX + json.encodeToString(LocationSample.serializer(), sample))

    fun appendEvent(
        activityId: String,
        event: StateEvent,
    ) = appendLine(activityId, EVENT_PREFIX + json.encodeToString(StateEvent.serializer(), event))

    /** Appends a heart-rate sample written alongside GPS (formatVersion 2, flushed before return — F3). */
    fun appendHeartRate(
        activityId: String,
        sample: HeartRateSample,
    ) = appendLine(activityId, HR_PREFIX + json.encodeToString(HeartRateSample.serializer(), sample))

    /**
     * A kill mid-write leaves the last line without its `\n`. The next append would glue onto it and lose both
     * records (the cut SAMPLE and, in a recovery, the RECOVERED event with its clock offset). Ends that line
     * first; the cut record itself is still counted as a loss when read. A no-op on a file that ends cleanly.
     */
    fun sealTruncatedTail(activityId: String) {
        val path = pathFor(activityId)
        val size = SystemFileSystem.metadataOrNull(path)?.size ?: 0L
        if (size == 0L) return
        val last =
            SystemFileSystem.source(path).buffered().use { source ->
                source.skip(size - 1)
                source.readByte()
            }
        if (last != '\n'.code.toByte()) {
            SystemFileSystem.sink(path, append = true).buffered().use { it.writeString("\n") }
        }
    }

    private fun appendLine(
        activityId: String,
        line: String,
    ) {
        SystemFileSystem.sink(pathFor(activityId), append = true).buffered().use { sink ->
            sink.writeString(line)
            sink.writeString("\n")
        } // close() flushes; no fsync beyond the OS page cache (ADR-0015's accepted gap for hard power loss).
    }

    // ponytail: a kill exactly mid-write of the META line (the file's very first write) makes this return
    // null, and list()/interrupted() then silently skip the whole activity via mapNotNull — unlike a
    // corrupt SAMPLE/EVENT line, which forEachRecord's onLoss still counts. Narrower exposure than any other
    // single write (there's only ever one META write per activity, vs. potentially thousands of samples),
    // and the same class of gap ADR-0015 already accepts for hard power loss; a real fix needs a way to
    // surface an "orphaned activity file" that isn't just a null metadata, which no caller needs yet.
    fun metadataOf(activityId: String): ActivityMetadata? {
        val path = pathFor(activityId)
        if (!SystemFileSystem.exists(path)) return null
        return SystemFileSystem.source(path).buffered().use { source ->
            source.readLine()?.let(::metadataInHeader)
        }
    }

    /** What the first line of an activity file says, or null when it is not one. */
    internal fun metadataInHeader(line: String): ActivityMetadata? {
        if (!line.startsWith(META_PREFIX)) return null
        return try {
            json.decodeFromString(ActivityMetadata.serializer(), line.removePrefix(META_PREFIX))
        } catch (e: SerializationException) {
            null
        }
    }

    /**
     * The whole file of [activityId], exactly as stored: what sync uploads (TDD-0002).
     *
     * ponytail: read into memory (10 h of 1 Hz samples is about 7 MB). Stream it if activities ever get much larger.
     */
    fun readRaw(activityId: String): ByteArray =
        SystemFileSystem.source(pathFor(activityId)).buffered().use { it.readByteArray() }

    /** Streams every record of [activityId] after the META line, in file order; bounded memory. */
    fun forEachRecord(
        activityId: String,
        onLoss: (RecordLossReason) -> Unit = {},
        action: (ActivityRecord) -> Unit,
    ) {
        val path = pathFor(activityId)
        if (!SystemFileSystem.exists(path)) return
        SystemFileSystem.source(path).buffered().use { source ->
            source.readLine() // META line, already available via metadataOf()
            while (true) {
                val line = source.readLine() ?: break
                when (val decoded = decodeLine(line)) {
                    is DecodeResult.Ok -> action(decoded.record)
                    is DecodeResult.Loss -> onLoss(decoded.reason)
                }
            }
        }
    }

    private sealed interface DecodeResult {
        data class Ok(
            val record: ActivityRecord,
        ) : DecodeResult

        data class Loss(
            val reason: RecordLossReason,
        ) : DecodeResult
    }

    /**
     * Why a line did not decode. kotlinx.serialization 1.12 reports a value that breaks the model (`require` in a
     * constructor) as a SerializationException whose cause is the plain IllegalArgumentException; a missing field or
     * a wrong type has no such cause. Telling them apart by the cause keeps one answer across versions; 1.11 lets
     * that IllegalArgumentException through as it is.
     */
    private fun lossOf(e: IllegalArgumentException): RecordLossReason {
        val cause = e.cause
        val brokenModel =
            e !is SerializationException || (cause is IllegalArgumentException && cause !is SerializationException)
        return if (brokenModel) RecordLossReason.INVALID_VALUE else RecordLossReason.TRUNCATED_RECORD
    }

    private fun decodeLine(line: String): DecodeResult =
        try {
            when {
                line.startsWith(SAMPLE_PREFIX) ->
                    DecodeResult.Ok(
                        ActivityRecord.Sample(
                            json.decodeFromString(LocationSample.serializer(), line.removePrefix(SAMPLE_PREFIX)),
                        ),
                    )
                line.startsWith(EVENT_PREFIX) ->
                    DecodeResult.Ok(
                        ActivityRecord.Event(
                            json.decodeFromString(StateEvent.serializer(), line.removePrefix(EVENT_PREFIX)),
                        ),
                    )
                line.startsWith(HR_PREFIX) ->
                    DecodeResult.Ok(
                        ActivityRecord.HeartRate(
                            json.decodeFromString(HeartRateSample.serializer(), line.removePrefix(HR_PREFIX)),
                        ),
                    )
                else -> DecodeResult.Loss(RecordLossReason.UNKNOWN_RECORD_TYPE)
            }
        } catch (e: SerializationException) {
            DecodeResult.Loss(lossOf(e))
        } catch (e: IllegalArgumentException) {
            DecodeResult.Loss(lossOf(e))
        }

    /** The activities that can be read. One bad file (an I/O error) must not hide the others. */
    fun list(): List<ActivityMetadata> =
        activityIds().mapNotNull {
            try {
                metadataOf(it)
            } catch (e: IOException) {
                null // [planLaunchRecovery] reads every id and reports the failure to the user
            }
        }

    /** The id of every activity file, readable or not. */
    fun activityIds(): List<String> =
        SystemFileSystem
            .list(directory)
            // The heart-rate sidecar (`<id>.rr.jsonl`) is not an activity of its own: it belongs to one.
            .filter { it.name.endsWith(".jsonl") && !it.name.endsWith(RR_FILE_SUFFIX) }
            .map { it.name.removeSuffix(".jsonl") }

    /**
     * The state after [activityId]'s last EVENT, or null if it has none (or no file).
     *
     * The apps poll this while an activity is being recorded, so it decodes only the EVENT lines (a handful)
     * and merely skips past the SAMPLE lines (one per second, thousands after a long run) instead of parsing
     * every one of them. A corrupt EVENT line is ignored here; `forEachRecord` is where losses are counted.
     */
    fun lastStateOf(activityId: String): ActivityState? {
        val path = pathFor(activityId)
        if (!SystemFileSystem.exists(path)) return null
        var lastState: ActivityState? = null
        SystemFileSystem.source(path).buffered().use { source ->
            source.readLine() // META line
            while (true) {
                val line = source.readLine() ?: break
                if (!line.startsWith(EVENT_PREFIX)) continue
                val decoded = decodeLine(line)
                if (decoded is DecodeResult.Ok && decoded.record is ActivityRecord.Event) {
                    lastState = decoded.record.event.state
                }
            }
        }
        return lastState
    }

    /**
     * An activity that failed before it recorded a single sample (no GPS fix, permission refused): there is
     * nothing to upload and nothing to show. The file stays on the phone; only the list and the sync skip it.
     */
    fun isEmptyFailure(activityId: String): Boolean {
        val path = pathFor(activityId)
        if (!SystemFileSystem.exists(path)) return false
        if (lastStateOf(activityId) != ActivityState.FAILED) return false
        SystemFileSystem.source(path).buffered().use { source ->
            while (true) {
                val line = source.readLine() ?: return true
                if (line.startsWith(SAMPLE_PREFIX)) return false
            }
        }
    }

    /** Activities whose last EVENT left them RECORDING/PAUSED/STOPPING without a clean end (TDD-0001 F4). */
    fun interrupted(): List<ActivityMetadata> = list().filter { isInterrupted(it.activityId) }

    internal fun isInterrupted(activityId: String): Boolean {
        val lastState = lastStateOf(activityId)
        return lastState == ActivityState.RECORDING ||
            lastState == ActivityState.PAUSED ||
            lastState == ActivityState.STOPPING
    }

    /**
     * Removes the activities that were killed while still PREPARING and have no sample: the user pressed start and
     * the process died before the first fix, so nothing was recorded (the same case as [cancel][ActivityRecorder.cancel],
     * which also keeps nothing). Without this the file stays forever: it is not interrupted (no recording to resume),
     * not finished (it is never synced) and not an activity either. One that has a sample is left alone.
     *
     * Call it at process start, with [exceptId] the activity this process is recording, if any.
     *
     * @return how many files were removed.
     */
    fun discardEmptyPreparing(exceptId: String? = null): Int {
        var removed = 0
        for (metadata in list()) {
            val id = metadata.activityId
            if (id == exceptId || lastStateOf(id) != ActivityState.PREPARING) continue
            if (hasSample(id)) continue
            delete(id)
            removed++
        }
        return removed
    }

    /**
     * [discardEmptyPreparing] for a process that may be starting an activity right now: a file started less than
     * [minAgeMs] ago is left alone, so a Start tapped during the scan is not deleted under the recorder (its next
     * append would recreate the file without the metadata line, and the activity would vanish silently).
     */
    @Throws(IOException::class)
    fun discardEmptyPreparing(
        exceptId: String?,
        nowTimeMs: Long,
        minAgeMs: Long = STALE_PREPARING_MS,
    ): Int {
        var removed = 0
        for (metadata in list()) {
            val id = metadata.activityId
            if (id == exceptId || nowTimeMs - metadata.startedAtMs < minAgeMs) continue
            if (lastStateOf(id) != ActivityState.PREPARING || hasSample(id)) continue
            delete(id)
            removed++
        }
        return removed
    }

    /**
     * Closes as FAILED the activities killed while PREPARING that did store a sample (coarse or cached fixes before
     * the first usable one): [discardEmptyPreparing] keeps them because they hold data, [interrupted] does not list
     * them because nothing was recording, so without this they stay forever unfinished and are never synced. The
     * data is kept (TDD-0001 F5); the event is written at the time of the last thing the file recorded.
     *
     * @return how many were closed.
     */
    @Throws(IOException::class)
    fun failOrphanedPreparing(
        exceptId: String?,
        nowTimeMs: Long,
        minAgeMs: Long = STALE_PREPARING_MS,
    ): Int {
        var closed = 0
        for (metadata in list()) {
            val id = metadata.activityId
            if (id == exceptId || nowTimeMs - metadata.startedAtMs < minAgeMs) continue
            if (lastStateOf(id) != ActivityState.PREPARING || !hasSample(id)) continue
            val replayed = replay(this, id)
            appendEvent(
                id,
                StateEvent(
                    replayed.lastKnownElapsedRealtimeMs,
                    replayed.lastKnownTimeMs,
                    ActivityState.FAILED,
                    Reason.ERROR,
                ),
            )
            closed++
        }
        return closed
    }

    private fun hasSample(activityId: String): Boolean {
        val path = pathFor(activityId)
        if (!SystemFileSystem.exists(path)) return false
        return SystemFileSystem.source(path).buffered().use { source ->
            source.readLine() // META line
            generateSequence { source.readLine() }.any { it.startsWith(SAMPLE_PREFIX) }
        }
    }

    /**
     * Throws one activity off the device: the raw file and the local summary sidecar (TDD-0011). The
     * heart-rate sidecar and the sync status have their own lifecycle and are deleted by their owners.
     */
    fun delete(activityId: String) {
        val path = pathFor(activityId)
        if (SystemFileSystem.exists(path)) SystemFileSystem.delete(path)
        deleteLocalSummary(activityId)
        val marker = pathForSimulated(activityId)
        if (SystemFileSystem.exists(marker)) SystemFileSystem.delete(marker)
        val drops = pathForDrops(activityId)
        if (SystemFileSystem.exists(drops)) SystemFileSystem.delete(drops)
    }

    // --- Dropped-input counters, local only: `<id>.drops.json`. Not part of the raw file and never uploaded.

    /**
     * Writes what the recorder could not use so far for this activity (F5), so a kill does not lose the count.
     * Atomic (a temporary file and a rename). A counter that cannot be written is a counter that is behind: the
     * activity itself is intact, and the failure must not be the reason a fix is lost.
     */
    fun writeDroppedInputs(
        activityId: String,
        counts: Map<DroppedInputReason, Int>,
    ) {
        val target = pathForDrops(activityId)
        val temp = Path(directory, "$activityId$DROPS_FILE_SUFFIX.tmp")
        try {
            SystemFileSystem.sink(temp, append = false).buffered().use { sink ->
                sink.writeString(json.encodeToString(dropsSerializer, counts))
            }
            SystemFileSystem.atomicMove(temp, target)
        } catch (e: Exception) {
            if (SystemFileSystem.exists(temp)) SystemFileSystem.delete(temp)
        }
    }

    /** The counters written by [writeDroppedInputs]; empty when there are none or the file cannot be read. */
    fun readDroppedInputs(activityId: String): Map<DroppedInputReason, Int> {
        val path = pathForDrops(activityId)
        if (!SystemFileSystem.exists(path)) return emptyMap()
        return try {
            json.decodeFromString(dropsSerializer, SystemFileSystem.source(path).buffered().use { it.readString() })
        } catch (e: Exception) {
            emptyMap()
        }
    }

    // --- Local summary sidecar (TDD-0011): `<id>.summary.json`, the numbers of an activity on this device.

    /**
     * Writes the local summary of an activity, next to its file.
     *
     * The write is atomic (a temporary file and a rename), so a kill leaves the previous summary, never half
     * a JSON. A summary that cannot be written is a summary that is missing: the activity itself is intact.
     */
    fun writeLocalSummary(summary: LocalActivitySummary) {
        val target = pathForLocalSummary(summary.activityId)
        val temp = Path(directory, "${summary.activityId}$SUMMARY_FILE_SUFFIX.tmp")
        try {
            SystemFileSystem.sink(temp, append = false).buffered().use { sink ->
                sink.writeString(json.encodeToString(LocalActivitySummary.serializer(), summary))
            }
            SystemFileSystem.atomicMove(temp, target)
        } catch (e: Exception) {
            // A cache of derived data must never fail the activity that produced it.
            if (SystemFileSystem.exists(temp)) SystemFileSystem.delete(temp)
        }
    }

    /** The local summary of an activity, or null when there is none (or it cannot be read). */
    fun readLocalSummary(activityId: String): LocalActivitySummary? {
        val path = pathForLocalSummary(activityId)
        if (!SystemFileSystem.exists(path)) return null
        return try {
            json.decodeFromString(
                LocalActivitySummary.serializer(),
                SystemFileSystem.source(path).buffered().use { it.readString() },
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Throws the local summary of an activity away. */
    fun deleteLocalSummary(activityId: String) {
        val path = pathForLocalSummary(activityId)
        if (SystemFileSystem.exists(path)) SystemFileSystem.delete(path)
    }

    /** The size of the files of an activity on this device, in bytes. */
    fun localSize(activityId: String): Long = SystemFileSystem.metadataOrNull(pathFor(activityId))?.size ?: 0L

    /**
     * Writes the local summary of the activities that finished before this build existed (TDD-0011), and again the ones
     * computed with other versions of the metrics: the list never mixes two ways of measuring for long.
     *
     * @return how many summaries were written.
     */
    fun backfillLocalSummaries(limit: Int = 20): Int {
        var written = 0
        for (metadata in list().sortedByDescending { it.startedAtMs }) {
            if (written >= limit) break
            val current = readLocalSummary(metadata.activityId)
            if (current?.metricsAlgorithmVersion == METRICS_ALGORITHM_VERSION) continue
            if (lastStateOf(metadata.activityId) != ActivityState.COMPLETED) continue
            val summary = localSummaryOf(metadata.activityId) ?: continue
            writeLocalSummary(summary)
            written++
        }
        return written
    }

    // --- Heart-rate sidecar (ADR-0020/0021): `<id>.rr.jsonl`, own lifecycle (consent-gated, independently deletable).

    private fun pathForRr(activityId: String) = Path(directory, "$activityId$RR_FILE_SUFFIX")

    /**
     * Creates the sidecar's META line (formatVersion [RR_FORMAT_VERSION]) from the activity's own metadata, so the sidecar
     * says which activity it belongs to (ADR-0020). Overwrites an existing sidecar's META: the sidecar's
     * lifecycle is separate, but its header is always the activity it was recorded with.
     */
    fun createRrMetadata(metadata: ActivityMetadata) {
        SystemFileSystem.sink(pathForRr(metadata.activityId), append = false).buffered().use { sink ->
            sink.writeString(
                META_PREFIX +
                    json.encodeToString(
                        ActivityMetadata.serializer(),
                        metadata.copy(formatVersion = RR_FORMAT_VERSION),
                    ) +
                    "\n",
            )
        }
    }

    /**
     * Creates the sidecar's META line only when the sidecar does not have one yet: the first RR interval of
     * an activity must not land in a file without a header (the reader would not know what it belongs to).
     * Returns true when the header was written.
     */
    fun ensureRrMetadata(metadata: ActivityMetadata): Boolean {
        if (rrMetadataOf(metadata.activityId) != null) return false
        createRrMetadata(metadata)
        return true
    }

    /** Whether the sidecar of [activityId] exists: the caller writes its header before the first interval. */
    fun hasRr(activityId: String): Boolean = SystemFileSystem.exists(pathForRr(activityId))

    /** Appends one raw RR interval to the sidecar (flushed before return — F3). */
    fun appendRrInterval(
        activityId: String,
        rr: RrInterval,
    ) = appendLineRr(activityId, RR_PREFIX + json.encodeToString(RrInterval.serializer(), rr))

    private fun appendLineRr(
        activityId: String,
        line: String,
    ) {
        SystemFileSystem.sink(pathForRr(activityId), append = true).buffered().use { sink ->
            sink.writeString(line)
            sink.writeString("\n")
        }
    }

    /** Sidecar metadata, or null when no sidecar exists. `formatVersion` absent decodes to 1. */
    fun rrMetadataOf(activityId: String): ActivityMetadata? {
        val path = pathForRr(activityId)
        if (!SystemFileSystem.exists(path)) return null
        return SystemFileSystem.source(path).buffered().use { source ->
            val line = source.readLine() ?: return@use null
            if (!line.startsWith(META_PREFIX)) return@use null
            try {
                json.decodeFromString(ActivityMetadata.serializer(), line.removePrefix(META_PREFIX))
            } catch (e: SerializationException) {
                null
            }
        }
    }

    /** The whole sidecar of [activityId], exactly as stored: what sync uploads for RR. */
    fun readRrRaw(activityId: String): ByteArray =
        SystemFileSystem.source(pathForRr(activityId)).buffered().use { it.readByteArray() }

    /** Streams every record of the sidecar after the META line, in file order; bounded memory. */
    fun forEachRrRecord(
        activityId: String,
        onLoss: (RecordLossReason) -> Unit = {},
        action: (RrInterval) -> Unit,
    ) {
        val path = pathForRr(activityId)
        if (!SystemFileSystem.exists(path)) return
        SystemFileSystem.source(path).buffered().use { source ->
            source.readLine() // META line
            while (true) {
                val line = source.readLine() ?: break
                if (!line.startsWith(RR_PREFIX)) {
                    onLoss(RecordLossReason.UNKNOWN_RECORD_TYPE)
                    continue
                }
                val rr =
                    try {
                        json.decodeFromString(RrInterval.serializer(), line.removePrefix(RR_PREFIX))
                    } catch (e: IllegalArgumentException) {
                        // SerializationException is one: a cut line and a value out of range are told apart.
                        onLoss(lossOf(e))
                        continue
                    }
                action(rr)
            }
        }
    }

    /** Deletes the RR sidecar (consent revocation, ADR-0021). No-op when absent. */
    fun deleteRr(activityId: String) {
        val path = pathForRr(activityId)
        if (SystemFileSystem.exists(path)) SystemFileSystem.delete(path)
    }

    // --- Simulated data: `<id>.simulated`. A file of its own, because the sensor says it only once it is connected.

    private fun pathForSimulated(activityId: String) = Path(directory, "$activityId$SIMULATED_FILE_SUFFIX")

    /**
     * Marks an activity whose sensor makes its signals up: its numbers are not measurements. It never throws: it is
     * called from a Bluetooth callback.
     */
    fun markSimulated(activityId: String) {
        try {
            SystemFileSystem.sink(pathForSimulated(activityId)).buffered().use {
                it.writeString(SIMULATED_HARDWARE_REVISION)
            }
        } catch (_: IOException) {
            // A full disk refuses the samples too: the recording already reports it.
        }
    }

    fun isSimulated(activityId: String): Boolean = SystemFileSystem.exists(pathForSimulated(activityId))

    // --- Synapse band sidecars (ADR-0030): `<id>.synapse.bin`, `<id>.synapse-raw.bin`; own lifecycle, consent-gated.

    private fun pathForSynapse(
        activityId: String,
        kind: SynapseSidecarKind,
    ) = Path(directory, "$activityId${kind.fileSuffix}")

    /**
     * Appends one record. Returns false, and writes nothing, when the file would pass the cap of its kind: a
     * recording that long is cut at the cap and not refused whole by the server.
     */
    fun appendSynapse(
        activityId: String,
        kind: SynapseSidecarKind,
        record: ByteArray,
    ): Boolean {
        val path = pathForSynapse(activityId, kind)
        val size = SystemFileSystem.metadataOrNull(path)?.size ?: 0L
        if (size + record.size > kind.maxBytes) return false
        SystemFileSystem.sink(path, append = true).buffered().use { it.write(record) }
        return true
    }

    /** The sink of iOS, which does not count what it loses yet. An overload: Swift does not see default arguments. */
    fun synapseSink(
        activityId: String,
        kind: SynapseSidecarKind,
    ): SynapseSidecarSink = synapseSink(activityId, kind) {}

    /**
     * Where a [dev.averyn.sensors.SynapseRecorder] writes one kind of this activity's sidecar. It never throws: it is
     * called from a Bluetooth callback, where an exception would end the process and the recording with it. A record
     * that is not stored is reported to [onDropped].
     *
     * A write that failed halfway leaves a cut record, and the next one would be read as its rest: from there on
     * nothing more is written, and every record is counted.
     */
    fun synapseSink(
        activityId: String,
        kind: SynapseSidecarKind,
        onDropped: (DroppedInputReason) -> Unit,
    ): SynapseSidecarSink {
        val path = pathForSynapse(activityId, kind)

        fun size() = SystemFileSystem.metadataOrNull(path)?.size ?: 0L
        var torn = false
        return SynapseSidecarSink { record ->
            val before = size()
            try {
                if (torn) {
                    onDropped(DroppedInputReason.STORAGE_WRITE_FAILED)
                } else if (!appendSynapse(activityId, kind, record)) {
                    onDropped(DroppedInputReason.BAND_FILE_FULL)
                }
            } catch (_: IOException) {
                torn = size() != before
                onDropped(DroppedInputReason.STORAGE_WRITE_FAILED)
            }
        }
    }

    /** Whether the activity has a non-empty sidecar of this kind. */
    fun hasSynapse(
        activityId: String,
        kind: SynapseSidecarKind,
    ): Boolean = (SystemFileSystem.metadataOrNull(pathForSynapse(activityId, kind))?.size ?: 0L) > 0L

    fun readSynapse(
        activityId: String,
        kind: SynapseSidecarKind,
    ): ByteArray = SystemFileSystem.source(pathForSynapse(activityId, kind)).buffered().use { it.readByteArray() }

    /** Deletes a sidecar (consent revoked, or the server deleted its copy). No-op when absent. */
    fun deleteSynapse(
        activityId: String,
        kind: SynapseSidecarKind,
    ) {
        val path = pathForSynapse(activityId, kind)
        if (SystemFileSystem.exists(path)) SystemFileSystem.delete(path)
    }

    /**
     * Deletes what the withdrawn [scopes] cover on this phone (ADR-0021, ADR-0043): the whole file of a scope that has
     * one, and only the fields of a scope that covers some of the band's frames ([maskSynapse]). The activity being
     * recorded, [liveId], keeps its frames for now, because the band is still writing them: true when it has some to
     * mask, and the caller does it when the activity ends.
     */
    fun eraseWithdrawn(
        scopes: Set<String>,
        liveId: String?,
    ): Boolean {
        var liveWaits = false
        for (id in activityIds()) {
            if ("rr_recording" in scopes) deleteRr(id)
            if ("signal_quality" in scopes) deleteSynapse(id, SynapseSidecarKind.FEATURES)
            if ("raw_signals" in scopes) deleteSynapse(id, SynapseSidecarKind.RAW)
            if (scopes.none { it in FIELD_SCOPES } || !hasSynapse(id, SynapseSidecarKind.FEATURES)) continue
            if (id == liveId) liveWaits = true else maskSynapse(id, scopes)
        }
        return liveWaits
    }

    /**
     * Sets the fields the withdrawn [scopes] cover to "not available" in every stored frame, as the server does.
     * Atomic: a kill leaves the old file, and the caller has not forgotten the withdrawal yet.
     */
    fun maskSynapse(
        activityId: String,
        scopes: Set<String>,
    ) {
        val kind = SynapseSidecarKind.FEATURES
        if (!hasSynapse(activityId, kind)) return
        val temp = Path(directory, "$activityId${kind.fileSuffix}.tmp")
        val masked = maskedFeatureSidecar(readSynapse(activityId, kind), scopes)
        SystemFileSystem.sink(temp, append = false).buffered().use { it.write(masked) }
        SystemFileSystem.atomicMove(temp, pathForSynapse(activityId, kind))
    }
}

/** A feature sidecar with the fields the [withheld] scopes cover set to "not available". */
internal fun maskedFeatureSidecar(
    sidecar: ByteArray,
    withheld: Set<String>,
): ByteArray {
    val kept =
        SynapseConsents(
            rrRecording = "rr_recording" !in withheld,
            hrvAnalysis = "hrv_analysis" !in withheld,
            stressMonitoring = "stress_monitoring" !in withheld,
        )
    val out = Buffer()
    for (record in readSynapseSidecar(sidecar).records) {
        out.write(encodeSynapseSidecarRecord(record.receivedNanos, maskSynapseFeatureFrame(record.frame, kept)))
    }
    return out.readByteArray()
}
