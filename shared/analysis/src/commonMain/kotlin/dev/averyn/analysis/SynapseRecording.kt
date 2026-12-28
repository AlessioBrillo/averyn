package dev.averyn.analysis

import dev.averyn.api.SynapseChannelDto
import dev.averyn.api.SynapseGapDto
import dev.averyn.api.SynapseRawDto
import dev.averyn.api.SynapseRawStreamDto
import dev.averyn.api.SynapseSegmentDto
import dev.averyn.api.SynapseWindowDto
import dev.averyn.sensors.SYNAPSE_STREAMS
import dev.averyn.sensors.SynapseRawOutcome
import dev.averyn.sensors.SynapseRawSession
import dev.averyn.sensors.SynapseRawStream
import dev.averyn.sensors.SynapseStreamInfo
import dev.averyn.sensors.forEachSynapseRecord
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * A raw sidecar read once, ready to be windowed (ADR-0030, level L1R).
 *
 * The file stays verbatim in the object store; this is a derived view of it. Samples are grouped in **segments**: a
 * stretch of one stream with no hole in it. A lost frame, samples the band says it dropped, and a restart of the band
 * each end a segment and start the next one, anchored on the phone's clock at the first frame after the hole: the line
 * is never drawn across a gap, and the gap is reported with its reason. The band's own clock only places samples
 * *within* a frame; it never overrides the phone's (ADR-0030).
 *
 * ponytail: the anchor is the phone's reception time of the segment's first frame minus the frame's own duration, so
 * the BLE latency (tens of ms) is inside the anchor, and the clock drift between phone and band is not modelled.
 * Measure both on a real band before trusting a time axis finer than that.
 */
class SynapseRecording private constructor(
    private val streams: Map<SynapseRawStream, StreamData>,
    val invalidFrames: Map<String, Int>,
    val durationMs: Long,
) {
    /** One contiguous stretch of one stream. Values are wire integers, channel-minor. */
    private class Segment(
        val startMs: Double,
        val channels: Int,
        val rateHz: Int,
    ) {
        /** Empty when the stream was only counted ([read]). */
        val values = IntList()
        var samples = 0
        val endMs: Double get() = startMs + samples * 1000.0 / rateHz
        private val finest by lazy { Level.of(values, channels) }

        /** Level `k` summarises `10^k` samples per bucket; level 0 is the signal. Built when first asked for. */
        fun level(k: Int): Level {
            var level = finest
            repeat(k) { level = level.coarser }
            return level
        }
    }

    /** Per-channel minimum and maximum of every bucket, in wire integers; [NOT_AVAILABLE] where there is no value. */
    private class Level(
        val min: Array<IntArray>,
        val max: Array<IntArray>,
    ) {
        val buckets: Int get() = min[0].size

        /** Ten buckets in one. `lazy` because two requests of a server can ask for it at once. */
        val coarser: Level by lazy { summarised() }

        private fun summarised(): Level {
            val n = (buckets + 9) / 10
            val lo = Array(min.size) { IntArray(n) }
            val hi = Array(min.size) { IntArray(n) }
            for (c in min.indices) {
                for (b in 0 until n) {
                    var l = Int.MAX_VALUE
                    var h = Int.MIN_VALUE
                    for (i in b * 10 until min(buckets, b * 10 + 10)) {
                        if (min[c][i] == NOT_AVAILABLE) continue
                        l = min(l, min[c][i])
                        h = max(h, max[c][i])
                    }
                    val empty = l == Int.MAX_VALUE
                    lo[c][b] = if (empty) NOT_AVAILABLE else l
                    hi[c][b] = if (empty) NOT_AVAILABLE else h
                }
            }
            return Level(lo, hi)
        }

        companion object {
            fun of(
                values: IntList,
                channels: Int,
            ): Level {
                val n = values.size / channels
                val a = Array(channels) { c -> IntArray(n) { values[it * channels + c] } }
                return Level(a, a)
            }
        }
    }

    private class StreamData(
        val info: SynapseStreamInfo,
        val kept: Boolean,
        val segments: MutableList<Segment> = mutableListOf(),
        val gaps: MutableList<SynapseGapDto> = mutableListOf(),
        var frames: Int = 0,
        var values: Long = 0,
        var lostFrames: Int = 0,
        var deviceDropped: Int = 0,
        var restarts: Int = 0,
        var outOfOrder: Int = 0,
        var modelPowerFrames: Int = 0,
    ) {
        fun startMs(): Long = segments.firstOrNull()?.let { it.startMs.toLong() } ?: 0L

        fun endMs(): Long = segments.lastOrNull()?.let { it.endMs.toLong() } ?: 0L
    }

    /** What was recorded, stream by stream. */
    fun summary(): SynapseRawDto =
        SynapseRawDto(
            durationMs = durationMs,
            streams =
                streams.values.map { s ->
                    SynapseRawStreamDto(
                        stream = s.info.stream.wireName,
                        rateHz = s.info.rateHz,
                        channels = channelsOf(s.info),
                        frames = s.frames,
                        values = s.values,
                        lostFrames = s.lostFrames,
                        deviceDropped = s.deviceDropped,
                        restarts = s.restarts,
                        outOfOrder = s.outOfOrder,
                        modelPowerFrames = s.modelPowerFrames,
                        startMs = s.startMs(),
                        endMs = s.endMs(),
                        gaps = s.gaps,
                    )
                },
            invalidFrames = invalidFrames,
        )

    /**
     * The part of [stream] between [fromMs] and [toMs] (milliseconds since the recording began), at the finest level
     * that keeps each segment under [maxPoints] buckets. Values are in the contract's display unit. Null for a stream
     * that was not recorded, or was only counted.
     */
    fun window(
        stream: SynapseRawStream,
        fromMs: Long,
        toMs: Long,
        maxPoints: Int,
    ): SynapseWindowDto? {
        val data = streams[stream]?.takeIf { it.kept } ?: return null
        val info = data.info
        val scale = info.displayPerWire
        val segments =
            data.segments.mapNotNull { seg ->
                val from = max(fromMs.toDouble(), seg.startMs)
                val to = min(toMs.toDouble(), seg.endMs)
                if (to <= from) return@mapNotNull null
                val first = ((from - seg.startMs) * seg.rateHz / 1000.0).toInt().coerceIn(0, seg.samples - 1)
                val last = ceil((to - seg.startMs) * seg.rateHz / 1000.0).toInt().coerceIn(first + 1, seg.samples)
                var k = 0
                var size = 1
                while (ceil((last - first).toDouble() / size) > maxPoints) {
                    k++
                    size *= 10
                }
                val level = seg.level(k)
                val b0 = first / size
                val b1 = min(level.buckets, ceil(last.toDouble() / size).toInt())
                SynapseSegmentDto(
                    t0Ms = seg.startMs + b0 * size * 1000.0 / seg.rateHz,
                    bucketMs = size * 1000.0 / seg.rateHz,
                    bucketSamples = size,
                    min = List(seg.channels) { c -> (b0 until b1).map { display(level.min[c][it], scale) } },
                    max = List(seg.channels) { c -> (b0 until b1).map { display(level.max[c][it], scale) } },
                )
            }
        return SynapseWindowDto(
            stream = stream.wireName,
            fromMs = fromMs,
            toMs = toMs,
            channels = channelsOf(info),
            segments = segments,
            gaps = data.gaps.filter { it.tMs + it.durMs >= fromMs && it.tMs <= toMs },
        )
    }

    /** The beats of the ECG, stretch by stretch; empty when the ECG was not recorded or only counted. */
    fun ecgBeats(): List<BeatStretch> {
        val ecg = streams[SynapseRawStream.ECG]?.takeIf { it.kept } ?: return emptyList()
        return ecg.segments.map { s ->
            val samples = DoubleArray(s.samples) { s.values[it * s.channels].toDouble() }
            val beats = rPeaks(samples, s.rateHz)
            BeatStretch(s.startMs, s.endMs, DoubleArray(beats.size) { s.startMs + beats[it] * 1000.0 / s.rateHz })
        }
    }

    /** The spread of the acceleration between two instants, in mg; null when it was not recorded there. */
    fun motionMg(
        fromMs: Long,
        toMs: Long,
    ): Double? {
        val acc = streams[SynapseRawStream.ACC]?.takeIf { it.kept } ?: return null
        val norms = mutableListOf<Double>()
        for (s in acc.segments) {
            for (i in 0 until s.samples) {
                val at = s.startMs + i * 1000.0 / s.rateHz
                if (at < fromMs || at >= toMs) continue
                norms +=
                    sqrt(
                        (0 until s.channels).sumOf { (s.values[i * s.channels + it] * acc.info.displayPerWire).pow(2) },
                    )
            }
        }
        if (norms.isEmpty()) return null
        val mean = norms.average()
        return sqrt(norms.sumOf { (it - mean).pow(2) } / norms.size)
    }

    companion object {
        /** A value the band marked "not available": out of the buckets, and null on the way out. */
        private const val NOT_AVAILABLE = Int.MIN_VALUE

        private fun display(
            wire: Int,
            scale: Double,
        ): Double? = if (wire == NOT_AVAILABLE) null else wire * scale

        private fun channelsOf(info: SynapseStreamInfo) =
            info.channelNames.indices.map { SynapseChannelDto(info.channelNames[it], info.channelUnits[it]) }

        /**
         * Reads a raw sidecar. Never throws on a damaged file: a cut tail is ignored, a refused frame is counted in
         * [invalidFrames], and a stream the contract does not describe for display (TEMP, SYNC) is counted but not shown.
         *
         * [keep] names the streams whose samples are held in memory, all of them when null. A phone keeps the one it
         * draws, or none for the [summary] alone: five hours of ECG are 40 MB, and all the streams are much more.
         */
        fun read(
            sidecar: ByteArray,
            keep: Set<SynapseRawStream>? = null,
        ): SynapseRecording {
            val session = SynapseRawSession()
            val data = linkedMapOf<SynapseRawStream, StreamData>()
            var lastMs = 0L
            forEachSynapseRecord(sidecar) { receivedNanos, frame ->
                val receivedMs = receivedNanos / 1_000_000
                lastMs = max(lastMs, receivedMs)
                val outcome = session.onFrame(frame)
                if (outcome !is SynapseRawOutcome.Accepted) return@forEachSynapseRecord
                val header = outcome.header
                val info = SYNAPSE_STREAMS[header.stream] ?: return@forEachSynapseRecord
                val s = data.getOrPut(header.stream) { StreamData(info, keep == null || header.stream in keep) }
                val samples = header.valueCount / info.channels
                val frameMs = samples * 1000.0 / info.rateHz
                val startMs = receivedMs - frameMs
                val current = s.segments.lastOrNull()
                val reason =
                    when {
                        current == null -> null
                        outcome.restart -> "restart"
                        outcome.reconnect -> "reconnect"
                        outcome.missed > 0 -> "lost_frames"
                        header.dropped > 0 -> "device_dropped"
                        else -> null
                    }
                if (current == null || reason != null) {
                    if (current != null) {
                        val count =
                            when (reason) {
                                "lost_frames" -> outcome.missed
                                "device_dropped" -> header.dropped
                                else -> 1
                            }
                        val from = current.endMs
                        val length = max(0L, (startMs - from).toLong())
                        s.gaps += SynapseGapDto(from.toLong(), length, reason!!, count)
                    }
                    s.segments += Segment(startMs, info.channels, info.rateHz)
                }
                val seg = s.segments.last()
                // The contract sends -1 on the POWER battery channel when the rail is not a LiPo cell (USB).
                val battery = if (header.stream == SynapseRawStream.POWER) info.channelNames.indexOf("battery") else -1
                seg.samples += samples
                if (s.kept) {
                    outcome.values.forEachIndexed { i, v ->
                        seg.values.add(if (i % info.channels == battery && v < 0) NOT_AVAILABLE else v)
                    }
                }
                s.frames++
                s.values += header.valueCount
                s.deviceDropped += header.dropped
            }
            for ((stream, summary) in session.streams) {
                val s = data[stream] ?: continue
                s.lostFrames = summary.lostFrames
                s.restarts = summary.restarts
                s.outOfOrder = summary.outOfOrder
                s.modelPowerFrames = summary.modelPowerFrames
            }
            return SynapseRecording(data, session.invalidFrames.mapKeys { it.key.wireName }, lastMs)
        }
    }
}

/** A growable list of ints without boxing: a 500 Hz stream is millions of them. */
private class IntList {
    private var data = IntArray(1024)
    var size = 0
        private set

    fun add(v: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }

    operator fun get(i: Int): Int = data[i]
}
