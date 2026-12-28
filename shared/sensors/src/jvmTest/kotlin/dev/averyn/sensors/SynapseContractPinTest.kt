package dev.averyn.sensors

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The contract files of the device repository (`SYNAPSE-24` MVP-3.6, contract 2.6), vendored here and
 * pinned by checksum so that a change of the contract is a decision and not an accident (ADR-0030). The constants
 * of this module are compared with the vendored JSON: a UUID, a size or a unit that drifts fails the build.
 *
 * To re-pin: copy the files from the device repository (LF line endings, which its `.gitattributes` enforces),
 * update the hashes below and make the parser changes in the same pull request, paired with the device repository.
 */
class SynapseContractPinTest {
    private val pinned =
        mapOf(
            // Retired, byte-identical: kept only because the research service UUIDs live in it, not in v2.
            "gatt_v1.json" to "0c6b9e38fccbf5510ea82741ed5b40c2b2338ce08fe47a7e5655f75a6b0688a9",
            "gatt_v2.json" to "4ea8204bf69f0ec2f4401ab4519dfd0866ed4d0463a47550099cc9d9fe56f0aa",
            "raw_frame_v1.json" to "58f8984ba9239ac53a12323ae3fa815679bf4f972a4c846b1396b01ffef57e6c",
            "consumer_v2_vectors.json" to "f65207da714f66e30650d41bcf576665766231697ea8f2d5a853dd98a1abdbf9",
            "raw_frame_vectors_v1.json" to "cd1f5362a8a7de619a3fcd9f697dac18fd0f59e306afb6653260332bd210ef7e",
            "band_scenarios_v1.json" to "7c5748855a9b43c3a8990a69f031336c758b14e8cd5c8702bcff0b090a6b3697",
            "session_60s.expected.json" to "987673e2207a4ee6c108325ff266034778861569130f9f990e00b032aa639287",
            "session_60s.synapse.bin" to "04182ed2eaba73ec5b0f66016386e9bb86b495ffd40d947567f2bd55db430403",
            "session_60s.synapse-raw.bin" to "1a9443c5e6c18bdd851b7fe8ccfbe678e3898a145cd7032d79a22b8d666cbd4d",
        )

    private fun bytes(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/synapse/$name")) { "missing $name" }.readBytes()

    private val gatt: JsonObject = Json.parseToJsonElement(bytes("gatt_v2.json").toString(Charsets.UTF_8)).jsonObject

    @Test
    fun theVendoredFilesAreTheOnesPinned() {
        for ((name, sha) in pinned) {
            val actual = MessageDigest.getInstance("SHA-256").digest(bytes(name)).joinToString("") { "%02x".format(it) }
            assertEquals(sha, actual, "$name changed: re-pin it on purpose (ADR-0030), with the parser change")
        }
    }

    @Test
    fun theVendoredContractIsTheOnePinned() {
        assertEquals("2.6", gatt.getValue("version").jsonPrimitive.content)
    }

    /** Since 2.3 the research UUIDs live in gatt_v2 too; for the streams it knows, the retired gatt_v1 copy must keep agreeing with them. */
    @Test
    fun theResearchServiceOfV2IsTheOneOfTheRetiredV1() {
        val v2 = gatt.getValue("research_service").jsonObject
        assertEquals(
            SYNAPSE_RESEARCH_SERVICE_UUID,
            v2
                .getValue("service")
                .jsonPrimitive.content
                .lowercase(),
        )
        val chars = v2.getValue("characteristics").jsonObject
        val byName =
            mapOf(
                "ecg" to SynapseRawStream.ECG,
                "ppg" to SynapseRawStream.PPG,
                "acc" to SynapseRawStream.ACC,
                "gyro" to SynapseRawStream.GYRO,
                "mag" to SynapseRawStream.MAG,
                "power" to SynapseRawStream.POWER,
                "ppg_green" to SynapseRawStream.PPG_GREEN,
            )
        for ((name, stream) in byName) {
            assertEquals(
                chars
                    .getValue(name)
                    .jsonPrimitive.content
                    .lowercase(),
                SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS.getValue(stream),
                "$name characteristic",
            )
        }
    }

    @Test
    fun theRawFrameFlagBitsAreTheContractsOwn() {
        val raw = Json.parseToJsonElement(bytes("raw_frame_v1.json").toString(Charsets.UTF_8)).jsonObject
        val bits = raw.getValue("flag_bits").jsonObject.mapValues { it.value.jsonPrimitive.int }
        assertEquals(mapOf("ts_epoch_wrapped" to 0, "power_is_model" to 1, "link_start" to 2), bits)
        assertEquals(1 shl bits.getValue("ts_epoch_wrapped"), SYNAPSE_RAW_FLAG_TS_EPOCH_WRAPPED)
        assertEquals(1 shl bits.getValue("power_is_model"), SYNAPSE_RAW_FLAG_POWER_IS_MODEL)
    }

    @Test
    fun theUuidsAreTheContractsOwn() {
        assertEquals(gatt.getValue("service").jsonPrimitive.content, SYNAPSE_CONSUMER_SERVICE_UUID)
        val chars = gatt.getValue("characteristics").jsonObject
        assertEquals(chars.getValue("feature").jsonPrimitive.content, SYNAPSE_FEATURE_CHARACTERISTIC_UUID)
        assertEquals(chars.getValue("status").jsonPrimitive.content, SYNAPSE_STATUS_CHARACTERISTIC_UUID)
        assertEquals(
            chars.getValue("stream_metadata").jsonPrimitive.content,
            SYNAPSE_STREAM_METADATA_CHARACTERISTIC_UUID,
        )
        assertEquals(chars.getValue("control_point").jsonPrimitive.content, SYNAPSE_CONTROL_POINT_CHARACTERISTIC_UUID)
    }

    @Test
    fun theResearchUuidsAreTheContractsOwn() {
        val research =
            Json
                .parseToJsonElement(
                    bytes("gatt_v1.json").toString(Charsets.UTF_8),
                ).jsonObject
                .getValue("services")
                .jsonObject
                .getValue("research")
                .jsonObject
        assertEquals(
            research
                .getValue("uuid")
                .jsonPrimitive.content
                .lowercase(),
            SYNAPSE_RESEARCH_SERVICE_UUID,
        )
        val chars = research.getValue("characteristics").jsonObject
        val byName =
            mapOf(
                "ECG" to SynapseRawStream.ECG,
                "PPG" to SynapseRawStream.PPG,
                "ACC" to SynapseRawStream.ACC,
                "GYRO" to SynapseRawStream.GYRO,
                "MAG" to SynapseRawStream.MAG,
                "POWER" to SynapseRawStream.POWER,
            )
        for ((name, stream) in byName) {
            assertEquals(
                chars
                    .getValue(name)
                    .jsonPrimitive.content
                    .lowercase(),
                SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS.getValue(stream),
                "$name characteristic",
            )
        }
        // PPG_GREEN came with 2.5: the retired v1 never had it, theResearchServiceOfV2 covers it.
        assertEquals(byName.keys.size + 1, SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS.size)
    }

    @Test
    fun theSizesAndTheMtuFloorsFollowFromTheContract() {
        assertEquals(
            gatt
                .getValue("feature")
                .jsonObject
                .getValue("bytes")
                .jsonPrimitive.int,
            SYNAPSE_FEATURE_FRAME_BYTES,
        )
        assertEquals(
            gatt
                .getValue("status")
                .jsonObject
                .getValue("bytes")
                .jsonPrimitive.int,
            SYNAPSE_STATUS_BYTES,
        )
        assertEquals(SYNAPSE_FEATURE_FRAME_BYTES + 3, SYNAPSE_FEATURE_MIN_MTU)
        assertEquals(SYNAPSE_STATUS_BYTES + 3, SYNAPSE_STATUS_MIN_MTU)
        assertEquals(
            gatt
                .getValue("feature")
                .jsonObject
                .getValue("version")
                .jsonPrimitive.int,
            SYNAPSE_FEATURE_FRAME_VERSION,
        )
        assertEquals(
            gatt
                .getValue("status")
                .jsonObject
                .getValue("version")
                .jsonPrimitive.int,
            SYNAPSE_STATUS_VERSION,
        )
        assertEquals(
            gatt
                .getValue("feature")
                .jsonObject
                .getValue("rate_max_hz")
                .jsonPrimitive.int,
            SYNAPSE_FEATURE_RATE_MAX_HZ,
        )
    }

    @Test
    fun theFeatureFieldsSitWhereTheParserReadsThem() {
        val offsets =
            gatt
                .getValue("feature")
                .jsonObject
                .getValue("fields")
                .jsonArray
                .associate {
                    it.jsonObject
                        .getValue("name")
                        .jsonPrimitive.content to
                        it.jsonObject
                            .getValue("offset")
                            .jsonPrimitive.int
                }
        // The offsets used in parseSynapseFeatureFrame, by name.
        val used =
            mapOf(
                "version" to 0,
                "flags" to 1,
                "sequence" to 2,
                "t_dev_ms" to 4,
                "heart_rate_bpm" to 8,
                "rr_last" to 10,
                "rr_count" to 12,
                "ppg_sqi" to 13,
                "ecg_quality" to 14,
                "motion_level" to 15,
                "stress_level" to 16,
                "battery_pct" to 17,
                "temperature_c100" to 18,
                "rmssd_ms" to 20,
                "sdnn_ms" to 22,
                "sport_type" to 24,
                "sensor_health" to 25,
                "motion_artifact" to 26,
            )
        assertEquals(used, offsets)
    }

    @Test
    fun theStatusFieldsSitWhereTheParserReadsThem() {
        val offsets =
            gatt
                .getValue("status")
                .jsonObject
                .getValue("fields")
                .jsonArray
                .associate {
                    it.jsonObject
                        .getValue("name")
                        .jsonPrimitive.content to
                        it.jsonObject
                            .getValue("offset")
                            .jsonPrimitive.int
                }
        val used =
            mapOf(
                "version" to 0,
                "tier" to 1,
                "sensor_health" to 2,
                "flags" to 3,
                "mtu" to 4,
                "uptime_s" to 6,
                "epoch_wraps" to 10,
                "ring_overflow" to 12,
                "stale_samples" to 16,
                "dropped_frames" to 20,
                "read_errors" to 24,
                "fw_build" to 28,
                "ppg_skipped" to 32,
                "power_dropped" to 36,
            )
        assertEquals(used, offsets)
    }

    @Test
    fun theFlagsAndHealthBitsAreTheOnesTheParserTests() {
        val flags = gatt.getValue("flags").jsonObject.mapValues { it.value.jsonPrimitive.int }
        assertEquals(
            mapOf(
                "charging" to 0,
                "lead_off" to 1,
                "transmitting" to 2,
                "clock_wrapped" to 3,
                "link_start" to 4,
                "ecg_signal_absent" to 5,
            ),
            flags,
        )
        val health = gatt.getValue("sensor_health_bits").jsonObject.mapValues { it.value.jsonPrimitive.int }
        assertEquals(
            mapOf(
                "ecg" to SynapseHealth.ECG,
                "ppg" to SynapseHealth.PPG,
                "imu" to SynapseHealth.IMU,
                "temp" to SynapseHealth.TEMP,
                "power" to SynapseHealth.POWER,
            ).mapValues { Integer.numberOfTrailingZeros(it.value) },
            health,
        )
    }

    @Test
    fun theStreamTableIsTheContractsStreamTable() {
        val streams =
            gatt
                .getValue("stream_metadata")
                .jsonObject
                .getValue("streams")
                .jsonArray
        // TEMP and SYNC carry nothing for a user and are not in the contract's table either.
        assertEquals(streams.size, SYNAPSE_STREAMS.size)
        for (entry in streams) {
            val o = entry.jsonObject
            val stream = checkNotNull(SynapseRawStream.fromId(o.getValue("stream_id").jsonPrimitive.int))
            val info = checkNotNull(SYNAPSE_STREAMS[stream]) { "no table row for $stream" }
            assertEquals(o.getValue("name").jsonPrimitive.content, stream.wireName)
            assertEquals(o.getValue("rate_hz").jsonPrimitive.int, info.rateHz, "$stream rate")
            assertEquals(o.getValue("channels").jsonPrimitive.int, info.channels, "$stream channels")
            assertEquals(o.getValue("channel_names").jsonArray.map { it.jsonPrimitive.content }, info.channelNames)
            assertEquals(o.getValue("channel_units").jsonArray.map { it.jsonPrimitive.content }, info.channelUnits)
            assertEquals(o.getValue("display_unit").jsonPrimitive.content, info.displayUnit)
            assertEquals(
                o.getValue("display_per_wire").jsonPrimitive.double,
                info.displayPerWire,
                1e-12,
                "$stream scale",
            )
            assertEquals(o.getValue("format").jsonPrimitive.int, formatOf(stream).code, "$stream format")
        }
    }

    /** The format a stream travels in, from the contract's table; the parser reads the format from each header. */
    private fun formatOf(stream: SynapseRawStream): SynapseRawFormat =
        when (stream) {
            SynapseRawStream.PPG, SynapseRawStream.PPG_GREEN, SynapseRawStream.POWER -> SynapseRawFormat.S32
            else -> SynapseRawFormat.S16
        }

    @Test
    fun theControlPointIsTheContractsControlPoint() {
        val control = gatt.getValue("control_point").jsonObject
        val opcodes = control.getValue("opcodes").jsonObject.mapValues { it.value.jsonPrimitive.int }
        assertEquals(mapOf("start" to 1, "stop" to 2, "set_feature_rate" to 3, "set_time" to 4), opcodes)
        assertEquals(opcodes.getValue("start"), SynapseControl.start()[0].toInt())
        assertEquals(opcodes.getValue("stop"), SynapseControl.stop()[0].toInt())
        assertEquals(opcodes.getValue("set_feature_rate"), SynapseControl.setFeatureRate(1)[0].toInt())
        assertEquals(opcodes.getValue("set_time"), SynapseControl.setTime(SYNAPSE_SET_TIME_MIN_EPOCH_MS)[0].toInt())
        assertEquals(
            control
                .getValue("set_time_min_epoch_ms")
                .jsonPrimitive.content
                .toLong(),
            SYNAPSE_SET_TIME_MIN_EPOCH_MS,
        )
        val errors = control.getValue("errors").jsonObject.mapValues { it.value.jsonPrimitive.int }
        assertEquals(
            mapOf(
                "bad_opcode" to SynapseControlError.BAD_OPCODE,
                "bad_length" to SynapseControlError.BAD_LENGTH,
                "bad_argument" to SynapseControlError.BAD_ARGUMENT,
            ),
            errors,
        )
    }
}
