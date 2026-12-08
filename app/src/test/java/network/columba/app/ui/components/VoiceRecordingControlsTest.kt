package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.audio.VoiceMessageRecordingState
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.torlando.lxst.recording.RecorderState

/**
 * Layer B (interaction contract) for [VoiceRecordingControls] (issue 169, `plan-harness.md` §1).
 *
 * `VoiceMessageComponentsTest` covers which label each panel state shows, and it clicks the
 * positive action of each state. It never checks the two properties that make this panel safe to
 * hand a microphone: that every disabled-looking state still gives the user a working way out
 * (cancel), that the denied-permission button cannot also fire the runtime permission request it
 * replaced, and that the elapsed timer the recording user watches actually rolls over past a
 * minute instead of printing 65 seconds. Those are the guarded paths §4.5 asks for, and all three
 * are pure routing/formatting inside the composable, so they are pinned here with recorder lambdas
 * only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceRecordingControlsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Counts what the panel dispatches; every callback of the composable under test is recorded. */
    private class Recorders {
        var permissionRequests = 0
        var settingsOpens = 0
        var starts = 0
        var stops = 0
        var cancels = 0
    }

    @Test
    fun permanentlyDeniedButtonRoutesToSettingsAndNeverToThePermissionRequest() {
        val rec = Recorders()
        render(
            hasPermission = false,
            permissionPermanentlyDenied = true,
            rec = rec,
        )

        composeRule.onNodeWithText("Open settings").performClick()

        assertEquals("The settings button must open settings", 1, rec.settingsOpens)
        assertEquals(
            "A permanently denied permission must not re-ask the framework",
            0,
            rec.permissionRequests,
        )
    }

    @Test
    fun grantedPanelCancelButtonDiscardsWithoutTouchingTheRecorder() {
        val rec = Recorders()
        render(rec = rec)

        composeRule.onNodeWithContentDescription("Cancel recording").performClick()

        assertEquals(1, rec.cancels)
        assertEquals("Backing out must never start the recorder", 0, rec.starts)
    }

    @Test
    fun recordingTimerRollsOverPastAMinuteAndBothActionsStayLive() {
        val rec = Recorders()
        render(
            state =
                VoiceMessageRecordingState(
                    recorderState = RecorderState.Recording(0L),
                    elapsedMillis = ONE_MINUTE_FIVE_SECONDS,
                ),
            rec = rec,
        )

        composeRule.onNodeWithText("Recording").assertIsDisplayed()
        composeRule.onNodeWithText("1:05").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Stop recording").performClick()
        composeRule.onNodeWithContentDescription("Cancel recording").performClick()

        assertEquals(1, rec.stops)
        assertEquals("Discarding while recording must stay reachable next to stop", 1, rec.cancels)
    }

    @Test
    fun unsupportedPanelStillGivesTheUserAWayOut() {
        val rec = Recorders()
        render(isSupported = false, rec = rec)

        composeRule.onNodeWithText("Voice messages are not supported on this device.").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Start recording").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Cancel recording").performClick()

        assertEquals(1, rec.cancels)
        assertEquals(0, rec.starts)
    }

    @Test
    fun callBlockedPanelKeepsCancelLiveWithoutOfferingRecording() {
        val rec = Recorders()
        render(isBlockedByCall = true, rec = rec)

        composeRule.onNodeWithText("Voice recording is unavailable during a call.").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Start recording").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Cancel recording").performClick()

        assertEquals(1, rec.cancels)
        assertEquals(0, rec.starts)
    }

    private fun render(
        state: VoiceMessageRecordingState = VoiceMessageRecordingState(),
        hasPermission: Boolean = true,
        permissionPermanentlyDenied: Boolean = false,
        isSupported: Boolean = true,
        isBlockedByCall: Boolean = false,
        rec: Recorders = Recorders(),
    ) {
        composeRule.setContent {
            MaterialTheme {
                VoiceRecordingControls(
                    state = state,
                    hasPermission = hasPermission,
                    permissionPermanentlyDenied = permissionPermanentlyDenied,
                    isSupported = isSupported,
                    isBlockedByCall = isBlockedByCall,
                    onRequestPermission = { rec.permissionRequests++ },
                    onOpenPermissionSettings = { rec.settingsOpens++ },
                    onStart = { rec.starts++ },
                    onStop = { rec.stops++ },
                    onCancel = { rec.cancels++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val ONE_MINUTE_FIVE_SECONDS = 65_000L
    }
}
