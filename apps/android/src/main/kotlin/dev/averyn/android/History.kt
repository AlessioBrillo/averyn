package dev.averyn.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import dev.averyn.analysis.ActivityAnalysis
import dev.averyn.analysis.HeartRateZones
import dev.averyn.android.health.HealthConnectAvailability
import dev.averyn.android.health.HealthConnectExporter
import dev.averyn.client.AnalysisState
import dev.averyn.client.ApiFailureKind
import dev.averyn.client.DetailSnapshot
import dev.averyn.client.DeviceActivityItem
import dev.averyn.client.FinishedSummary
import dev.averyn.client.HistoryItem
import dev.averyn.client.HistorySnapshot
import dev.averyn.client.HistorySource
import dev.averyn.client.HistorySyncState
import dev.averyn.client.UnitFormat
import dev.averyn.client.finishedSummaryOf
import dev.averyn.client.formatDuration
import dev.averyn.domain.ActivityState
import dev.averyn.domain.Sport
import dev.averyn.tracking.workoutExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private const val HISTORY_LIMIT = 20

private enum class ExportKind { GPX, DIAGNOSTICS, RAW }

/**
 * The history of the account (TDD-0011): what the server has, what this device has, and what can be read
 * without a connection.
 *
 * The list is shown from the cache first and refreshed afterwards: the user sees something at once, and the
 * screen says when what it shows is a copy.
 */
@Composable
internal fun HistorySection(
    app: AverynApplication,
    refreshKey: Any?,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<HistorySnapshot?>(null) }
    var detail by remember { mutableStateOf<DetailSnapshot?>(null) }
    var deviceData by remember { mutableStateOf<List<DeviceActivityItem>>(emptyList()) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<String?>(null) }
    var toDelete by remember { mutableStateOf<DeviceActivityItem?>(null) }
    val format = remember(app.units) { UnitFormat(app.units) }
    var card by remember { mutableStateOf<FinishedSummary?>(null) }
    var healthPending by remember { mutableStateOf<String?>(null) }

    /** The token of the session, or null when there is none (the list then shows the cache). */
    suspend fun token(): String? = runCatching { app.auth.freshAccessToken() }.getOrNull()

    suspend fun reload() {
        val repository = app.history()
        val accessToken = token()
        snapshot = repository.refresh(accessToken)
        deviceData = repository.deviceData()
        // The unit system of the profile, remembered on the device for the next time without a connection.
        app.units = repository.syncProfile(accessToken).units
    }

    LaunchedEffect(refreshKey) {
        busy = true
        val repository = app.history()
        // What is on the device comes first: the list is there at once, the server fills it in.
        snapshot = repository.loadCached()
        deviceData = repository.deviceData()
        app.units = repository.cachedUnits()
        runCatching { reload() }
        busy = false
    }

    fun launcherResult(kind: ExportKind): (android.net.Uri?) -> Unit =
        { uri ->
            val id = pending
            pending = null
            if (uri != null && id != null) {
                scope.launch(Dispatchers.IO) {
                    val result =
                        runCatching {
                            when (kind) {
                                ExportKind.GPX -> exportGpx(context, app.store, id, uri)
                                ExportKind.DIAGNOSTICS -> exportDiagnostics(context, app.store, id, uri)
                                ExportKind.RAW -> exportRaw(context, app.store, id, uri)
                            }
                        }
                    message =
                        result.fold(
                            onSuccess = { exported ->
                                when {
                                    !exported.written -> resources.getString(R.string.export_failed)
                                    exported.skippedRecords > 0 ->
                                        resources.getString(R.string.exported_skipped, exported.skippedRecords)
                                    else -> resources.getString(R.string.exported)
                                }
                            },
                            onFailure = { resources.getString(R.string.export_failed) },
                        )
                }
            }
        }

    val gpx =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/gpx+xml"),
            launcherResult(ExportKind.GPX),
        )
    val diagnostics =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/json"),
            launcherResult(ExportKind.DIAGNOSTICS),
        )
    val raw =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/x-ndjson"),
            launcherResult(ExportKind.RAW),
        )

    /** Writes the workout of an activity recorded on this phone to Health Connect (TDD-0014). */
    fun saveToHealth(activityId: String) {
        scope.launch(Dispatchers.IO) {
            val workout = runCatching { app.store.workoutExport(activityId) }.getOrNull()
            message =
                if (workout == null) {
                    resources.getString(R.string.health_cannot_save)
                } else {
                    runCatching { HealthConnectExporter.write(context, workout) }.fold(
                        onSuccess = { resources.getString(R.string.health_saved) },
                        onFailure = { resources.getString(R.string.health_save_failed) },
                    )
                }
        }
    }

    val healthPermissions =
        rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
            val id = healthPending
            healthPending = null
            if (id != null) {
                if (granted.containsAll(HealthConnectExporter.PERMISSIONS)) {
                    saveToHealth(id)
                } else {
                    message = resources.getString(R.string.health_no_permissions)
                }
            }
        }

    fun startHealth(activityId: String) {
        scope.launch {
            when (HealthConnectExporter.availability(context)) {
                HealthConnectAvailability.UNAVAILABLE ->
                    message = resources.getString(R.string.health_not_available)
                HealthConnectAvailability.UPDATE_NEEDED ->
                    message = resources.getString(R.string.health_update_needed)
                HealthConnectAvailability.AVAILABLE -> {
                    // The provider can fail at the call (it is another app): say so instead of crashing the screen.
                    val granted =
                        try {
                            HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
                        } catch (e: Exception) {
                            null
                        }
                    if (granted == null) {
                        message = resources.getString(R.string.health_not_available)
                    } else if (granted.containsAll(HealthConnectExporter.PERMISSIONS)) {
                        saveToHealth(activityId)
                    } else {
                        healthPending = activityId
                        healthPermissions.launch(HealthConnectExporter.PERMISSIONS)
                    }
                }
            }
        }
    }

    /** Opens an activity: its numbers first, its analysis right after. */
    fun openDetail(item: HistoryItem) {
        val serverId = item.serverId ?: return
        scope.launch {
            busy = true
            selectedId = serverId
            detail = null
            val repository = app.history()
            val accessToken = token()
            detail = repository.refreshDetail(serverId, accessToken)
            // The server computes the analysis on the first read: it may answer "in calcolo".
            var current = repository.refreshAnalysis(serverId, accessToken)
            var attempts = 0
            while (current.analysisState == AnalysisState.COMPUTING && attempts < ANALYSIS_RETRIES) {
                val wait = current.failure?.retryAfterSeconds ?: 5
                delay(wait * 1000)
                current = repository.refreshAnalysis(serverId, accessToken)
                attempts++
            }
            detail = current
            busy = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.history))
        // A server that does not fit the app is said where the list is, not only under Account (S27).
        compatibilityText(resources, app.auth.compatibility())?.let { Text(it) }
        snapshot?.let { current ->
            // With no session there is no server to reach and no copy of it.
            if (current.fromCache && app.auth.isSignedIn) {
                Text(
                    current.cachedAtMs?.let { stringResource(R.string.offline_copy_of_unreachable, formatDate(it)) }
                        ?: stringResource(R.string.offline_copy_unreachable),
                )
            }
            if (current.needsLogin) Text(stringResource(R.string.sign_in_to_read))
            current.failure?.let { failure ->
                if (failure.kind == ApiFailureKind.UNAUTHORIZED) {
                    Text(stringResource(R.string.session_expired))
                }
            }
        }
        val rows = snapshot?.items.orEmpty()
        if (rows.isEmpty() && !busy) Text(stringResource(R.string.no_activities))
        rows.forEach { item ->
            HistoryRowView(
                item = item,
                format = format,
                selected = item.serverId != null && item.serverId == selectedId,
                signedIn = app.auth.isSignedIn,
                onOpen = { openDetail(item) },
            )
        }
        snapshot?.nextCursor?.let { cursor ->
            Button(onClick = {
                scope.launch {
                    busy = true
                    snapshot = app.history().loadMore(token(), cursor)
                    busy = false
                }
            }) { Text(stringResource(R.string.load_more)) }
        }
        detail?.let { ActivityDetailView(app, it, format, app.auth.mapStyleUrl) }
        if (deviceData.isNotEmpty()) {
            Text(stringResource(R.string.on_this_device))
            deviceData.forEach { item ->
                DeviceRowView(
                    item = item,
                    format = format,
                    signedIn = app.auth.isSignedIn,
                    onExport = { kind ->
                        pending = item.activityId
                        when (kind) {
                            ExportKind.GPX -> gpx.launch("${item.activityId}.gpx")
                            ExportKind.DIAGNOSTICS -> diagnostics.launch("${item.activityId}-diagnostics.json")
                            ExportKind.RAW -> raw.launch("${item.activityId}.jsonl")
                        }
                    },
                    onShareReport = {
                        scope.launch {
                            val sent = shareDiagnostics(context, app.store, item.activityId)
                            if (!sent) message = resources.getString(R.string.export_failed)
                        }
                    },
                    onDelete = { toDelete = item },
                    onUpload = {
                        scope.launch {
                            withContext(Dispatchers.IO) { app.uploadKept(item.activityId) }
                            deviceData = app.history().deviceData()
                        }
                    },
                    onHealth = { startHealth(item.activityId) },
                    onCard = {
                        scope.launch {
                            val zones = app.history().privacyZones()
                            // The whole file is read again: off the main thread.
                            card =
                                withContext(Dispatchers.IO) {
                                    finishedSummaryOf(app.store, item.activityId, zones, syncState = null)
                                }
                            if (card == null) message = resources.getString(R.string.summary_unreadable)
                        }
                    },
                )
            }
        }
        message?.let { Text(it) }
    }

    card?.let { ShareCardDialog(it, format, app.auth.mapStyleUrl, onClose = { card = null }) }
    toDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.delete_device_title)) },
            text = { Text(stringResource(R.string.delete_device_text)) },
            confirmButton = {
                TextButton(onClick = {
                    toDelete = null
                    scope.launch {
                        val running =
                            app.recorder
                                .takeIf {
                                    !it.currentState.isTerminal &&
                                        it.currentState != ActivityState.IDLE
                                }?.currentActivityId
                        app.history().deleteLocal(item.activityId, running)
                        deviceData = app.history().deviceData()
                        message = resources.getString(R.string.deleted_from_device)
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** "5.02 km — 25:10", or the time alone for an indoor activity, which has no distance (ADR-0044). */
internal fun distanceAndTime(
    format: UnitFormat,
    sport: String,
    distanceM: Double,
    elapsedMs: Long,
): String =
    listOfNotNull(
        format.distance(distanceM).takeIf { sport != Sport.INDOOR.name },
        formatDuration(elapsedMs),
    ).joinToString(" — ")

/** One row of the list: the numbers of the activity and where they come from. */
@Composable
private fun HistoryRowView(
    item: HistoryItem,
    format: UnitFormat,
    selected: Boolean,
    signedIn: Boolean,
    onOpen: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(enabled = item.serverId != null) { onOpen() }
                .padding(vertical = 4.dp),
    ) {
        Text(
            "${item.sport} ${formatDate(item.startedAtMs)}" +
                if (selected) " (${stringResource(R.string.row_open)})" else "",
        )
        Text(distanceAndTime(format, item.sport, item.distanceM, item.elapsedMs))
        val pace = item.paceSecPerKm?.let { format.pace(it) }
        val hr = if (item.avgHrBpm > 0) stringResource(R.string.hr_range, item.avgHrBpm, item.maxHrBpm) else null
        val badges =
            listOfNotNull(
                when (item.source) {
                    HistorySource.DEVICE -> null
                    HistorySource.GPX -> stringResource(R.string.badge_imported)
                    HistorySource.LOCAL -> stringResource(R.string.badge_on_device)
                },
                item.syncState?.let { syncLabel(it, signedIn) },
                if (item.localEstimate) stringResource(R.string.badge_local_estimate) else null,
            )
        Text(listOfNotNull(pace, hr).joinToString(" · "))
        if (badges.isNotEmpty()) Text(badges.joinToString(" · "))
    }
}

/** The numbers and the analysis of one activity. */
@Composable
private fun ActivityDetailView(
    app: AverynApplication,
    detail: DetailSnapshot,
    format: UnitFormat,
    mapStyleUrl: String?,
) {
    val summary = detail.summary
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.activity))
        if (detail.deletedOnServer) {
            Text(stringResource(R.string.deleted_on_server_detail))
            return@Column
        }
        summary?.let {
            Text(distanceAndTime(format, it.sport, it.distanceM, it.elapsedMs))
            Text(stringResource(R.string.moving_paused, formatDuration(it.movingMs), formatDuration(it.pausedMs)))
            it.paceSecPerKm?.let { pace -> Text(stringResource(R.string.pace_value, format.pace(pace))) }
            if (it.avgHrBpm > 0) Text(stringResource(R.string.hr_range_source, it.avgHrBpm, it.maxHrBpm, it.hrSource))
            if (it.sport != Sport.INDOOR.name) {
                Text(stringResource(R.string.quality_value, it.qualityGrade, it.metricsAlgorithmVersion))
            }
        }
        // Who can see it (TDD-0018): only for an activity the server holds.
        summary?.let {
            DetailsEditor(app, it)
            if (app.auth.social) VisibilityControl(app, it)
        }
        // From the files of this phone: an activity recorded elsewhere has none here, and shows nothing.
        BandSection(app, detail.clientActivityId)
        // The track on a map (TDD-0012): from the copy of the server, so it is there offline too.
        detail.track?.let { track ->
            if (mapStyleUrl != null) {
                TrackMapView(track, mapStyleUrl)
            } else {
                Text(stringResource(R.string.map_needs_style))
            }
            // A private zone around where this activity began (TDD-0016): the usual way to hide a home.
            var hidingStart by remember(detail.clientActivityId) { mutableStateOf(false) }
            TextButton(onClick = { hidingStart = true }) { Text(stringResource(R.string.pz_hide_start)) }
            if (hidingStart) {
                AddZoneDialog(app, track.startLatitude, track.startLongitude) { hidingStart = false }
            }
        }
        when (detail.analysisState) {
            AnalysisState.READY -> detail.analysis?.let { AnalysisView(it, format) }
            AnalysisState.COMPUTING -> Text(stringResource(R.string.analysis_computing))
            AnalysisState.NOT_CACHED -> Text(stringResource(R.string.analysis_not_cached))
            AnalysisState.NOT_SYNCED -> Text(stringResource(R.string.analysis_not_synced))
            AnalysisState.UNAVAILABLE -> Text(stringResource(R.string.analysis_unavailable))
        }
        if (detail.fromCache) {
            Text(
                detail.cachedAtMs?.let { stringResource(R.string.offline_copy_of, formatDate(it)) }
                    ?: stringResource(R.string.offline_copy),
            )
        }
    }
}

/** The splits and the two curves of the analysis (TDD-0009): the numbers, not a map. */
@Composable
private fun AnalysisView(
    analysis: ActivityAnalysis,
    format: UnitFormat,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (analysis.splits.isNotEmpty()) {
            Text(stringResource(R.string.splits))
            analysis.splits.forEach { split ->
                Text(
                    "#${split.index} ${format.distance(split.endDistanceM - split.startDistanceM)} — " +
                        "${formatDuration(split.movingMs)}" +
                        (split.avgHrBpm?.let { " — $it bpm" } ?: "") +
                        if (split.partial) " (${stringResource(R.string.partial)})" else "",
                )
            }
        }
        analysis.elevation?.let { elevation ->
            Text(
                stringResource(
                    R.string.elevation_gain_loss,
                    format.elevation(elevation.gainM, signed = true),
                    format.elevation(elevation.lossM),
                ),
            )
        }
        val series = analysis.series
        val elevationPoints = series.elevationM.filterNotNull()
        if (elevationPoints.size > 1) {
            Text(
                stringResource(
                    R.string.elevation_profile,
                    format.elevation(elevationPoints.min()),
                    format.elevation(elevationPoints.max()),
                ),
            )
            SeriesChart(elevationPoints.map { it.toFloat() }, series.segment)
        }
        val heartRate = series.heartRate
        if (heartRate.bpm.size > 1) {
            Text(stringResource(R.string.heart_rate_range, heartRate.bpm.min(), heartRate.bpm.max()))
            SeriesChart(heartRate.bpm.map { it.toFloat() }, heartRate.segment)
            ZonesView(analysis.heartRateZones)
        }
    }
}

/**
 * The time in each heart-rate zone (`hr-zones-v1`, TDD-0012), or the reason there is none: the zones are cut from
 * the maximum heart rate of the profile, so without one the screen says where to set it.
 */
@Composable
private fun ZonesView(zones: HeartRateZones?) {
    if (zones == null) {
        Text(stringResource(R.string.zones_need_max_hr))
        return
    }
    Text(stringResource(R.string.zones_title, zones.maxHrBpm))
    zones.zones.forEach { zone ->
        val range = zone.toBpm?.let { "${zone.fromBpm}–$it" } ?: "${zone.fromBpm}+"
        Text("Z${zone.zone} $range bpm — ${formatDuration(zone.timeMs)}")
    }
}

/**
 * One curve of the analysis: the points of a series, with the pauses as breaks (TDD-0009).
 *
 * A drawing, not a measurement: the numbers above are the ones to trust.
 */
@Composable
private fun SeriesChart(
    values: List<Float>,
    segments: List<Int>,
) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(80.dp),
    ) {
        if (values.size < 2) return@Canvas
        val min = values.min()
        val max = values.max()
        val span = (max - min).takeIf { it > 0f } ?: 1f
        val stepX = size.width / (values.size - 1).toFloat()
        val path = Path()
        var started = false
        values.forEachIndexed { index, value ->
            val segment = segments.getOrElse(index) { segments.lastOrNull() ?: 0 }
            val previousSegment = segments.getOrElse(index - 1) { segment }
            val x = index * stepX
            val y = size.height - ((value - min) / span) * size.height
            if (!started || segment != previousSegment) {
                path.moveTo(x, y)
                started = true
            } else {
                path.lineTo(x, y)
            }
        }
        drawPath(
            path,
            color = color,
            style = Stroke(width = 2f),
        )
    }
}

/** One activity stored on this device: its files, its state and the way to get rid of them. */
@Composable
private fun DeviceRowView(
    item: DeviceActivityItem,
    format: UnitFormat,
    signedIn: Boolean,
    onExport: (ExportKind) -> Unit,
    onShareReport: () -> Unit,
    onDelete: () -> Unit,
    onHealth: () -> Unit,
    onCard: () -> Unit,
    onUpload: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
    ) {
        Text("${item.sport} ${formatDate(item.startedAtMs)} — ${syncLabel(item.syncState, signedIn)}")
        item.summary?.let {
            Text(distanceAndTime(format, item.sport, it.distanceM, it.elapsedMs))
        }
        val hasTrack = item.sport != Sport.INDOOR.name
        if (item.deletedOnServer) Text(stringResource(R.string.server_lacks_it))
        Text(stringResource(R.string.kb_on_device, item.localBytes / 1024))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasTrack) Button(onClick = { onExport(ExportKind.GPX) }) { Text("GPX") }
            Button(onClick = { onExport(ExportKind.DIAGNOSTICS) }) { Text(stringResource(R.string.export_diagnostics)) }
            Button(onClick = onShareReport) { Text(stringResource(R.string.share_diagnostics)) }
            Button(onClick = { onExport(ExportKind.RAW) }) { Text(stringResource(R.string.export_raw)) }
            Button(onClick = onDelete) { Text(stringResource(R.string.delete)) }
        }
        if (signedIn && item.syncState == HistorySyncState.KEPT_LOCAL) {
            Button(onClick = onUpload) { Text(stringResource(R.string.upload_kept)) }
        }
        // A finished activity can be saved to the health platform of the phone, at the user's request.
        if (item.summary != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasTrack) Button(onClick = onCard) { Text(stringResource(R.string.card_title)) }
                Button(onClick = onHealth) { Text(stringResource(R.string.save_to_health)) }
            }
        }
    }
}

@Composable
private fun syncLabel(
    state: HistorySyncState,
    signedIn: Boolean,
): String =
    stringResource(
        when (state) {
            HistorySyncState.LOCAL_ONLY -> R.string.sync_local_only
            // With no session nothing waits for an upload.
            HistorySyncState.QUEUED -> if (signedIn) R.string.sync_queued else R.string.sync_only_here
            HistorySyncState.UPLOADING -> if (signedIn) R.string.sync_uploading else R.string.sync_only_here
            HistorySyncState.SYNCED -> R.string.sync_synced
            HistorySyncState.FAILED_RETRYABLE -> R.string.sync_failed_retryable
            HistorySyncState.SERVER_FULL -> R.string.sync_server_full
            HistorySyncState.FAILED_PERMANENT -> R.string.sync_failed_permanent
            HistorySyncState.DELETED_ON_SERVER -> R.string.sync_deleted_on_server
            HistorySyncState.KEPT_LOCAL -> R.string.sync_only_here
        },
    )

private fun formatDate(epochMs: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(epochMs))

/** How many times the app comes back for an analysis the server is still computing. */
private const val ANALYSIS_RETRIES = 3
