package dev.averyn.android

import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import dev.averyn.api.ClientCompatibility
import dev.averyn.api.UnitSystem
import dev.averyn.api.UserProfile
import dev.averyn.api.parseMaxHr
import dev.averyn.client.StoredOverview
import dev.averyn.client.storedOverviewOf
import dev.averyn.domain.ActivityState
import dev.averyn.sync.SyncStatusStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** The settings (TDD-0015 U1, U7, U8): one scrolling page at a time. */
@Composable
internal fun SettingsScreen(
    app: AverynApplication,
    page: SettingsPage,
    open: (SettingsPage) -> Unit,
) {
    // Keyed by the page, so each one starts from its top.
    key(page) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (page) {
                SettingsPage.HOME -> SettingsHome(app, open)
                SettingsPage.STORED -> StoredPage(app)
                SettingsPage.ADVANCED -> AdvancedPage(app)
            }
        }
    }
}

/** TDD-0002: sign-in with the identity provider of the server, and where the latest activity stands. */
@Composable
private fun SettingsHome(
    app: AverynApplication,
    open: (SettingsPage) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val activity = LocalActivity.current as ComponentActivity
    val scope = rememberCoroutineScope()
    val hasServer = app.auth.serverUrl != null
    var signedIn by remember { mutableStateOf(app.auth.isSignedIn) }
    var message by remember { mutableStateOf<String?>(null) }
    var syncText by remember { mutableStateOf("") }
    // How this app and the server fit together (TDD-0011): a warning, never a refusal.
    var compatibility by remember { mutableStateOf(app.auth.compatibility()) }
    var confirmDelete by remember { mutableStateOf(false) }

    // The configuration of the server is public: it can be read without a session, and it says which versions
    // are in play. A failure is not fatal: the last known answer is kept.
    LaunchedEffect(Unit) {
        runCatching { app.auth.refreshServerConfig() }
        compatibility = app.auth.compatibility()
    }

    // Read again when the user comes back from the settings of the system.
    var networkBlocked by remember { mutableStateOf(false) }

    suspend fun checkNetwork() {
        networkBlocked = localNetworkBlocked(context, Build.VERSION.SDK_INT, app.auth.serverUrl)
    }
    LaunchedEffect(Unit) { checkNetwork() }
    OnResume { scope.launch { checkNetwork() } }

    val signInLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data ?: return@rememberLauncherForActivityResult
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { app.beforeSignIn() }
                    app.auth.completeSignIn(data)
                    signedIn = true
                    withContext(Dispatchers.IO) { app.syncAllowed() } // asks at once, also with no network for the sync
                    message = null
                    compatibility = app.auth.compatibility()
                    enqueueSync(context, byUser = true)
                } catch (e: Exception) {
                    message = resources.getString(R.string.sign_in_failed)
                }
            }
        }

    /** The data of Averyn first, then the sign-in: the token dies with it. Both can be repeated after a failure. */
    suspend fun deleteAccount(
        token: String,
        withSignIn: Boolean,
    ) {
        if (app.history().deleteAccount(token).failure != null) {
            message = resources.getString(R.string.account_delete_failed)
            return
        }
        message =
            resources.getString(
                when {
                    !withSignIn -> R.string.account_deleted
                    app.auth.deleteSignIn(token) -> R.string.account_and_sign_in_deleted
                    else -> R.string.sign_in_delete_failed
                },
            )
        app.auth.signOut()
        signedIn = false
    }

    val deletionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data ?: return@rememberLauncherForActivityResult
            scope.launch {
                try {
                    val token = app.auth.completeDeletionSignIn(data)
                    if (token == null) {
                        message = resources.getString(R.string.delete_other_account)
                    } else {
                        deleteAccount(token, withSignIn = true)
                    }
                } catch (e: Exception) {
                    // Cancelled, or no network: nothing is deleted.
                    message = resources.getString(R.string.sign_in_failed)
                }
            }
        }

    // The browser holds a session of its own: without this the next sign-in would not ask for a password.
    val signOutLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    // Cheap to poll (a finished, uploaded activity answers from its small status file), and only while the screen
    // is in front: nothing here is worth CPU or battery while a recording runs with the screen off.
    LaunchedEffect(Unit) {
        while (true) {
            if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                syncText = withContext(Dispatchers.IO) { latestSyncText(resources, app) }
            }
            delay(3_000)
        }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (signedIn) {
            Button(onClick = {
                val endSession = app.auth.endSessionIntent()
                app.auth.signOut()
                signedIn = false
                endSession?.let { signOutLauncher.launch(it) }
            }) { Text(stringResource(R.string.sign_out)) }
        } else {
            Button(enabled = hasServer && !networkBlocked, onClick = {
                scope.launch {
                    try {
                        signInLauncher.launch(app.auth.signInIntent())
                        message = null
                    } catch (e: Exception) {
                        message = resources.getString(R.string.server_unreachable)
                    }
                }
            }) { Text(stringResource(R.string.sign_in)) }
        }
        Button(enabled = hasServer && !networkBlocked, onClick = { enqueueSync(context, byUser = true) }) {
            Text(stringResource(R.string.sync_now))
        }
    }
    if (!hasServer) Text(stringResource(R.string.settings_no_server))
    if (networkBlocked) LocalNetworkRequest(onAnswer = { scope.launch { checkNetwork() } })
    compatibilityText(resources, compatibility)?.let { Text(it) }
    message?.let { Text(it) }
    // With no session nothing is synced, so there is no state to tell.
    if (app.auth.isSignedIn) Text(syncText)
    ProfileSection(app, signedIn)
    ZonesSection(app, signedIn)
    BandSection(app)
    VoiceSwitch(app)
    TextButton(onClick = { open(SettingsPage.STORED) }) { Text(stringResource(R.string.stored_title)) }
    TextButton(onClick = { open(SettingsPage.ADVANCED) }) { Text(stringResource(R.string.settings_advanced)) }
    // The operator's own documents (the controller of the data of this instance), when it published them.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        app.auth.privacyPolicyUrl?.let { url ->
            TextButton(onClick = { openLink(context, url) }) { Text(stringResource(R.string.privacy_policy)) }
        }
        app.auth.termsUrl?.let { url ->
            TextButton(onClick = { openLink(context, url) }) { Text(stringResource(R.string.terms_of_service)) }
        }
    }
    if (signedIn) {
        Button(onClick = { confirmDelete = true }) { Text(stringResource(R.string.delete_my_account)) }
    }
    // The build under test is named in every row of the device matrix: it is read here, not guessed.
    Text(stringResource(R.string.build_id, BuildConfig.VERSION_NAME, BuildConfig.COMMIT_ID))

    if (confirmDelete) {
        DeleteAccountDialog(
            withSignIn = app.auth.canDeleteSignIn,
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                scope.launch {
                    if (app.auth.canDeleteSignIn) {
                        try {
                            deletionLauncher.launch(app.auth.deletionIntent())
                            message = null
                        } catch (e: Exception) {
                            message = resources.getString(R.string.server_unreachable)
                        }
                        return@launch
                    }
                    val token = runCatching { app.auth.freshAccessToken() }.getOrNull()
                    if (token == null) {
                        message = resources.getString(R.string.sign_in_again_delete)
                    } else {
                        deleteAccount(token, withSignIn = false)
                    }
                }
            },
        )
    }
}

/** Settings › Advanced (U7): the server address. Another server is another account, so a change ends the session. */
@Composable
private fun AdvancedPage(app: AverynApplication) {
    var serverUrl by remember { mutableStateOf(app.auth.serverUrl.orEmpty()) }
    var saved by remember { mutableStateOf(false) }
    Text(stringResource(R.string.server_url_explain))
    OutlinedTextField(
        value = serverUrl,
        onValueChange = {
            serverUrl = it
            saved = false
        },
        label = { Text(stringResource(R.string.server_url)) },
        singleLine = true,
    )
    Button(onClick = {
        app.auth.serverUrl = serverUrl
        serverUrl = app.auth.serverUrl.orEmpty()
        saved = true
    }) { Text(stringResource(R.string.server_url_save)) }
    if (saved) Text(stringResource(R.string.server_url_saved))
}

/**
 * Settings › What is stored (U8, `storedOverviewOf`): the real counts, read on the phone, with no account needed.
 * Only numbers: no coordinate and no name of a zone.
 */
@Composable
private fun StoredPage(app: AverynApplication) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var overview by remember { mutableStateOf<StoredOverview?>(null) }

    suspend fun load() {
        val history = app.history()
        overview =
            storedOverviewOf(
                history.deviceData(),
                history.cacheStats(),
                history.privacyZones(),
                signedIn = app.auth.isSignedIn,
            )
    }
    LaunchedEffect(Unit) { load() }

    val resources = LocalResources.current
    var exporting by remember { mutableStateOf(false) }
    var exportMessage by remember { mutableStateOf<String?>(null) }
    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            exporting = true
            exportMessage = null
            scope.launch {
                val done =
                    withContext(Dispatchers.IO) { exportEverything(context, app.store, app.liveActivityId(), uri) }
                exportMessage =
                    when {
                        done == null -> resources.getString(R.string.export_failed)
                        done.incomplete > 0 ->
                            resources.getString(R.string.export_all_incomplete, done.activities, done.incomplete)
                        else -> resources.getString(R.string.export_all_done, done.activities)
                    }
                exporting = false
            }
        }

    val stored = overview ?: return
    val size = { bytes: Long -> Formatter.formatShortFileSize(context, bytes) }
    Text(stringResource(R.string.stored_on_phone, stored.onPhone, size(stored.phoneBytes)))
    Text(stringResource(R.string.stored_split, stored.onlyOnPhone, stored.waiting, stored.synced, stored.trouble))
    if (stored.onPhone > 0) {
        Text(stringResource(R.string.export_all_explain))
        Button(onClick = { exportLauncher.launch("averyn-${LocalDate.now()}.zip") }, enabled = !exporting) {
            Text(stringResource(if (exporting) R.string.export_all_running else R.string.export_all))
        }
        exportMessage?.let { Text(it) }
    }
    Text(stringResource(R.string.stored_heart_rate, stored.withHeartRate))
    Text(stringResource(R.string.stored_zones, stored.privacyZones))
    if (stored.serverCopies == 0) {
        Text(stringResource(R.string.stored_no_copy))
    } else {
        Text(stringResource(R.string.stored_copy, stored.serverCopies, size(stored.serverCopyBytes)))
        Button(onClick = {
            scope.launch {
                app.history().clearCache()
                load()
            }
        }) { Text(stringResource(R.string.delete_offline_copy)) }
    }
    val consents = app.synapseConsents
    val granted =
        listOfNotNull(
            R.string.consent_rr.takeIf { app.hasRrConsent },
            R.string.consent_hrv.takeIf { consents.hrvAnalysis },
            R.string.consent_quality.takeIf { consents.signalQuality },
            R.string.consent_stress.takeIf { consents.stressMonitoring },
            R.string.consent_raw.takeIf { consents.rawSignals },
        )
    Text(stringResource(R.string.stored_consents))
    if (granted.isEmpty()) Text(stringResource(R.string.stored_no_consent))
    granted.forEach { Text("• " + stringResource(it)) }
    Text(stringResource(R.string.stored_where))
}

/** Opens a link of the operator in the browser; a phone without one just does nothing. */
private fun openLink(
    context: android.content.Context,
    url: String,
) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
}

/**
 * Asks for the last confirmation of an account deletion (ADR-0017): the user types the word, so a stray tap cannot
 * delete an account. What is deleted and what is not is written where the choice is made.
 */
@Composable
private fun DeleteAccountDialog(
    withSignIn: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_account_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val text = if (withSignIn) R.string.delete_account_sign_in_text else R.string.delete_account_text
                Text(stringResource(text))
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    label = { Text(stringResource(R.string.type_delete)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = typed.trim().equals("delete", ignoreCase = true)) {
                Text(stringResource(R.string.delete_my_account))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * The SYNAPSE band (ADR-0030): use it as the sensor of a recording, let its raw signals go up over mobile data, and
 * forget the one found. The consents for what it records are managed with the account, not here. The choices live
 * on this phone only.
 */
@Composable
private fun BandSection(app: AverynApplication) {
    val prefs = app.bandPrefs
    var useBand by remember { mutableStateOf(prefs.useBand) }
    var rawOnMobile by remember { mutableStateOf(prefs.rawOnMobile) }
    var address by remember { mutableStateOf(prefs.address) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.band))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = useBand,
                onCheckedChange = {
                    useBand = it
                    prefs.useBand = it
                },
            )
            Text(stringResource(R.string.band_use), modifier = Modifier.padding(start = 8.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = rawOnMobile,
                enabled = useBand,
                onCheckedChange = {
                    rawOnMobile = it
                    prefs.rawOnMobile = it
                },
            )
            Text(stringResource(R.string.band_raw_on_mobile), modifier = Modifier.padding(start = 8.dp))
        }
        if (address != null) {
            TextButton(
                onClick = {
                    prefs.address = null
                    address = null
                },
            ) { Text(stringResource(R.string.band_forget)) }
        }
    }
}

/**
 * The settings (TDD-0012): the unit system and the maximum heart rate. They live on the phone and work with no
 * account; with one, they are kept in step with the server.
 */
@Composable
private fun ProfileSection(
    app: AverynApplication,
    signedIn: Boolean,
) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var units by remember { mutableStateOf(app.units) }
    var maxHr by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val input = parseMaxHr(maxHr)

    LaunchedEffect(signedIn) {
        // The phone's own profile first: it is there with no account and no network.
        val local = app.history().localProfile()
        units = local.units
        maxHr = local.maxHrBpm?.toString().orEmpty()
        loaded = true
        if (!signedIn) return@LaunchedEffect
        val token = runCatching { app.auth.freshAccessToken() }.getOrNull()
        val synced = app.history().syncProfile(token)
        synced.profile?.let {
            units = it.units
            maxHr = it.maxHrBpm?.toString().orEmpty()
            app.units = it.units
        }
        if (synced.failure != null) message = resources.getString(R.string.profile_load_failed)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.profile))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = units == UnitSystem.METRIC,
                onClick = { units = UnitSystem.METRIC },
                enabled = loaded,
                label = { Text(stringResource(R.string.units_metric)) },
            )
            FilterChip(
                selected = units == UnitSystem.IMPERIAL,
                onClick = { units = UnitSystem.IMPERIAL },
                enabled = loaded,
                label = { Text(stringResource(R.string.units_imperial)) },
            )
        }
        OutlinedTextField(
            value = maxHr,
            onValueChange = { maxHr = it },
            label = { Text(stringResource(R.string.max_hr)) },
            singleLine = true,
            enabled = loaded,
            isError = !input.valid,
            supportingText = {
                if (!input.valid) {
                    Text(
                        stringResource(R.string.max_hr_invalid, UserProfile.MIN_MAX_HR_BPM, UserProfile.MAX_MAX_HR_BPM),
                    )
                }
            },
        )
        Button(
            enabled = loaded && input.valid,
            onClick = {
                scope.launch {
                    // Without a session the profile is saved on the phone only; with one it is sent as well.
                    val token = if (signedIn) runCatching { app.auth.freshAccessToken() }.getOrNull() else null
                    val saved = app.history().saveProfileLocalFirst(token, UserProfile(units, input.value))
                    if (saved.profile != null) {
                        app.units = saved.units
                        message =
                            resources.getString(
                                if (signedIn &&
                                    saved.failure != null
                                ) {
                                    R.string.profile_saved_on_phone
                                } else {
                                    R.string.saved
                                },
                            )
                    } else {
                        message =
                            if (saved.failure?.status ==
                                422
                            ) {
                                resources.getString(R.string.profile_invalid)
                            } else {
                                resources.getString(R.string.profile_save_failed)
                            }
                    }
                }
            },
        ) { Text(stringResource(R.string.save_profile)) }
        message?.let { Text(it) }
    }
}

/** The warning of a version that does not fit (TDD-0011): it never stops the app from working. */
internal fun compatibilityText(
    resources: android.content.res.Resources,
    compatibility: ClientCompatibility,
): String? =
    when (compatibility) {
        ClientCompatibility.OK -> null
        ClientCompatibility.APP_TOO_OLD -> resources.getString(R.string.compat_app_too_old)
        ClientCompatibility.APP_BELOW_MINIMUM -> resources.getString(R.string.compat_below_minimum)
        ClientCompatibility.SERVER_TOO_OLD -> resources.getString(R.string.compat_server_too_old)
        ClientCompatibility.UNKNOWN -> null
    }

private fun latestSyncText(
    resources: android.content.res.Resources,
    app: AverynApplication,
): String {
    val latest =
        app.store.list().maxByOrNull { it.startedAtMs } ?: return resources.getString(R.string.sync_no_activities)
    // If the latest activity is being recorded right now, report from the live recorder instead of
    // re-parsing the whole store file on every 3 s poll (TDD-0006 §4: no per-second work proportional
    // to activity length).
    val recorder = app.recorder
    val live = recorder.currentState != ActivityState.IDLE && !recorder.currentState.isTerminal
    if (live && recorder.currentActivityId == latest.activityId) {
        val state =
            when (recorder.currentState) {
                ActivityState.RECORDING -> "RECORDING"
                ActivityState.PAUSED -> "PAUSED"
                ActivityState.PREPARING -> "PREPARING"
                else -> recorder.currentState.toString()
            }
        return resources.getString(R.string.sync_recording, state)
    }
    val status = SyncStatusStore(app.store).statusOf(latest.activityId)
    return resources.getString(R.string.sync_state, status.state) + (status.lastError?.let { " ($it)" } ?: "")
}
