package dev.averyn.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.averyn.api.PrivacyZone
import dev.averyn.api.PrivacyZones
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The default radius of a new zone, in metres (TDD-0016 §9). */
private const val DEFAULT_RADIUS_M = 200

/**
 * The privacy zones (TDD-0016): the list, a delete, and a new one centred on where the phone is. The zones live on
 * the phone and work with no account; with one they are kept in step with the server. A zone from the start of an
 * activity is added from its detail ([AddZoneDialog]).
 */
@Composable
internal fun ZonesSection(
    app: AverynApplication,
    signedIn: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var zones by remember { mutableStateOf<List<PrivacyZone>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var here by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var message by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(signedIn) {
        // The phone's own list first: it is there with no account and no network.
        zones = app.history().privacyZones().zones
        loaded = true
        if (signedIn) {
            val token = runCatching { app.auth.freshAccessToken() }.getOrNull()
            zones =
                app
                    .history()
                    .syncPrivacyZones(token)
                    .zones
                    .zones
        }
    }

    suspend fun save(next: List<PrivacyZone>) {
        val token = if (signedIn) runCatching { app.auth.freshAccessToken() }.getOrNull() else null
        val saved = app.history().savePrivacyZones(token, PrivacyZones(next))
        zones = saved.zones.zones
        // Saved on the phone is saved: a server that cannot be reached keeps the change unsynced for later.
        message = if (saved.zones.zones == next) null else R.string.pz_save_failed
    }

    fun locate() {
        message = null
        currentPosition(context) { position ->
            if (position == null) message = R.string.pz_no_position else here = position
        }
    }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) locate() else message = R.string.pz_no_permission
        }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.pz_title))
        Text(stringResource(R.string.pz_explain))
        if (loaded && zones.isEmpty()) Text(stringResource(R.string.pz_none))
        zones.forEachIndexed { index, zone ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.pz_row, zone.label ?: stringResource(R.string.pz_unnamed), zone.radiusM),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { scope.launch { save(zones.filterIndexed { i, _ -> i != index }) } }) {
                    Text(stringResource(R.string.delete))
                }
            }
        }
        TextButton(
            enabled = loaded && zones.size < PrivacyZones.MAX_ZONES,
            onClick = {
                val granted =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                        PackageManager.PERMISSION_GRANTED
                if (granted) locate() else permission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            },
        ) { Text(stringResource(R.string.pz_add_here)) }
        message?.let { Text(stringResource(it)) }
    }

    here?.let { (lat, lon) ->
        AddZoneDialog(app, lat, lon) { changed ->
            here = null
            if (changed) scope.launch { zones = app.history().privacyZones().zones }
        }
    }
}

/**
 * A new zone centred on [latitude], [longitude]: a name and a radius from [PrivacyZones.MIN_RADIUS_M] to
 * [PrivacyZones.MAX_RADIUS_M]. [onDone] is told whether a zone was saved. The coordinates are never logged.
 */
@Composable
internal fun AddZoneDialog(
    app: AverynApplication,
    latitude: Double,
    longitude: Double,
    onDone: (Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var label by remember { mutableStateOf("") }
    var radius by remember { mutableStateOf(DEFAULT_RADIUS_M.toFloat()) }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { onDone(false) },
        title = { Text(stringResource(R.string.pz_new)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it.take(PrivacyZones.MAX_LABEL_LENGTH) },
                    label = { Text(stringResource(R.string.pz_label)) },
                    singleLine = true,
                )
                Text(stringResource(R.string.pz_radius, radius.roundToInt()))
                Slider(
                    value = radius,
                    onValueChange = { radius = it },
                    valueRange = PrivacyZones.MIN_RADIUS_M.toFloat()..PrivacyZones.MAX_RADIUS_M.toFloat(),
                )
                if (failed) Text(stringResource(R.string.pz_save_failed))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    val token = runCatching { app.auth.freshAccessToken() }.getOrNull()
                    val current = app.history().privacyZones().zones
                    val zone = PrivacyZone(latitude, longitude, radius.roundToInt(), label.trim().ifEmpty { null })
                    val saved = app.history().savePrivacyZones(token, PrivacyZones(current + zone))
                    if (saved.zones.zones.contains(zone)) onDone(true) else failed = true
                }
            }) { Text(stringResource(R.string.pz_save)) }
        },
        dismissButton = { TextButton(onClick = { onDone(false) }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Where the phone is now, or null when no provider answers. Needs the fine location permission. */
@SuppressLint("MissingPermission")
private fun currentPosition(
    context: Context,
    onResult: (Pair<Double, Double>?) -> Unit,
) {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val provider =
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull {
            manager.isProviderEnabled(it)
        }
    if (provider == null) {
        onResult(null)
        return
    }

    fun report(fix: Location?) = onResult(fix?.let { Pair(it.latitude, it.longitude) })
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        manager.getCurrentLocation(provider, null, ContextCompat.getMainExecutor(context)) { report(it) }
    } else {
        // Before Android 11 there is no one-shot request: the last fix the system has is the best there is.
        report(manager.getLastKnownLocation(provider))
    }
}
