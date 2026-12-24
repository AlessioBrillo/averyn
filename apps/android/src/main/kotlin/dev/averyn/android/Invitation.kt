package dev.averyn.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import java.net.URI
import java.net.URISyntaxException

/**
 * The server an invitation (`averyn://connect?server=https://...`) names, as `https://host[:port]`; null for anything
 * else. Any page can hold such a link, so it is only ever proposed ([InvitationDialog]), and only over TLS.
 */
internal fun invitedServer(server: String?): String? {
    val uri =
        try {
            URI(server?.trim()?.trimEnd('/') ?: return null)
        } catch (_: URISyntaxException) {
            return null
        }
    val plain =
        uri.rawPath.isNullOrEmpty() && uri.rawQuery == null && uri.rawFragment == null && uri.rawUserInfo == null
    if (uri.scheme?.lowercase() != "https" || uri.host.isNullOrEmpty() || !plain) return null
    return "https://${uri.host.lowercase()}" + if (uri.port == -1) "" else ":${uri.port}"
}

/**
 * Takes the link and hands it to the app as it is. Its own activity: opened by a browser, [MainActivity] would start a
 * second time inside the browser's task, next to the one that may be recording.
 */
class InvitationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        // A link without `?server=` is opaque or has none: getQueryParameter throws on the first kind.
        val server = uri?.takeIf { it.isHierarchical }?.getQueryParameter("server")
        invitedServer(server)?.let { (application as AverynApplication).invitation = it }
        startActivity(
            Intent(this, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }
}

/** Asks before the address of the server changes: another server is another account. */
@Composable
internal fun InvitationDialog(
    app: AverynApplication,
    server: String,
    onAccepted: () -> Unit,
) {
    val leavesAccount = app.auth.isSignedIn && app.auth.serverUrl != server
    AlertDialog(
        onDismissRequest = { app.invitation = null },
        title = { Text(stringResource(R.string.invitation_title)) },
        text = {
            val name = server.removePrefix("https://")
            Text(
                stringResource(R.string.invitation_text, name) +
                    if (leavesAccount) "\n\n" + stringResource(R.string.invitation_leaves_account) else "",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                if (app.auth.serverUrl != server) app.auth.serverUrl = server
                app.invitation = null
                onAccepted()
            }) { Text(stringResource(R.string.invitation_accept)) }
        },
        dismissButton = {
            TextButton(onClick = { app.invitation = null }) { Text(stringResource(R.string.cancel)) }
        },
    )
}
