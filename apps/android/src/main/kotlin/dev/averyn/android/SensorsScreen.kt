package dev.averyn.android

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.averyn.android.ble.ChosenSensor
import dev.averyn.android.ble.FoundSensor
import dev.averyn.android.ble.SensorState
import dev.averyn.android.ble.SensorStatus
import dev.averyn.domain.ActivityState
import dev.averyn.sensors.SynapseProblem
import kotlinx.coroutines.withTimeoutOrNull

/** How long one search lasts: a scan that never ends would drain the phone of whoever leaves the page open. */
private const val SEARCH_MS = 30_000L

/** The nearest first, one row per device; the last thing heard from each. */
internal fun foundSoFar(
    list: List<FoundSensor>,
    found: FoundSensor,
): List<FoundSensor> {
    val known = list.firstOrNull { it.sensor.address == found.sensor.address }
    // The name can come in the scan response only, so in one report out of two: once known it stays.
    val sensor = if (found.sensor.name == null && known != null) known.sensor else found.sensor
    return (list - setOfNotNull(known) + found.copy(sensor = sensor)).sortedByDescending { it.rssi }
}

/**
 * Settings › Sensors: the person picks the strap or the band, sees its heart rate, and only then records with it.
 * The app connects to the sensor picked here and to no other, so the strap of a stranger is never recorded.
 */
@Composable
internal fun SensorsPage(
    app: AverynApplication,
    onSignals: () -> Unit,
) {
    var chosen by remember { mutableStateOf(app.sensorPrefs.chosen) }
    var ready by remember { mutableStateOf(app.sensor.canUseBluetooth) }
    val context = LocalContext.current
    val askLocationOn =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            ready = app.sensor.canUseBluetooth
        }

    // One thing at a time: the radio first, then, before Android 12, the location of the phone.
    fun askWhatIsOff() {
        ready = app.sensor.canUseBluetooth
        if (!ready && scanNeedsLocationOn(context)) {
            askLocationOn.launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
    }
    val askBluetooth =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { askWhatIsOff() }
    val askPermissions =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
            ready = app.sensor.canUseBluetooth
            // With the radio already on this answers at once, without a dialog.
            if (!ready && answers.values.all { it }) askBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }

    Text(stringResource(R.string.sensors_text))
    if (app.recorder.currentState.let { it != ActivityState.IDLE && !it.isTerminal }) {
        Text(stringResource(R.string.sensors_recording))
        return
    }
    if (!ready) {
        Text(stringResource(R.string.sensors_need_bluetooth))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) Text(stringResource(R.string.sensors_need_location))
        Button(onClick = { askPermissions.launch(bluetoothPermissions()) }) {
            Text(stringResource(R.string.sensors_allow))
        }
        return
    }
    val current = chosen
    if (current == null) {
        SensorSearch(app) { sensor ->
            app.sensorPrefs.chosen = sensor
            chosen = sensor
        }
    } else {
        if (current.isBand) TextButton(onClick = onSignals) { Text(stringResource(R.string.live_signals_title)) }
        ChosenSensorCard(app, current) {
            app.sensorPrefs.chosen = null
            chosen = null
        }
    }
}

/**
 * Connected to the chosen sensor while the page is on the screen, and no longer: neither under another page nor with the
 * app in the background, where a connection would drain the battery of the sensor and keep others away from it.
 */
@Composable
internal fun PreviewWhileVisible(
    app: AverynApplication,
    signals: Boolean,
) {
    val lifecycle = (LocalActivity.current as ComponentActivity).lifecycle
    DisposableEffect(lifecycle, signals) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_START) app.sensor.startPreview(signals)
                if (event == Lifecycle.Event.ON_STOP) app.sensor.stopPreview()
            }
        lifecycle.addObserver(observer) // told ON_START at once when the page opens
        onDispose {
            lifecycle.removeObserver(observer)
            app.sensor.stopPreview()
        }
    }
}

@Composable
private fun ChosenSensorCard(
    app: AverynApplication,
    sensor: ChosenSensor,
    onForget: () -> Unit,
) {
    PreviewWhileVisible(app, signals = false)
    val status by app.sensor.status.collectAsState()
    Text(sensorName(sensor), style = MaterialTheme.typography.titleLarge)
    Text(sensorStateText(status), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    status.bpm?.let { Text(stringResource(R.string.sensors_bpm, it), style = MaterialTheme.typography.headlineMedium) }
    status.batteryPercent?.let { Text(stringResource(R.string.sensors_battery, it)) }
    if (status.charging == true) Text(stringResource(R.string.sensors_charging))
    status.temperatureCelsius?.let { Text(stringResource(R.string.sensors_temperature, it)) }
    BandProblems(status)
    if (status.state == SensorState.LOST || status.pairingFailed) {
        Button(onClick = { app.sensor.startPreview() }) { Text(stringResource(R.string.sensors_try_again)) }
    }
    if (sensor.isBand) {
        var rawOnMobile by remember { mutableStateOf(app.sensorPrefs.rawOnMobile) }
        SwitchRow(stringResource(R.string.band_raw_on_mobile), rawOnMobile) {
            rawOnMobile = it
            app.sensorPrefs.rawOnMobile = it
        }
    }
    TextButton(onClick = onForget) { Text(stringResource(R.string.sensors_forget)) }
}

/** What the band says is wrong with it, one line each, said aloud when it changes. */
@Composable
internal fun BandProblems(status: SensorStatus) {
    status.problems.forEach { problem ->
        val text =
            when (problem) {
                SynapseProblem.LEAD_OFF -> R.string.band_problem_lead_off
                SynapseProblem.ECG_SIGNAL_ABSENT -> R.string.band_problem_ecg_absent
                SynapseProblem.ECG_MISSING -> R.string.band_problem_ecg_missing
                SynapseProblem.PPG_MISSING -> R.string.band_problem_ppg_missing
                SynapseProblem.IMU_MISSING -> R.string.band_problem_imu_missing
            }
        Text(
            stringResource(text),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun SensorSearch(
    app: AverynApplication,
    onPick: (ChosenSensor) -> Unit,
) {
    var search by remember { mutableStateOf(0) }
    var searching by remember { mutableStateOf(true) }
    var found by remember { mutableStateOf(emptyList<FoundSensor>()) }
    LaunchedEffect(search) {
        searching = true
        found = emptyList()
        withTimeoutOrNull(SEARCH_MS) { app.sensor.scan().collect { found = foundSoFar(found, it) } }
        searching = false
    }
    Text(
        stringResource(
            when {
                searching -> R.string.sensors_searching
                found.isEmpty() -> R.string.sensors_none
                else -> R.string.sensors_pick
            },
        ),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    found.forEach { (sensor, rssi) ->
        OutlinedButton(onClick = { onPick(sensor) }, Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
            Column {
                Text(sensorName(sensor))
                Text(stringResource(signalText(rssi)), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (!searching) Button(onClick = { search++ }) { Text(stringResource(R.string.sensors_search_again)) }
}

/** On the recording screen, before Start: which sensor the activity will use. A tap opens the Sensors page. */
@Composable
internal fun SensorRow(
    app: AverynApplication,
    onOpen: () -> Unit,
) {
    val chosen = app.sensorPrefs.chosen
    val text =
        when {
            chosen == null -> stringResource(R.string.sensors_choose)
            !app.sensor.canUseBluetooth -> stringResource(R.string.sensors_bluetooth_off, sensorName(chosen))
            else -> stringResource(R.string.sensors_will_use, sensorName(chosen))
        }
    TextButton(onClick = onOpen) { Text(text) }
}

/** The name it advertises, and the end of its address when it has none, to tell two straps apart. */
@Composable
internal fun sensorName(sensor: ChosenSensor): String =
    sensor.name ?: stringResource(R.string.sensors_unnamed, sensor.address.takeLast(5))

@Composable
internal fun sensorStateText(status: SensorStatus): String =
    stringResource(
        when {
            status.pairing -> R.string.sensors_state_pairing
            status.pairingFailed -> R.string.sensors_pairing_failed
            status.state == SensorState.CONNECTING -> R.string.sensors_state_connecting
            status.state == SensorState.STREAMING -> R.string.sensors_state_connected
            status.state == SensorState.LOST -> R.string.sensors_state_lost
            else -> R.string.sensors_state_searching
        },
    )

/** Near, in the room or far: a number in dBm says nothing to the person who looks for their own strap. */
internal fun signalText(rssi: Int): Int =
    when {
        rssi >= -60 -> R.string.sensors_signal_near
        rssi >= -80 -> R.string.sensors_signal_room
        else -> R.string.sensors_signal_far
    }
