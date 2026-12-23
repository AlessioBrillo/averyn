package dev.averyn.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

/**
 * The first run (TDD-0015 U6): each step says why before the system asks, and "Not now" always goes on. The account
 * is not a step. [BACKGROUND] is the second half of the location step: Android asks for it only after the first.
 */
internal enum class FirstRunStep(
    val title: Int,
    val text: Int,
) {
    WELCOME(R.string.first_welcome_title, R.string.first_welcome_text),
    LOCATION(R.string.first_location_title, R.string.first_location_text),
    BACKGROUND(R.string.background_location_title, R.string.background_location_text),
    NOTIFICATIONS(R.string.first_notifications_title, R.string.first_notifications_text),
    SENSOR(R.string.first_sensor_title, R.string.first_sensor_text),
}

/** The permissions [step] still has to ask for on this version of Android; empty when there is nothing to ask. */
internal fun firstRunPermissions(
    step: FirstRunStep,
    sdk: Int,
    isGranted: (String) -> Boolean,
): List<String> {
    val precise = isGranted(Manifest.permission.ACCESS_FINE_LOCATION)
    return when (step) {
        FirstRunStep.WELCOME -> emptyList()
        FirstRunStep.LOCATION ->
            // The two go together: Android 12+ ignores a request for the precise one alone.
            if (precise) {
                emptyList()
            } else {
                listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            }
        FirstRunStep.BACKGROUND -> {
            val background = Manifest.permission.ACCESS_BACKGROUND_LOCATION
            if (backgroundLocationWanted(sdk, precise, isGranted(background))) listOf(background) else emptyList()
        }
        FirstRunStep.NOTIFICATIONS ->
            optionalPermissionsMissing(sdk, isGranted).filter { it == Manifest.permission.POST_NOTIFICATIONS }
        FirstRunStep.SENSOR ->
            optionalPermissionsMissing(sdk, isGranted).filter { it != Manifest.permission.POST_NOTIFICATIONS }
    }
}

/** The next step with something to ask, or null at the end. */
internal fun firstRunNext(
    step: FirstRunStep,
    sdk: Int,
    isGranted: (String) -> Boolean,
): FirstRunStep? =
    FirstRunStep.entries
        .drop(step.ordinal + 1)
        .firstOrNull { firstRunPermissions(it, sdk, isGranted).isNotEmpty() }

/** Whether the first run was seen; on this device only. Who already has activities came from an older version. */
internal class FirstRunPrefs(
    private val context: Context,
) {
    private val prefs = context.getSharedPreferences("averyn_first_run", Context.MODE_PRIVATE)

    fun wanted(): Boolean =
        !prefs.getBoolean("seen", false) &&
            context.filesDir
                .resolve("activities")
                .list()
                .isNullOrEmpty()

    fun markSeen() = prefs.edit().putBoolean("seen", true).apply()
}

@Composable
internal fun FirstRunScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    var step by rememberSaveable { mutableStateOf(FirstRunStep.WELCOME) }
    val isGranted = { permission: String ->
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun next() {
        val following = firstRunNext(step, Build.VERSION.SDK_INT, isGranted)
        if (following == null) onDone() else step = following
    }
    // Granted or refused, the answer was given: the recording asks again for what it cannot do without.
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { next() }

    Scaffold { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(step.title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(stringResource(step.text))
            Button(onClick = {
                val missing = firstRunPermissions(step, Build.VERSION.SDK_INT, isGranted)
                if (missing.isEmpty()) next() else launcher.launch(missing.toTypedArray())
            }) { Text(stringResource(R.string.background_location_allow)) }
            if (step != FirstRunStep.WELCOME) {
                TextButton(onClick = { next() }) { Text(stringResource(R.string.background_location_skip)) }
            }
        }
    }
}
