package dev.averyn.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.averyn.android.ui.theme.AverynTheme
import dev.averyn.domain.ActivityState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge() // the bars of the system follow the dark setting, as the app does
        setContent {
            AverynTheme {
                val app = application as AverynApplication
                val firstRun = remember { FirstRunPrefs(app) }
                var showFirstRun by remember { mutableStateOf(firstRun.wanted()) }
                if (showFirstRun) {
                    FirstRunScreen(onDone = {
                        firstRun.markSeen()
                        app.permissionsAskedThisLaunch = true
                        showFirstRun = false
                    })
                } else {
                    MainScaffold(app)
                }
            }
        }
    }
}

/** The tabs (TDD-0015 U1). */
internal enum class AppTab(
    val label: Int,
    val icon: Int,
) {
    RECORD(R.string.tab_record, R.drawable.ic_tab_record),
    ACTIVITIES(R.string.tab_activities, R.drawable.ic_tab_activities),
    PROGRESS(R.string.tab_progress, R.drawable.ic_tab_progress),
    PEOPLE(R.string.tab_people, R.drawable.ic_tab_people),
}

/** The tabs of a server: one with no social part has no People (ADR-0036). */
internal fun tabsOf(social: Boolean): List<AppTab> = AppTab.entries.filter { social || it != AppTab.PEOPLE }

/** The pages behind the Settings button of the top bar. Nothing about a server is outside [ADVANCED] (U7). */
internal enum class SettingsPage(
    val title: Int,
) {
    HOME(R.string.settings),
    SENSORS(R.string.sensors_title),
    SIGNALS(R.string.live_signals_title),
    CONSENTS(R.string.consents_title),
    STORED(R.string.stored_title),
    ADVANCED(R.string.settings_advanced),
}

/** Where Back goes from a settings page: to the one it was opened from, and from the first out of the settings (null). */
internal fun settingsBack(page: SettingsPage): SettingsPage? =
    when (page) {
        SettingsPage.HOME -> null
        SettingsPage.SIGNALS -> SettingsPage.SENSORS
        else -> SettingsPage.HOME
    }

/** An activity in progress has the whole screen (U1): the two bars go away, so a pocket cannot change tab. */
internal fun recordingFillsScreen(
    tab: AppTab,
    settings: SettingsPage?,
    state: ActivityState,
): Boolean = tab == AppTab.RECORD && settings == null && state != ActivityState.IDLE && !state.isTerminal

/**
 * The two bars and what is in front. The recording screen stays composed under every tab and every settings page
 * (its dialogs and its recovery effects must not start over when the user moves around); it draws nothing there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScaffold(app: AverynApplication) {
    var chosenTab by rememberSaveable { mutableStateOf(AppTab.RECORD) }
    val tabs = tabsOf(app.auth.social)
    val tab = chosenTab.takeIf { it in tabs } ?: AppTab.RECORD
    var settings by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var state by remember { mutableStateOf(app.recorder.currentState) }
    // Follow requests waiting: read when the app comes back and when the tab changes, never in the background.
    var pending by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    DisposableEffect(app) {
        val remove = app.addRecorderListener { state = it.state }
        onDispose { remove() }
    }

    suspend fun refreshBadge() {
        if (!app.auth.isSignedIn || !app.auth.social) {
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

    LaunchedEffect(Unit) { app.auth.refreshServerConfig() }
    LaunchedEffect(tab, settings) { refreshBadge() }
    OnResume { scope.launch { refreshBadge() } }

    BackHandler(enabled = settings != null || tab != AppTab.RECORD) {
        val page = settings
        if (page != null) settings = settingsBack(page) else chosenTab = AppTab.RECORD
    }

    app.uploadQuestion?.let { count ->
        // No way out but an answer: nothing is uploaded until there is one, and the question comes back.
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.other_account_title)) },
            text = { Text(pluralStringResource(R.plurals.other_account_text, count, count)) },
            confirmButton = {
                TextButton(onClick = { scope.launch(Dispatchers.IO) { app.answerUploadQuestion(upload = true) } }) {
                    Text(stringResource(R.string.other_account_upload))
                }
            },
            dismissButton = {
                TextButton(onClick = { scope.launch(Dispatchers.IO) { app.answerUploadQuestion(upload = false) } }) {
                    Text(stringResource(R.string.other_account_keep))
                }
            },
        )
    }

    // Not over an activity in progress: it is asked when that ends.
    app.invitation?.takeIf { state == ActivityState.IDLE || state.isTerminal }?.let { server ->
        InvitationDialog(app, server, onAccepted = { settings = SettingsPage.HOME })
    }

    val page = settings
    val fullScreen = recordingFillsScreen(tab, page, state)
    Scaffold(
        topBar = {
            if (!fullScreen) {
                TopAppBar(
                    title = { Text(stringResource(page?.title ?: tab.label)) },
                    navigationIcon = {
                        if (page != null) {
                            TextButton(onClick = { settings = settingsBack(page) }) {
                                Text(stringResource(R.string.social_back))
                            }
                        }
                    },
                    actions = {
                        if (page == null) {
                            TextButton(onClick = { settings = SettingsPage.HOME }) {
                                Text(stringResource(R.string.settings))
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (page == null && !fullScreen) TabBar(tabs, tab, pending, onSelect = { chosenTab = it })
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            RecordScreen(app, front = tab.takeIf { page == null }, onSensors = { settings = SettingsPage.SENSORS })
            if (page != null) {
                SettingsScreen(app, page, open = { settings = it })
            } else if (tab == AppTab.PROGRESS) {
                ProgressScreen(app)
            } else if (tab == AppTab.PEOPLE) {
                PeopleTab(app, pending, onPending = { pending = it })
            }
        }
    }
}

@Composable
private fun TabBar(
    tabs: List<AppTab>,
    tab: AppTab,
    pending: Int,
    onSelect: (AppTab) -> Unit,
) {
    NavigationBar {
        tabs.forEach { entry ->
            NavigationBarItem(
                selected = tab == entry,
                onClick = { onSelect(entry) },
                icon = {
                    BadgedBox(
                        badge = {
                            if (entry == AppTab.PEOPLE && pending > 0) Badge { Text(pending.toString()) }
                        },
                    ) { Icon(painterResource(entry.icon), contentDescription = null) } // the label says it
                },
                label = { Text(stringResource(entry.label)) },
            )
        }
    }
}

/** The People tab: the feed first (U1, TDD-0019), then the profile and the people around the account (TDD-0018). */
@Composable
private fun PeopleTab(
    app: AverynApplication,
    pending: Int,
    onPending: (Int) -> Unit,
) {
    var feed by rememberSaveable { mutableStateOf(true) }
    val profile = stringResource(R.string.people_profile)
    Column {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = feed, onClick = { feed = true }, label = { Text(stringResource(R.string.tab_feed)) })
            FilterChip(
                selected = !feed,
                onClick = { feed = false },
                label = { Text(if (pending > 0) "$profile ($pending)" else profile) },
            )
        }
        if (feed) FeedScreen(app) else PeopleScreen(app, onPending)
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
