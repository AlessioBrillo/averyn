package dev.averyn.android

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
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
import dev.averyn.domain.ActivityState
import dev.averyn.sync.SyncStatusStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** TDD-0002: which server to sync to, sign-in with its identity provider, and where the latest activity stands. */
@Composable
internal fun AccountSection(app: AverynApplication) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val activity = LocalActivity.current as ComponentActivity
    val scope = rememberCoroutineScope()
    var serverUrl by remember { mutableStateOf(app.auth.serverUrl.orEmpty()) }
    var signedIn by remember { mutableStateOf(app.auth.isSignedIn) }
    var message by remember { mutableStateOf<String?>(null) }
    var syncText by remember { mutableStateOf("") }
    // How this app and the server fit together (TDD-0011): a warning, never a refusal.
    var compatibility by remember { mutableStateOf(app.auth.compatibility()) }
    var cacheSize by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }

    // The configuration of the server is public: it can be read without a session, and it says which versions
    // are in play. A failure is not fatal: the last known answer is kept.
    LaunchedEffect(Unit) {
        runCatching { app.auth.refreshServerConfig() }
        compatibility = app.auth.compatibility()
        cacheSize = cacheSizeText(resources, app)
    }

    val signInLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data ?: return@rememberLauncherForActivityResult
            scope.launch {
                try {
                    app.auth.completeSignIn(data)
                    signedIn = true
                    message = null
                    compatibility = app.auth.compatibility()
                    enqueueSync(context)
                } catch (e: Exception) {
                    message = resources.getString(R.string.sign_in_failed)
                }
            }
        }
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

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        OutlinedTextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = { Text(stringResource(R.string.server_url)) },
            singleLine = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (signedIn) {
                Button(onClick = {
                    app.auth.signOut()
                    signedIn = false
                    scope.launch { cacheSize = cacheSizeText(resources, app) }
                }) { Text(stringResource(R.string.sign_out)) }
            } else {
                Button(onClick = {
                    app.auth.serverUrl = serverUrl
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
            Button(onClick = {
                app.auth.serverUrl = serverUrl
                enqueueSync(context)
            }) { Text(stringResource(R.string.sync_now)) }
        }
        compatibilityText(resources, compatibility)?.let { Text(it) }
        // The build under test is named in every row of the device matrix: it is read here, not guessed.
        Text(stringResource(R.string.build_id, BuildConfig.VERSION_NAME, BuildConfig.COMMIT_ID))
        if (cacheSize.isNotEmpty()) {
            Text(cacheSize)
            Button(onClick = {
                scope.launch {
                    app.history().clearCache()
                    cacheSize = cacheSizeText(resources, app)
                    message = resources.getString(R.string.offline_copy_deleted)
                }
            }) { Text(stringResource(R.string.delete_offline_copy)) }
        }
        if (signedIn) {
            Button(onClick = { confirmDelete = true }) { Text(stringResource(R.string.delete_my_account)) }
        }
        // The operator's own documents (the controller of the data of this instance), when it published them.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            app.auth.privacyPolicyUrl?.let { url ->
                TextButton(onClick = { openLink(context, url) }) { Text(stringResource(R.string.privacy_policy)) }
            }
            app.auth.termsUrl?.let { url ->
                TextButton(onClick = { openLink(context, url) }) { Text(stringResource(R.string.terms_of_service)) }
            }
        }
        message?.let { Text(it) }
        Text(syncText)
        ProfileSection(app, signedIn)
        ZonesSection(app, signedIn)
        BandSection(app)
    }

    if (confirmDelete) {
        DeleteAccountDialog(
            onDismiss = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                scope.launch {
                    val token = runCatching { app.auth.freshAccessToken() }.getOrNull()
                    if (token == null) {
                        message = resources.getString(R.string.sign_in_again_delete)
                        return@launch
                    }
                    if (app.history().deleteAccount(token).failure == null) {
                        app.auth.signOut()
                        signedIn = false
                        cacheSize = ""
                        message = resources.getString(R.string.account_deleted)
                    } else {
                        message = resources.getString(R.string.account_delete_failed)
                    }
                }
            },
        )
    }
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
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_account_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.delete_account_text))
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

/** What the copy of the server occupies on this device. */
private suspend fun cacheSizeText(
    resources: android.content.res.Resources,
    app: AverynApplication,
): String {
    val stats = app.history().cacheStats()
    if (stats.detailCount == 0) return ""
    return resources.getString(R.string.cache_size, stats.detailCount, stats.bytes / 1024)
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
    if (recorder.currentState != ActivityState.IDLE && recorder.currentActivityId == latest.activityId) {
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
