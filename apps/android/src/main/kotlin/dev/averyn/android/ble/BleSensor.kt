package dev.averyn.android.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import dev.averyn.android.bluetoothPermissions
import dev.averyn.android.scanNeedsLocationOn
import dev.averyn.sensors.HeartRateSample
import dev.averyn.sensors.ParseResult
import dev.averyn.sensors.RrInterval
import dev.averyn.sensors.SYNAPSE_CONSUMER_SERVICE_UUID
import dev.averyn.sensors.SYNAPSE_CONTROL_POINT_CHARACTERISTIC_UUID
import dev.averyn.sensors.SYNAPSE_FEATURE_CHARACTERISTIC_UUID
import dev.averyn.sensors.SYNAPSE_REQUESTED_MTU
import dev.averyn.sensors.SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS
import dev.averyn.sensors.SYNAPSE_RESEARCH_SERVICE_UUID
import dev.averyn.sensors.SensorAdapter
import dev.averyn.sensors.SynapseConsents
import dev.averyn.sensors.SynapseControl
import dev.averyn.sensors.SynapseFrameResult
import dev.averyn.sensors.SynapseProblem
import dev.averyn.sensors.SynapseRecorder
import dev.averyn.sensors.anyOfTheBand
import dev.averyn.sensors.parseHeartRateFrames
import dev.averyn.sensors.parseSynapseFeatureFrame
import dev.averyn.sensors.problems
import dev.averyn.sensors.synapseFeatureCharacteristics
import dev.averyn.sensors.synapseNotifyPlan
import dev.averyn.tracking.ActivityStore
import dev.averyn.tracking.DroppedInputReason
import dev.averyn.tracking.SIMULATED_HARDWARE_REVISION
import dev.averyn.tracking.SynapseSidecarKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

private val HEART_RATE_SERVICE = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
private val HEART_RATE_MEASUREMENT = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
private val BATTERY_SERVICE = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
private val BATTERY_LEVEL = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
private val DEVICE_INFORMATION = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
private val MAKER_NAME = UUID.fromString("00002a29-0000-1000-8000-00805f9b34fb")
private val MODEL_NUMBER = UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb")
private val FIRMWARE_REVISION = UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb")
private val HARDWARE_REVISION = UUID.fromString("00002a27-0000-1000-8000-00805f9b34fb")
private val ABOUT_CHARACTERISTICS = listOf(MAKER_NAME, MODEL_NUMBER, FIRMWARE_REVISION, HARDWARE_REVISION)

/** Longer than any name a sensor gives; what it sends ends up in a file, so it is cut. */
private const val ABOUT_MAX_CHARS = 40
private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
private val FEATURE = UUID.fromString(SYNAPSE_FEATURE_CHARACTERISTIC_UUID)
private val CONSUMER_SERVICE = UUID.fromString(SYNAPSE_CONSUMER_SERVICE_UUID)
private val RESEARCH_SERVICE = UUID.fromString(SYNAPSE_RESEARCH_SERVICE_UUID)

private const val SCAN_TIMEOUT_MS = 15_000L
private const val STEP_TIMEOUT_MS = 5_000L
private const val SERVICES_TIMEOUT_MS = 15_000L

/** Long enough for a person to read the request of the system and answer it. */
private const val PAIRING_TIMEOUT_MS = 45_000L

/** After this many failed connections in a row the heart rate alone is better than another try. */
private const val ATTEMPTS_FOR_THE_BAND = 2
private const val LOG_TAG = "BleSensor"

/** A sensor seen by a scan: what the list of the Sensors screen shows. */
data class FoundSensor(
    val sensor: ChosenSensor,
    val rssi: Int,
)

enum class SensorState { OFF, SEARCHING, CONNECTING, STREAMING, LOST }

data class SensorStatus(
    val state: SensorState = SensorState.OFF,
    /** The last heart rate received on this connection. */
    val bpm: Int? = null,
    val batteryPercent: Int? = null,
    /** What the last feature frame of a band said about the band itself; empty for a strap. */
    val problems: Set<SynapseProblem> = emptySet(),
    val charging: Boolean? = null,
    val temperatureCelsius: Double? = null,
    /** The phone is asking the band for the encrypted link its own signals need. */
    val pairing: Boolean = false,
    /** The band gives its heart rate only: it is not paired, or one of the two has forgotten the other. */
    val pairingFailed: Boolean = false,
)

/**
 * The one sensor the person chose, over BLE: a heart-rate strap, or a Synapse band. A band is a strap with more
 * services, so one class drives both, and what a band adds is set up only when the connected device has it:
 *
 * - the standard heart rate (`0x180D`) feeds the recording, whatever the device (ADR-0014, ADR-0020);
 * - the consumer service's feature and status notifications, and, under `raw_signals`, the research service's raw
 *   streams, go to a [SynapseRecorder], which writes the two sidecars of the activity under the person's consents
 *   (masking before the disk, ADR-0030);
 * - on every connection a band gets its wall clock and its raw streams are started or stopped to match the consent.
 *
 * What a band adds needs an encrypted link (contract 2.6): the phone pairs with it once, and only when the person has
 * given a consent for its signals. Without one, or when the pairing fails, the band is a strap.
 *
 * It connects to the device in [prefs] and to no other: with nothing chosen it does nothing, so the strap of a
 * stranger is never recorded. The device is looked for with a scan before each first connection: the address alone
 * does not say its type, and a scan result does.
 *
 * GATT allows one operation at a time ([GattStepper]). Connected while an activity records, or while the Sensors
 * screen tries the sensor ([startPreview]); never otherwise (TDD-0007).
 */
@SuppressLint("MissingPermission")
class BleSensor(
    private val context: Context,
    private val store: ActivityStore,
    private val prefs: SensorPrefs,
    /** The time since the start of the activity, read on the thread that calls [start]; null when nothing records. */
    private val sinceStartMs: () -> Long?,
) : SensorAdapter {
    private val bluetoothAdapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter

    @Volatile
    override var recordRrIntervals = false
    override val supportsRr: Boolean get() = true

    /** A sensor is chosen, the radio is on and the app may use it. */
    override val isAvailable: Boolean get() = prefs.chosen != null && canUseBluetooth

    val canUseBluetooth: Boolean
        get() = bluetoothAdapter?.isEnabled == true && hasBluetoothPermission() && !scanNeedsLocationOn(context)

    override var onSample: ((HeartRateSample) -> Unit)? = null
    override var onRrInterval: ((RrInterval) -> Unit)? = null

    /** A value of a frame the heart-rate model rejects: the caller counts it as a dropped input. */
    var onInvalid: (() -> Unit)? = null

    /** Something the band sent was received and could not be stored: the caller counts it with its reason. */
    var onDropped: ((DroppedInputReason) -> Unit)? = null

    private val mutableStatus = MutableStateFlow(SensorStatus())
    val status: StateFlow<SensorStatus> get() = mutableStatus

    /**
     * The consents in force, set by the application after each read of them. The recorder reads them before every
     * write, and nothing is subscribed without its grant (ADR-0026): `signal_quality` turns the feature and status
     * notifications on or off on the running connection, and `raw_signals` starts or stops the band's raw streams.
     */
    @Volatile
    var consents: SynapseConsents = SynapseConsents.NONE
        set(value) {
            val previous = field
            field = value
            val active = recorder ?: return // nothing records: the next connection reads them
            active.consents = value
            if (previous.signalQuality != value.signalQuality) setFeatureNotificationsAsync(value.signalQuality)
            if (previous.rawSignals && !value.rawSignals) writeControlAsync(SynapseControl.stop())
            if (!previous.rawSignals && value.rawSignals) startRawAsync()
        }

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val lock = Any()
    private var connectJob: Job? = null

    @Volatile
    private var currentGatt: BluetoothGatt? = null

    @Volatile
    private var stepper = GattStepper()

    /** Null while the Sensors screen only tries the sensor: nothing of it is stored. */
    @Volatile
    private var recorder: SynapseRecorder? = null

    @Volatile
    private var sessionId: String? = null

    @Volatile
    private var startNanos = 0L

    override suspend fun start(sessionId: String) {
        val startedNanos = SystemClock.elapsedRealtimeNanos() - (sinceStartMs() ?: 0L) * 1_000_000L
        synchronized(lock) {
            if (this.sessionId == sessionId && connectJob?.isActive == true) return
            closeLocked() // a preview, or the attempt that gave up
            // The sidecar is appended to, also after a restart of the process in the middle of the activity: its clock
            // counts from the start of the recording and must not jump back to zero.
            startNanos = startedNanos
            this.sessionId = sessionId
            recorder =
                SynapseRecorder(
                    store.synapseSink(sessionId, SynapseSidecarKind.FEATURES) { onDropped?.invoke(it) },
                    store.synapseSink(sessionId, SynapseSidecarKind.RAW) { onDropped?.invoke(it) },
                    consents,
                )
            launchLocked()
        }
    }

    /**
     * What a band sends while its signals are watched ([startPreview]), as (characteristic, bytes). A screen that is too
     * slow loses the oldest: nothing is stored here, and the view shows a hole.
     */
    private val mutableLive =
        MutableSharedFlow<Pair<String, ByteArray>>(
            extraBufferCapacity = 256,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val live: SharedFlow<Pair<String, ByteArray>> get() = mutableLive

    /** What a preview may subscribe to: nothing, unless the person opened the live signals. */
    private var watched = SynapseConsents.NONE

    /**
     * Connects to the chosen sensor and shows its heart rate in [status], storing nothing; with [signals] the band's
     * [live] frames too, under the consents in force (ADR-0030). Not during a recording.
     */
    fun startPreview(signals: Boolean = false) {
        synchronized(lock) {
            if (sessionId != null) return
            closeLocked()
            // Without the signals screen, the band's frames still say what is wrong with it; no raw stream is asked.
            watched = if (signals) consents else consents.copy(rawSignals = false)
            launchLocked()
        }
    }

    fun stopPreview() {
        synchronized(lock) {
            if (sessionId == null) closeLocked()
        }
    }

    override suspend fun stop() {
        synchronized(lock) {
            closeLocked()
            recorder = null
            sessionId = null
        }
    }

    private fun launchLocked() {
        val chosen = prefs.chosen
        if (chosen == null || !canUseBluetooth) return
        connectJob =
            scope.launch {
                try {
                    mutableStatus.value = SensorStatus(SensorState.SEARCHING)
                    val device = findChosen(chosen)
                    // Not found: the recording goes on without it, and the next start() looks again.
                    if (device == null) mutableStatus.value = SensorStatus(SensorState.LOST) else stayConnected(device)
                } catch (_: SecurityException) {
                    mutableStatus.value = SensorStatus(SensorState.LOST) // the permission was taken away meanwhile
                }
            }
    }

    private fun closeLocked() {
        connectJob?.cancel()
        connectJob = null
        currentGatt?.close()
        currentGatt = null
        mutableStatus.value = SensorStatus()
    }

    // --- Looking for sensors ---

    /**
     * Every strap and band in range, one emission per advertisement, while it is collected. A band is known by the
     * consumer service it advertises.
     */
    fun scan(): Flow<FoundSensor> = scanResults { found, _ -> found }

    private suspend fun findChosen(chosen: ChosenSensor): BluetoothDevice? =
        withTimeoutOrNull(SCAN_TIMEOUT_MS) {
            scanResults { found, device -> device.takeIf { found.sensor.address == chosen.address } }.first()
        }

    private fun <T : Any> scanResults(pick: (FoundSensor, BluetoothDevice) -> T?): Flow<T> =
        callbackFlow {
            val scanner = bluetoothAdapter?.bluetoothLeScanner
            if (scanner == null || !canUseBluetooth) {
                close()
                return@callbackFlow
            }
            val callback =
                object : ScanCallback() {
                    override fun onScanResult(
                        callbackType: Int,
                        result: ScanResult,
                    ) {
                        val isBand =
                            result.scanRecord
                                ?.serviceUuids
                                .orEmpty()
                                .any { it.uuid == CONSUMER_SERVICE }
                        val name = result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
                        val found = FoundSensor(ChosenSensor(result.device.address, name, isBand), result.rssi)
                        pick(found, result.device)?.let { trySend(it) }
                    }
                }
            val filters =
                listOf(HEART_RATE_SERVICE, CONSUMER_SERVICE).map {
                    ScanFilter.Builder().setServiceUuid(ParcelUuid(it)).build()
                }
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanner.startScan(filters, settings, callback)
            awaitClose { runCatching { scanner.stopScan(callback) } }
        }

    private fun hasBluetoothPermission(): Boolean =
        bluetoothPermissions().all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    // --- The connection ---

    /** What the callbacks of one connection attempt report; a late callback of an old attempt touches nothing new. */
    private inner class Link : BluetoothGattCallback() {
        val steps = GattStepper()
        val services = CompletableDeferred<Boolean>()
        val mtuAnswered = CompletableDeferred<Unit>()
        val disconnected = CompletableDeferred<Unit>()

        override fun onConnectionStateChange(
            gatt: BluetoothGatt,
            status: Int,
            newState: Int,
        ) {
            when (newState) {
                BluetoothGatt.STATE_CONNECTED -> gatt.discoverServices()
                BluetoothGatt.STATE_DISCONNECTED -> {
                    services.complete(false)
                    disconnected.complete(Unit)
                    steps.done(false) // the step that was waiting will have no other answer
                }
            }
        }

        override fun onServicesDiscovered(
            gatt: BluetoothGatt,
            status: Int,
        ) {
            services.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        // Nothing to do: a band asks for an MTU as well, so this comes once or twice and in no fixed order. Whatever
        // the size, the band works with it (a small one only truncates the notifications).
        override fun onMtuChanged(
            gatt: BluetoothGatt,
            mtu: Int,
            status: Int,
        ) {
            mtuAnswered.complete(Unit)
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) = steps.done(status == BluetoothGatt.GATT_SUCCESS)

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) = steps.done(status == BluetoothGatt.GATT_SUCCESS)

        // Android 13+ hands the value as an argument: reading `characteristic.value` there can see the bytes of the
        // next notification, and a raw stream sends them fast. Older systems call the deprecated overloads.
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            onRead(characteristic.uuid, value.takeIf { status == BluetoothGatt.GATT_SUCCESS })
            steps.done(status == BluetoothGatt.GATT_SUCCESS)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            onRead(characteristic.uuid, characteristic.value.takeIf { status == BluetoothGatt.GATT_SUCCESS })
            steps.done(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) = onNotification(characteristic.uuid, value)

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
            onNotification(characteristic.uuid, characteristic.value ?: return)
        }
    }

    /** Connects, and connects again with a growing wait, until it is cancelled: a long run has many drops in it. */
    private suspend fun stayConnected(device: BluetoothDevice) {
        var attempt = 0
        while (true) {
            mutableStatus.update { SensorStatus(if (attempt == 0) SensorState.CONNECTING else SensorState.LOST) }
            val link = Link()
            val gatt = open(device, link)
            val ready =
                gatt != null &&
                    link.services.awaitOrFalse(GATT_CONNECT_TIMEOUT_MS + SERVICES_TIMEOUT_MS) &&
                    setUp(gatt, link, attempt)
            if (ready) {
                attempt = 0 // the waits grow for failures in a row, not for the whole activity
                mutableStatus.update { it.copy(state = SensorState.STREAMING) }
                link.disconnected.await()
            }
            synchronized(lock) {
                gatt?.close()
                if (currentGatt === gatt) currentGatt = null
            }
            mutableStatus.value = SensorStatus(SensorState.LOST)
            delay(reconnectBackoffMs(++attempt))
        }
    }

    /** Opens the connection, unless the sensor was stopped meanwhile: then nothing would ever close it. */
    private fun open(
        device: BluetoothDevice,
        link: Link,
    ): BluetoothGatt? {
        synchronized(lock) {
            if (connectJob?.isActive != true) return null
            stepper = link.steps
            return device.connectGatt(context, false, link, BluetoothDevice.TRANSPORT_LE).also { currentGatt = it }
        }
    }

    /** Subscribes to what the device has and the consents allow. False when what the connection is for is missing. */
    private suspend fun setUp(
        gatt: BluetoothGatt,
        link: Link,
        attempt: Int,
    ): Boolean {
        val steps = link.steps
        val isBand = gatt.getService(CONSUMER_SERVICE) != null
        val granted = if (recorder == null) watched else consents // a preview stores nothing
        if (isBand && gatt.requestMtu(SYNAPSE_REQUESTED_MTU)) {
            withTimeoutOrNull(STEP_TIMEOUT_MS) { link.mtuAnswered.await() }
        }
        val heartRate =
            gatt.getService(HEART_RATE_SERVICE)?.getCharacteristic(HEART_RATE_MEASUREMENT).let { hr ->
                hr != null && steps.step(STEP_TIMEOUT_MS) { enableNotifications(gatt, hr) }
            }
        read(gatt, steps, BATTERY_SERVICE, BATTERY_LEVEL)
        for (uuid in ABOUT_CHARACTERISTICS) read(gatt, steps, DEVICE_INFORMATION, uuid)
        // In a preview too: the request of the system comes with the Sensors page open, not in the middle of a run.
        if (!isBand || !consents.anyOfTheBand || !paired(gatt.device)) return heartRate
        if (!granted.anyOfTheBand) return heartRate
        var featuresOk = true
        for (uuid in synapseNotifyPlan(granted)) {
            val ok = steps.step(STEP_TIMEOUT_MS) { enableNotifications(gatt, bandCharacteristic(gatt, uuid)) }
            if (uuid == SYNAPSE_FEATURE_CHARACTERISTIC_UUID) featuresOk = ok
        }
        // Twice at most: without it the band has no clock until the next connection.
        control(steps, gatt, "set_time", SynapseControl.setTime(System.currentTimeMillis())) ||
            control(steps, gatt, "set_time", SynapseControl.setTime(System.currentTimeMillis()))
        if (granted.rawSignals) {
            control(steps, gatt, "start", SynapseControl.start())
        } else {
            control(steps, gatt, "stop", SynapseControl.stop())
        }
        // Under `signal_quality` the features are what the band is worn for; without it, it is a heart-rate sensor.
        if (!granted.signalQuality) return heartRate
        if (featuresOk) return true
        // Paired for the phone and refused by the band: it may have forgotten this phone.
        mutableStatus.update { it.copy(pairingFailed = true) }
        return heartRate && attempt >= ATTEMPTS_FOR_THE_BAND
    }

    /** Pairs with the band if the phone has not done it yet. The band never asks for it (contract 2.6). */
    private suspend fun paired(device: BluetoothDevice): Boolean {
        if (device.bondState == BluetoothDevice.BOND_BONDED) return true
        mutableStatus.update { it.copy(pairing = true) }
        val ok =
            device.createBond() &&
                withTimeoutOrNull(PAIRING_TIMEOUT_MS) {
                    do delay(1_000) while (device.bondState == BluetoothDevice.BOND_BONDING)
                    device.bondState == BluetoothDevice.BOND_BONDED
                } == true
        mutableStatus.update { it.copy(pairing = false, pairingFailed = !ok) }
        return ok
    }

    /** A value the sensor may not have: what it answers goes to [onRead], and a failure is nothing to act on. */
    private suspend fun read(
        gatt: BluetoothGatt,
        steps: GattStepper,
        service: UUID,
        uuid: UUID,
    ) {
        val characteristic = gatt.getService(service)?.getCharacteristic(uuid) ?: return
        steps.step(STEP_TIMEOUT_MS) { gatt.readCharacteristic(characteristic) }
    }

    private fun bandCharacteristic(
        gatt: BluetoothGatt,
        uuid: String,
    ): BluetoothGattCharacteristic? {
        val service =
            if (uuid in SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS.values) RESEARCH_SERVICE else CONSUMER_SERVICE
        return gatt.getService(service)?.getCharacteristic(UUID.fromString(uuid))
    }

    private fun enableNotifications(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic?,
        enable: Boolean = true,
    ): Boolean {
        if (characteristic == null || !gatt.setCharacteristicNotification(characteristic, enable)) return false
        val descriptor = characteristic.getDescriptor(CCCD) ?: return false
        descriptor.setValue(
            if (enable) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            },
        )
        return gatt.writeDescriptor(descriptor)
    }

    /** The feature and status notifications switched on the running connection, after a change of `signal_quality`. */
    private fun setFeatureNotificationsAsync(enable: Boolean) {
        val gatt = currentGatt ?: return
        val steps = stepper
        scope.launch {
            if (enable && !paired(gatt.device)) return@launch
            for (uuid in synapseFeatureCharacteristics) {
                steps.step(STEP_TIMEOUT_MS) { enableNotifications(gatt, bandCharacteristic(gatt, uuid), enable) }
            }
        }
    }

    /** A raw consent given on the running connection: the streams are subscribed and started at once. */
    private fun startRawAsync() {
        val gatt = currentGatt ?: return
        val steps = stepper
        scope.launch {
            if (!paired(gatt.device)) return@launch
            for (uuid in SYNAPSE_RESEARCH_CHARACTERISTIC_UUIDS.values) {
                steps.step(STEP_TIMEOUT_MS) { enableNotifications(gatt, bandCharacteristic(gatt, uuid)) }
            }
            control(steps, gatt, "start", SynapseControl.start())
        }
    }

    /** A control write outside the connection sequence (a consent withdrawn while streaming). Best effort. */
    private fun writeControlAsync(bytes: ByteArray) {
        val gatt = currentGatt ?: return
        val steps = stepper
        scope.launch { control(steps, gatt, "stop", bytes) }
    }

    /** A band answers a bad write with an ATT error: logged, or a band with no clock would look like a good one. */
    private suspend fun control(
        steps: GattStepper,
        gatt: BluetoothGatt,
        what: String,
        bytes: ByteArray,
    ): Boolean {
        val ok =
            steps.step(STEP_TIMEOUT_MS) {
                val point = bandCharacteristic(gatt, SYNAPSE_CONTROL_POINT_CHARACTERISTIC_UUID) ?: return@step false
                point.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                point.setValue(bytes)
                gatt.writeCharacteristic(point)
            }
        if (!ok) Log.w(LOG_TAG, "the band refused or did not complete the $what control write")
        return ok
    }

    // --- What arrives ---

    private fun onRead(
        uuid: UUID,
        value: ByteArray?,
    ) {
        if (value == null || value.isEmpty()) return
        if (uuid == BATTERY_LEVEL) {
            mutableStatus.update { it.copy(batteryPercent = value[0].toInt().takeIf { percent -> percent in 0..100 }) }
            return
        }
        val text =
            value
                .decodeToString()
                .trim { it <= ' ' }
                .take(ABOUT_MAX_CHARS)
                .ifEmpty { null }
        val about = prefs.about
        when (uuid) {
            MAKER_NAME -> prefs.about = about.copy(maker = text)
            MODEL_NUMBER -> prefs.about = about.copy(model = text)
            FIRMWARE_REVISION -> prefs.about = about.copy(firmware = text)
            HARDWARE_REVISION -> if (text == SIMULATED_HARDWARE_REVISION) sessionId?.let { store.markSimulated(it) }
        }
    }

    private fun onNotification(
        uuid: UUID,
        data: ByteArray,
    ) {
        if (uuid == HEART_RATE_MEASUREMENT) {
            onHeartRate(data)
        } else {
            if (uuid == FEATURE) onFeature(data)
            val active = recorder ?: return mutableLive.tryEmit(uuid.toString() to data).let {}
            val sinceStart = (SystemClock.elapsedRealtimeNanos() - startNanos).coerceAtLeast(0L)
            active.onNotify(uuid.toString(), data, sinceStart)
        }
    }

    private fun onFeature(data: ByteArray) {
        val result = parseSynapseFeatureFrame(data) as? SynapseFrameResult.Frame ?: return
        val frame = result.frame
        mutableStatus.update {
            it.copy(
                problems = frame.problems(),
                charging = frame.charging,
                temperatureCelsius = frame.temperatureCelsius,
            )
        }
    }

    private fun onHeartRate(data: ByteArray) {
        val (results, _) = parseHeartRateFrames(data, 0, SystemClock.elapsedRealtime(), System.currentTimeMillis())
        val recording = recorder != null
        for (result in results) {
            if (result is ParseResult.Invalid && recording) onInvalid?.invoke()
            if (result is ParseResult.Complete) {
                result.heartRate?.let { sample ->
                    mutableStatus.update { it.copy(bpm = sample.bpm) }
                    if (recording) onSample?.invoke(sample)
                }
                if (recording && recordRrIntervals) for (rr in result.rrIntervals) onRrInterval?.invoke(rr)
            }
        }
    }
}
