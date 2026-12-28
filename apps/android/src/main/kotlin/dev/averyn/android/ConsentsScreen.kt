package dev.averyn.android

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch

internal fun scopeName(scope: String): Int =
    when (scope) {
        "signal_quality" -> R.string.consent_quality
        "rr_recording" -> R.string.consent_rr
        "hrv_analysis" -> R.string.consent_hrv
        "stress_monitoring" -> R.string.consent_stress
        else -> R.string.consent_raw
    }

private fun scopeText(scope: String): Int =
    when (scope) {
        "signal_quality" -> R.string.consent_quality_text
        "rr_recording" -> R.string.consent_rr_text
        "hrv_analysis" -> R.string.consent_hrv_text
        else -> R.string.consent_raw_text
    }

/**
 * Settings › Health data from sensors (ADR-0043): each kind is allowed by itself, on this phone and with no account.
 * Going up to the account is a second, separate choice. Withdrawing deletes, so it is asked twice.
 */
@Composable
internal fun ConsentsPage(app: AverynApplication) {
    val consents = app.consents
    var withdrawing by remember { mutableStateOf<String?>(null) }
    var refused by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Text(stringResource(R.string.consents_text))
    PHONE_SCOPES.forEach { name ->
        val allowed = name in consents.granted
        SwitchRow(stringResource(scopeName(name)), allowed) { on ->
            if (on) app.setConsent(name, true) else withdrawing = name
        }
        Text(stringResource(scopeText(name)), style = MaterialTheme.typography.bodySmall)
        if (allowed && app.auth.isSignedIn) {
            if (name in consents.uploadable) {
                Text(stringResource(R.string.consents_on_account), style = MaterialTheme.typography.bodySmall)
            } else {
                TextButton(onClick = { scope.launch { refused = name.takeUnless { app.allowUpload(it) } } }) {
                    Text(stringResource(R.string.consents_allow_upload))
                }
                if (refused == name) Text(stringResource(R.string.consents_upload_refused))
            }
        }
    }
    withdrawing?.let { name ->
        AlertDialog(
            onDismissRequest = { withdrawing = null },
            title = { Text(stringResource(R.string.consents_withdraw_title, stringResource(scopeName(name)))) },
            text = { Text(stringResource(R.string.consents_withdraw_text)) },
            confirmButton = {
                TextButton(onClick = {
                    app.setConsent(name, false)
                    withdrawing = null
                }) { Text(stringResource(R.string.consents_withdraw)) }
            },
            dismissButton = {
                TextButton(onClick = { withdrawing = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
