package dev.averyn.android

import dev.averyn.domain.ActivityState
import kotlin.test.Test
import kotlin.test.assertEquals

class ShellTest {
    @Test
    fun backLeavesASettingsPageOneStepAtATime() {
        assertEquals(SettingsPage.HOME, settingsBack(SettingsPage.ADVANCED))
        assertEquals(SettingsPage.HOME, settingsBack(SettingsPage.STORED))
        assertEquals(null, settingsBack(SettingsPage.HOME))
    }

    @Test
    fun onlyAnActivityInProgressOnTheRecordTabTakesTheWholeScreen() {
        val inProgress =
            ActivityState.entries.filter { recordingFillsScreen(AppTab.RECORD, settings = null, state = it) }
        assertEquals(
            listOf(ActivityState.PREPARING, ActivityState.RECORDING, ActivityState.PAUSED, ActivityState.STOPPING),
            inProgress,
        )
        // A recovery can start a recording while another page is in front: the bars stay, or there is no way out.
        assertEquals(false, recordingFillsScreen(AppTab.ACTIVITIES, settings = null, state = ActivityState.RECORDING))
        assertEquals(
            false,
            recordingFillsScreen(AppTab.RECORD, settings = SettingsPage.HOME, state = ActivityState.RECORDING),
        )
    }
}
