package dev.averyn.android

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

private const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
private const val ANDROID_17 = 37

/** Whether [address] is of a home or office network and not of the internet. */
internal fun isLocalAddress(address: InetAddress): Boolean {
    val bytes = address.address
    val uniqueLocal = address is Inet6Address && (bytes[0].toInt() and 0xfe) == 0xfc
    val shared = bytes.size == 4 && bytes[0].toInt() == 100 && (bytes[1].toInt() and 0xc0) == 64 // 100.64.0.0/10
    return address.isSiteLocalAddress || address.isLinkLocalAddress || uniqueLocal || shared
}

/**
 * Whether the system stands between the app and its server: from Android 17 the local network needs a permission, and
 * without it a connection only times out. A name that does not resolve is not a reason to ask.
 */
internal suspend fun localNetworkBlocked(
    context: Context,
    sdk: Int,
    serverUrl: String?,
): Boolean {
    if (sdk < ANDROID_17 || serverUrl == null) return false
    if (ContextCompat.checkSelfPermission(context, PERMISSION) == PackageManager.PERMISSION_GRANTED) return false
    return withContext(Dispatchers.IO) {
        runCatching { InetAddress.getAllByName(URI(serverUrl).host).any(::isLocalAddress) }.getOrDefault(false)
    }
}

/** Says why the permission is needed and asks for it; when the system no longer shows the question, its settings do. */
@Composable
internal fun LocalNetworkRequest(onAnswer: () -> Unit) {
    val context = LocalContext.current
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                val uri = Uri.fromParts("package", context.packageName, null)
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
            }
            onAnswer()
        }
    Text(stringResource(R.string.local_network_text))
    Button(onClick = { launcher.launch(PERMISSION) }) { Text(stringResource(R.string.local_network_allow)) }
}
