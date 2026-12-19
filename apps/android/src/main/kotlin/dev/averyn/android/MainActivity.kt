package dev.averyn.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                MainScaffold(application as AverynApplication)
            }
        }
    }
}

/** The tabs: recording, the feed (TDD-0019), the history with the account, and the people around it (TDD-0018). */
internal enum class AppTab(
    val label: Int,
) {
    RECORD(R.string.tab_record),
    FEED(R.string.tab_feed),
    HISTORY(R.string.tab_history),
    PEOPLE(R.string.tab_people),
}

/**
 * The bottom bar and the tab in front. The recording screen stays composed under every tab (its dialogs and its
 * recovery effects must not start over when the user switches tab); it draws nothing on the Feed and People tabs.
 */
@Composable
private fun MainScaffold(app: AverynApplication) {
    var tab by rememberSaveable { mutableStateOf(AppTab.RECORD) }
    // Follow requests waiting: read when the app comes back and when the tab changes, never in the background.
    var pending by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    suspend fun refreshBadge() {
        if (!app.auth.isSignedIn) {
            pending = 0
            return
        }
        val token = runCatching { app.auth.freshAccessToken() }.getOrNull() ?: return
        app
            .social()
            .followRequests(token)
            .value
            ?.let { pending = it.count }
    }

    LaunchedEffect(tab) { refreshBadge() }
    OnResume { scope.launch { refreshBadge() } }

    Scaffold(
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (entry == AppTab.PEOPLE &&
                                        pending > 0
                                    ) {
                                        Badge { Text(pending.toString()) }
                                    }
                                },
                            ) { Text("●") }
                        },
                        label = { Text(stringResource(entry.label)) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            RecordScreen(app, tab)
            if (tab == AppTab.FEED) FeedScreen(app)
            if (tab == AppTab.PEOPLE) PeopleScreen(app) { pending = it }
        }
    }
}

/** Calls [action] every time the screen comes back to the foreground (e.g. from a system settings page). */
@Composable
internal fun OnResume(action: () -> Unit) {
    val activity = LocalActivity.current as ComponentActivity
    val latest by rememberUpdatedState(action)
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) latest() }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
}
